package com.example.feature.shield.repository

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.core.database.dao.FilterListDao
import com.example.core.database.dao.FilterRuleDao
import com.example.core.database.entity.FilterListEntity
import com.example.core.database.entity.FilterRuleEntity
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.datastore.ShieldUpdateInterval
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.WebResourceCategory
import com.example.feature.shield.engine.BuiltInFilterRules
import com.example.feature.shield.engine.NativeAdblockBridge
import com.example.feature.shield.engine.OrbitFilterEngine
import com.example.feature.shield.model.FilterListItem
import com.example.feature.shield.model.FilterRuleItem
import com.example.feature.shield.model.FilterRuleType
import com.example.feature.shield.model.ShieldEngineStats
import com.example.feature.shield.network.FilterListApi
import com.example.feature.shield.worker.FilterListSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class ShieldRepository(
    private val appContext: Context,
    private val filterListDao: FilterListDao,
    private val filterRuleDao: FilterRuleDao,
    private val filterListApi: FilterListApi,
    private val filterEngine: OrbitFilterEngine,
    private val preferencesDataStore: BrowserPreferencesDataStore,
    private val workManager: WorkManager
) {
    private val listsDir: File by lazy {
        File(appContext.filesDir, "filter_lists").apply { mkdirs() }
    }

    private val _engineStats = MutableStateFlow(filterEngine.getStats())
    val engineStats: StateFlow<ShieldEngineStats> = _engineStats.asStateFlow()

    val preferencesFlow = preferencesDataStore.preferencesFlow

    fun observeFilterLists(): Flow<List<FilterListItem>> =
        filterListDao.observeAll().map { rows ->
            rows.map { entity ->
                FilterListItem(
                    id = entity.id,
                    name = entity.name,
                    sourceUrl = entity.sourceUrl,
                    category = entity.category,
                    enabled = entity.enabled,
                    ruleCount = entity.ruleCount,
                    cosmeticRuleCount = entity.cosmeticRuleCount,
                    lastUpdatedAt = entity.lastUpdatedAt,
                    isBuiltIn = entity.isBuiltIn
                )
            }
        }

    fun observeCustomRules(): Flow<List<FilterRuleItem>> =
        filterRuleDao.observeAll().map { rows ->
            rows.map { entity ->
                FilterRuleItem(
                    id = entity.id,
                    rawRule = entity.rawRule,
                    ruleType = FilterRuleType.fromKey(entity.ruleType),
                    domainFilter = entity.domainFilter,
                    enabled = entity.enabled,
                    createdAt = entity.createdAt
                )
            }
        }

    suspend fun ensureInitializedAndCompile() = withContext(Dispatchers.IO) {
        if (filterListDao.count() == 0) {
            filterListDao.upsertAll(BuiltInFilterRules.defaultFilterLists(System.currentTimeMillis()))
        }
        rebuildCompiledEngine()
    }

    suspend fun setFilterListEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        filterListDao.setEnabled(id, enabled)
        rebuildCompiledEngine()
    }

    suspend fun setTrackerShieldEnabled(enabled: Boolean) {
        preferencesDataStore.setBlockTrackers(enabled)
        com.example.core.webengine.OrbitCompanionBridge.updateShieldConfig(
            filterEngine.exportCompanionShieldConfig(enabled = enabled)
        )
    }

    suspend fun setCosmeticFilteringEnabled(enabled: Boolean) {
        preferencesDataStore.setCosmeticFilteringEnabled(enabled)
    }

    suspend fun setShieldUpdateInterval(interval: ShieldUpdateInterval) {
        preferencesDataStore.setShieldUpdateInterval(interval)
        val prefs = preferencesDataStore.preferencesFlow.first()
        applyPeriodicSyncSchedule(
            interval = interval,
            wifiOnly = prefs.shieldSyncWifiOnly,
            forceUpdate = true
        )
    }

    suspend fun setShieldSyncWifiOnly(wifiOnly: Boolean) {
        preferencesDataStore.setShieldSyncWifiOnly(wifiOnly)
        val prefs = preferencesDataStore.preferencesFlow.first()
        applyPeriodicSyncSchedule(
            interval = prefs.shieldUpdateInterval,
            wifiOnly = wifiOnly,
            forceUpdate = true
        )
    }

    suspend fun setShieldUseNativeRust(enabled: Boolean) {
        preferencesDataStore.setShieldUseNativeRust(enabled)
        withContext(Dispatchers.IO) {
            rebuildCompiledEngine(preferNativeOverride = enabled)
        }
    }

    suspend fun addCustomRule(rawInput: String): Result<Unit> = withContext(Dispatchers.IO) {
        val rule = rawInput.trim()
        if (rule.isEmpty() || rule.length < 3) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid domain, ||rule^, @@||allow^, or ##.selector"))
        }
        val type = when {
            rule.contains("##") -> FilterRuleType.COSMETIC
            rule.startsWith("@@") -> FilterRuleType.EXCEPTION
            else -> FilterRuleType.BLOCK
        }
        val normalizedRule = if (type == FilterRuleType.BLOCK &&
            !rule.startsWith("||") &&
            !rule.contains("/") &&
            !rule.contains("*")
        ) {
            "||${rule.removePrefix("www.").lowercase()}^"
        } else {
            rule
        }
        val domainHint = normalizedRule
            .substringBefore("##")
            .removePrefix("@@")
            .removePrefix("||")
            .substringBefore("^")
            .substringBefore("$")
            .ifBlank { "Global" }

        filterRuleDao.insert(
            FilterRuleEntity(
                rawRule = normalizedRule,
                ruleType = type.storageKey,
                domainFilter = domainHint,
                enabled = true,
                createdAt = System.currentTimeMillis()
            )
        )
        rebuildCompiledEngine()
        Result.success(Unit)
    }

    suspend fun setCustomRuleEnabled(id: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        filterRuleDao.setEnabled(id, enabled)
        rebuildCompiledEngine()
    }

    suspend fun deleteCustomRule(id: Long) = withContext(Dispatchers.IO) {
        filterRuleDao.deleteById(id)
        rebuildCompiledEngine()
    }

    fun evaluateTestUrl(requestUrl: String, documentHost: String?): BlockDecision {
        return filterEngine.evaluateRequest(
            requestUrl = requestUrl,
            documentHost = documentHost?.takeIf { it.isNotBlank() },
            category = WebResourceCategory.SCRIPT
        )
    }

    fun enqueueManualSync() {
        val request = OneTimeWorkRequestBuilder<FilterListSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        workManager.enqueueUniqueWork(
            FilterListSyncWorker.UNIQUE_ONETIME_SYNC,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    suspend fun schedulePeriodicSync(forceUpdate: Boolean = false) {
        val prefs = preferencesDataStore.preferencesFlow.first()
        applyPeriodicSyncSchedule(
            interval = prefs.shieldUpdateInterval,
            wifiOnly = prefs.shieldSyncWifiOnly,
            forceUpdate = forceUpdate
        )
    }

    internal fun applyPeriodicSyncSchedule(
        interval: ShieldUpdateInterval,
        wifiOnly: Boolean,
        forceUpdate: Boolean
    ) {
        if (interval == ShieldUpdateInterval.MANUAL_ONLY || interval.days <= 0) {
            workManager.cancelUniqueWork(FilterListSyncWorker.UNIQUE_PERIODIC_SYNC)
            return
        }
        val requiredNetwork = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = PeriodicWorkRequestBuilder<FilterListSyncWorker>(
            interval.days.toLong(),
            TimeUnit.DAYS
        )
            .setInitialDelay(5, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(requiredNetwork)
                    .build()
            )
            .build()
        workManager.enqueueUniquePeriodicWork(
            FilterListSyncWorker.UNIQUE_PERIODIC_SYNC,
            if (forceUpdate) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    suspend fun performNetworkSync(): Int = withContext(Dispatchers.IO) {
        if (filterListDao.count() == 0) {
            filterListDao.upsertAll(BuiltInFilterRules.defaultFilterLists(System.currentTimeMillis()))
        }
        val enabledLists = filterListDao.getEnabledSnapshot()
        var syncedCount = 0
        for (list in enabledLists) {
            val result = syncSingleList(list)
            if (result) syncedCount++
        }
        rebuildCompiledEngine()
        syncedCount
    }

    suspend fun performBackgroundSync(): Boolean = withContext(Dispatchers.IO) {
        if (filterListDao.count() == 0) {
            filterListDao.upsertAll(BuiltInFilterRules.defaultFilterLists(System.currentTimeMillis()))
        }
        val enabledLists = filterListDao.getEnabledSnapshot()
        if (enabledLists.isEmpty()) return@withContext true
        var syncedCount = 0
        for (list in enabledLists) {
            if (syncSingleList(list)) syncedCount++
        }
        rebuildCompiledEngine()
        syncedCount > 0
    }

    private suspend fun syncSingleList(list: FilterListEntity): Boolean {
        return runCatching {
            val responseBody = filterListApi.downloadFilterList(list.sourceUrl)
            val tempFile = File(listsDir, "${list.id}.txt.tmp")
            val targetFile = File(listsDir, "${list.id}.txt")
            var networkCount = 0
            var cosmeticCount = 0
            var totalWritten = 0
            tempFile.bufferedWriter().use { writer ->
                responseBody.byteStream().bufferedReader().useLines { sequence ->
                    for (raw in sequence) {
                        val line = raw.trim()
                        if (line.isEmpty() ||
                            line.startsWith("!") ||
                            line.startsWith("[Adblock", ignoreCase = true) ||
                            line.startsWith("# ") ||
                            line == "#"
                        ) {
                            continue
                        }
                        if (line.contains("#?#") || line.contains("#$#") || line.contains("+js(")) {
                            continue
                        }
                        if (line.contains("##")) {
                            if (cosmeticCount < MAX_COSMETIC_RULES_PER_LIST) {
                                writer.write(line)
                                writer.newLine()
                                cosmeticCount++
                                totalWritten++
                            }
                        } else if (networkCount < MAX_NETWORK_RULES_PER_LIST) {
                            writer.write(line)
                            writer.newLine()
                            networkCount++
                            totalWritten++
                        }
                        if (totalWritten >= MAX_NETWORK_RULES_PER_LIST + MAX_COSMETIC_RULES_PER_LIST) {
                            break
                        }
                    }
                }
            }
            if (totalWritten > 0) {
                if (!tempFile.renameTo(targetFile)) {
                    if (targetFile.exists()) targetFile.delete()
                    tempFile.renameTo(targetFile)
                }
                filterListDao.updateSyncStats(
                    id = list.id,
                    ruleCount = networkCount,
                    cosmeticRuleCount = cosmeticCount,
                    updatedAt = System.currentTimeMillis()
                )
                true
            } else {
                tempFile.delete()
                false
            }
        }.getOrDefault(false)
    }

    private suspend fun rebuildCompiledEngine(preferNativeOverride: Boolean? = null) {
        val enabledLists = filterListDao.getEnabledSnapshot()
        val customRules = filterRuleDao.getEnabledSnapshot().map { it.rawRule }
        val preferNative = preferNativeOverride ?: preferencesDataStore.preferencesFlow.first().shieldUseNativeRust
        val nativeShouldBeActive = preferNative && NativeAdblockBridge.isAvailable()

        if (filterEngine.isCompiledWithDefaultSeedsOnly() &&
            customRules.isEmpty() &&
            enabledLists.map { it.id } == DEFAULT_ENABLED_LIST_IDS &&
            filterEngine.getStats().isNativeRustActive == nativeShouldBeActive
        ) {
            val anyCached = enabledLists.any { list ->
                val f = File(listsDir, "${list.id}.txt")
                f.isFile && f.length() > 0L
            }
            if (!anyCached) {
                _engineStats.value = filterEngine.getStats()
                val trackerEnabled = preferencesDataStore.preferencesFlow.first().blockTrackers
                com.example.core.webengine.OrbitCompanionBridge.updateShieldConfig(
                    filterEngine.exportCompanionShieldConfig(enabled = trackerEnabled)
                )
                return
            }
        }

        val listSources = enabledLists.map { list ->
            val cachedFile = File(listsDir, "${list.id}.txt")
            val rules = if (cachedFile.isFile && cachedFile.length() > 0L) {
                runCatching { cachedFile.readLines() }.getOrElse { BuiltInFilterRules.seedRulesForList(list.id) }
            } else {
                BuiltInFilterRules.seedRulesForList(list.id)
            }
            list.name to rules
        }
        filterEngine.reloadRules(
            sources = listSources,
            customRules = customRules,
            preferNativeEngine = preferNative
        )
        _engineStats.value = filterEngine.getStats()
        val trackerEnabled = preferencesDataStore.preferencesFlow.first().blockTrackers
        com.example.core.webengine.OrbitCompanionBridge.updateShieldConfig(
            filterEngine.exportCompanionShieldConfig(enabled = trackerEnabled)
        )
    }

    companion object {
        private const val MAX_NETWORK_RULES_PER_LIST = 25_000
        private const val MAX_COSMETIC_RULES_PER_LIST = 5_000
        private val DEFAULT_ENABLED_LIST_IDS = BuiltInFilterRules.defaultFilterLists(0L)
            .filter { it.enabled }
            .map { it.id }
    }
}
