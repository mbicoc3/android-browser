package com.example.feature.sitedata.repository

import android.content.Context
import com.example.core.common.UrlUtils
import com.example.core.database.dao.BrowserTabDao
import com.example.core.database.dao.HistoryDao
import com.example.core.database.dao.SiteRecordDao
import com.example.core.database.entity.SiteRecordEntity
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.sitedata.engine.GeckoSiteDataExecutor
import com.example.feature.sitedata.model.GlobalClearSelection
import com.example.feature.sitedata.model.GlobalStorageMetrics
import com.example.feature.sitedata.model.SiteDataCategory
import com.example.feature.sitedata.model.SiteDetailedInspection
import com.example.feature.sitedata.model.SiteStorageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class SiteDataRepository(
    private val appContext: Context,
    private val siteRecordDao: SiteRecordDao,
    private val historyDao: HistoryDao,
    private val browserTabDao: BrowserTabDao,
    private val executor: GeckoSiteDataExecutor
) {

    fun observeSiteRecords(): Flow<List<SiteRecordEntity>> = siteRecordDao.observeAll()

    suspend fun getOpenTabsOriginCounts(pool: OrbitSessionPool): Map<String, Int> =
        withContext(Dispatchers.Main.immediate) {
            val counts = mutableMapOf<String, Int>()
            pool.getLiveSessions().forEach { (tabId, session) ->
                if (!pool.isTabIncognito(tabId)) {
                    val origin = UrlUtils.extractOrigin(session.currentUrl)
                    if (origin != null) {
                        counts[origin] = (counts[origin] ?: 0) + 1
                    }
                }
            }
            counts
        }

    suspend fun syncAllSiteTelemetry(pool: OrbitSessionPool): Pair<GlobalStorageMetrics, Map<String, Int>> {
        val openTabOrigins = getOpenTabsOriginCounts(pool)
        val liveTitles = getLiveTabTitlesByOrigin(pool)
        val originalByOrigin = siteRecordDao.getAllSnapshot().associateBy { it.origin }
        val existingByOrigin = originalByOrigin.toMutableMap()

        val discoveredOrigins = linkedSetOf<String>()
        discoveredOrigins.addAll(existingByOrigin.keys)
        discoveredOrigins.addAll(openTabOrigins.keys)

        historyDao.getRecentSnapshot().forEach { item ->
            UrlUtils.extractOrigin(item.url)?.let { origin ->
                discoveredOrigins.add(origin)
                if (!existingByOrigin.containsKey(origin)) {
                    existingByOrigin[origin] = SiteRecordEntity(
                        origin = origin,
                        host = UrlUtils.extractHost(origin),
                        title = item.title.ifBlank { UrlUtils.extractHost(origin) },
                        lastVisitedAt = item.visitedAt,
                        visitCount = 1
                    )
                }
            }
        }

        browserTabDao.getStandardTabsSnapshot().forEach { tab ->
            UrlUtils.extractOrigin(tab.url)?.let { origin ->
                discoveredOrigins.add(origin)
                if (!existingByOrigin.containsKey(origin)) {
                    existingByOrigin[origin] = SiteRecordEntity(
                        origin = origin,
                        host = UrlUtils.extractHost(origin),
                        title = tab.title.ifBlank { UrlUtils.extractHost(origin) },
                        lastVisitedAt = tab.updatedAt,
                        visitCount = 1
                    )
                }
            }
        }

        var sitesWithCookies = 0
        var totalOriginsBytes = 0L
        val pendingWrites = ArrayList<SiteRecordEntity>()
        for (origin in discoveredOrigins) {
            val existing = existingByOrigin[origin]
            val title = liveTitles[origin]?.takeIf { it.isNotBlank() }
                ?: existing?.title.orEmpty().ifBlank { UrlUtils.extractHost(origin) }
            val updated = (existing ?: SiteRecordEntity(
                origin = origin,
                host = UrlUtils.extractHost(origin),
                title = title,
                lastVisitedAt = 0L,
                visitCount = 0
            )).copy(title = title)

            if (updated.cookieCount > 0) sitesWithCookies++
            totalOriginsBytes += maxOf(updated.webStorageUsageBytes, updated.localStorageBytes + updated.sessionStorageBytes)
            if (originalByOrigin[origin] != updated) {
                pendingWrites.add(updated)
            }
        }
        if (pendingWrites.isNotEmpty()) {
            siteRecordDao.upsertAll(pendingWrites)
        }

        val (totalEngineBytes, httpCacheBytes) = executor.computeEngineDiskTelemetry(appContext)
        val openTabsCount = withContext(Dispatchers.Main.immediate) { pool.getOpenTabCount() }

        val metrics = GlobalStorageMetrics(
            totalWebViewDirBytes = totalEngineBytes,
            httpCacheBytes = httpCacheBytes,
            webStorageOriginsBytes = totalOriginsBytes,
            trackedSitesCount = discoveredOrigins.size,
            sitesWithCookiesCount = sitesWithCookies,
            openTabsCount = openTabsCount
        )
        return metrics to openTabOrigins
    }

    suspend fun inspectSiteDetailed(origin: String, pool: OrbitSessionPool): SiteDetailedInspection {
        val normalized = UrlUtils.normalizeOrigin(origin) ?: origin
        val existing = siteRecordDao.getByOrigin(normalized)
        val (openTabsCount, liveSnapshot) = executor.inspectOriginLive(normalized, pool)
        val now = System.currentTimeMillis()
        val host = UrlUtils.extractHost(normalized)
        val liveTitle = getLiveTabTitlesByOrigin(pool)[normalized]
        val title = liveTitle?.takeIf { it.isNotBlank() } ?: existing?.title.orEmpty().ifBlank { host }

        val cookies = if (liveSnapshot.ok) liveSnapshot.cookies else emptyList()
        val updatedEntity = (existing ?: SiteRecordEntity(
            origin = normalized,
            host = host,
            title = title,
            lastVisitedAt = 0L,
            visitCount = 0
        )).copy(
            title = title,
            cookieCount = if (liveSnapshot.ok) cookies.size else existing?.cookieCount ?: 0,
            localStorageCount = if (liveSnapshot.ok) liveSnapshot.localStorageCount else existing?.localStorageCount ?: 0,
            localStorageBytes = if (liveSnapshot.ok) liveSnapshot.localStorageBytes else existing?.localStorageBytes ?: 0L,
            sessionStorageCount = if (liveSnapshot.ok) liveSnapshot.sessionStorageCount else 0,
            sessionStorageBytes = if (liveSnapshot.ok) liveSnapshot.sessionStorageBytes else 0L,
            indexedDbCount = if (liveSnapshot.ok) liveSnapshot.indexedDbs.size else existing?.indexedDbCount ?: 0,
            cacheStorageCount = if (liveSnapshot.ok) liveSnapshot.cacheBuckets.size else existing?.cacheStorageCount ?: 0,
            serviceWorkerCount = if (liveSnapshot.ok) liveSnapshot.serviceWorkers.size else existing?.serviceWorkerCount ?: 0,
            webStorageUsageBytes = if (liveSnapshot.ok) liveSnapshot.estimatedUsageBytes else existing?.webStorageUsageBytes ?: 0L,
            webStorageQuotaBytes = if (liveSnapshot.ok) liveSnapshot.estimatedQuotaBytes else existing?.webStorageQuotaBytes ?: 0L,
            lastInspectedAt = now
        )
        siteRecordDao.upsert(updatedEntity)

        return SiteDetailedInspection(
            origin = normalized,
            host = host,
            title = title,
            isHttps = UrlUtils.isSecureHttps(normalized),
            openTabsCount = openTabsCount,
            cookies = cookies,
            localStorageEntries = liveSnapshot.localStorageEntries,
            localStorageTotalBytes = liveSnapshot.localStorageBytes,
            sessionStorageEntries = liveSnapshot.sessionStorageEntries,
            sessionStorageTotalBytes = liveSnapshot.sessionStorageBytes,
            indexedDbs = liveSnapshot.indexedDbs,
            cacheBuckets = liveSnapshot.cacheBuckets,
            serviceWorkers = liveSnapshot.serviceWorkers,
            webStorageUsageBytes = updatedEntity.webStorageUsageBytes,
            webStorageQuotaBytes = updatedEntity.webStorageQuotaBytes,
            estimatedJsUsageBytes = liveSnapshot.estimatedUsageBytes,
            estimatedJsQuotaBytes = liveSnapshot.estimatedQuotaBytes,
            probeSucceeded = liveSnapshot.ok,
            lastInspectedAt = now
        )
    }

    suspend fun clearSiteCategory(
        origin: String,
        category: SiteDataCategory,
        specificItemKey: String?,
        pool: OrbitSessionPool
    ): SiteDetailedInspection {
        val normalized = UrlUtils.normalizeOrigin(origin) ?: origin
        executor.clearSiteCategory(normalized, category, specificItemKey, pool)
        return inspectSiteDetailed(normalized, pool)
    }

    suspend fun clearAllForSite(origin: String, pool: OrbitSessionPool) {
        val normalized = UrlUtils.normalizeOrigin(origin) ?: origin
        executor.clearAllForSite(normalized, pool)
        val openTabs = getOpenTabsOriginCounts(pool)[normalized] ?: 0
        if (openTabs > 0) {
            val existing = siteRecordDao.getByOrigin(normalized)
            if (existing != null) {
                siteRecordDao.upsert(
                    existing.copy(
                        cookieCount = 0,
                        localStorageCount = 0,
                        localStorageBytes = 0L,
                        sessionStorageCount = 0,
                        sessionStorageBytes = 0L,
                        indexedDbCount = 0,
                        cacheStorageCount = 0,
                        serviceWorkerCount = 0,
                        webStorageUsageBytes = 0L,
                        lastInspectedAt = System.currentTimeMillis()
                    )
                )
            }
        } else {
            siteRecordDao.deleteByOrigin(normalized)
        }
    }

    suspend fun clearGlobalSelection(
        selection: GlobalClearSelection,
        pool: OrbitSessionPool
    ): Pair<GlobalStorageMetrics, Map<String, Int>> {
        if (selection.clearCookies &&
            selection.clearLocalStorage &&
            selection.clearIndexedDb &&
            selection.clearCache
        ) {
            executor.clearAllBrowsingData()
            executor.clearHttpAndAppCacheGlobally(appContext)
            if (selection.clearSessionStorage) {
                executor.clearSessionStorageAllTabs(pool)
            }
            siteRecordDao.resetAllStorageTelemetry(System.currentTimeMillis())
            return syncAllSiteTelemetry(pool)
        }

        if (selection.clearCookies) {
            executor.clearCookiesGlobally()
        }
        if (selection.clearSessionStorage) {
            executor.clearSessionStorageAllTabs(pool)
        }
        if (selection.clearLocalStorage || selection.clearIndexedDb) {
            executor.clearSiteStorageGlobally()
            val allKnownOrigins = collectOriginsForSelectiveGlobalClear(pool)
            allKnownOrigins.forEach { origin ->
                if (selection.clearLocalStorage) {
                    executor.clearSiteCategory(origin, SiteDataCategory.LOCAL_STORAGE, null, pool)
                }
                if (selection.clearIndexedDb) {
                    executor.clearSiteCategory(origin, SiteDataCategory.INDEXED_DB, null, pool)
                }
            }
        }
        if (selection.clearCache) {
            executor.clearHttpAndAppCacheGlobally(appContext)
            val cacheOrigins = siteRecordDao.getAllSnapshot()
                .filter { it.cacheStorageCount > 0 || it.serviceWorkerCount > 0 || it.webStorageUsageBytes > 0L }
                .map { it.origin }
                .toMutableSet()
            getOpenTabsOriginCounts(pool).keys.forEach { cacheOrigins.add(it) }
            cacheOrigins.forEach { origin ->
                executor.clearSiteCategory(origin, SiteDataCategory.CACHE, null, pool)
            }
        }

        val now = System.currentTimeMillis()
        val updatedRows = siteRecordDao.getAllSnapshot().map { row ->
            row.copy(
                cookieCount = if (selection.clearCookies) 0 else row.cookieCount,
                localStorageCount = if (selection.clearLocalStorage) 0 else row.localStorageCount,
                localStorageBytes = if (selection.clearLocalStorage) 0L else row.localStorageBytes,
                sessionStorageCount = if (selection.clearSessionStorage) 0 else row.sessionStorageCount,
                sessionStorageBytes = if (selection.clearSessionStorage) 0L else row.sessionStorageBytes,
                indexedDbCount = if (selection.clearIndexedDb) 0 else row.indexedDbCount,
                cacheStorageCount = if (selection.clearCache) 0 else row.cacheStorageCount,
                serviceWorkerCount = if (selection.clearCache) 0 else row.serviceWorkerCount,
                lastInspectedAt = now
            )
        }
        if (updatedRows.isNotEmpty()) {
            siteRecordDao.upsertAll(updatedRows)
        }

        return syncAllSiteTelemetry(pool)
    }

    private suspend fun collectOriginsForSelectiveGlobalClear(pool: OrbitSessionPool): Set<String> {
        val targets = linkedSetOf<String>()
        getOpenTabsOriginCounts(pool).keys.forEach { targets.add(it) }
        siteRecordDao.getAllSnapshot()
            .filter { it.webStorageUsageBytes > 0L || it.localStorageCount > 0 || it.indexedDbCount > 0 }
            .forEach { targets.add(it.origin) }
        return targets
    }

    private suspend fun getLiveTabTitlesByOrigin(pool: OrbitSessionPool): Map<String, String> =
        withContext(Dispatchers.Main.immediate) {
            val map = mutableMapOf<String, String>()
            pool.getLiveSessions().forEach { (tabId, session) ->
                if (!pool.isTabIncognito(tabId)) {
                    val origin = UrlUtils.extractOrigin(session.currentUrl)
                    val title = session.currentTitle?.trim().orEmpty()
                    if (origin != null && title.isNotBlank()) {
                        map[origin] = title
                    }
                }
            }
            map
        }

    companion object {
        fun mapEntitiesToSummaries(
            entities: List<SiteRecordEntity>,
            openTabsByOrigin: Map<String, Int>
        ): List<SiteStorageSummary> = entities.map { entity ->
            SiteStorageSummary(
                origin = entity.origin,
                host = entity.host,
                title = entity.title,
                lastVisitedAt = entity.lastVisitedAt,
                visitCount = entity.visitCount,
                openTabsCount = openTabsByOrigin[entity.origin] ?: 0,
                cookieCount = entity.cookieCount,
                localStorageCount = entity.localStorageCount,
                localStorageBytes = entity.localStorageBytes,
                sessionStorageCount = entity.sessionStorageCount,
                sessionStorageBytes = entity.sessionStorageBytes,
                indexedDbCount = entity.indexedDbCount,
                cacheStorageCount = entity.cacheStorageCount,
                serviceWorkerCount = entity.serviceWorkerCount,
                webStorageUsageBytes = entity.webStorageUsageBytes,
                webStorageQuotaBytes = entity.webStorageQuotaBytes,
                lastInspectedAt = entity.lastInspectedAt
            )
        }
    }
}
