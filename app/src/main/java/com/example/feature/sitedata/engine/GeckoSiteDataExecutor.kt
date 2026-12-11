package com.example.feature.sitedata.engine

import android.content.Context
import com.example.core.common.UrlUtils
import com.example.core.webengine.GeckoRuntimeManager
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.WebEngineSession
import com.example.feature.sitedata.model.CookieEntry
import com.example.feature.sitedata.model.SiteDataCategory
import com.example.feature.sitedata.model.StorageKeyValueEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.StorageController
import java.io.File
import kotlin.coroutines.resume

/**
 * GeckoView-backed site storage & cookie inspector/cleaner operating on live [OrbitSessionPool]
 * tabs (via Orbit Companion WebExtension) and [StorageController] for origin/host data erasure.
 */
class GeckoSiteDataExecutor {

    suspend fun inspectOriginLive(
        origin: String,
        pool: OrbitSessionPool
    ): Pair<Int, LiveJsProbeSnapshot> = withContext(Dispatchers.Main.immediate) {
        val matchingTabs = pool.getLiveSessions().filter { (tabId, session) ->
            !pool.isTabIncognito(tabId) && UrlUtils.extractOrigin(session.currentUrl) == origin
        }
        if (matchingTabs.isEmpty()) {
            return@withContext 0 to LiveJsProbeSnapshot(ok = false)
        }

        var aggregated = LiveJsProbeSnapshot(ok = false)
        val combinedSession = mutableListOf<StorageKeyValueEntry>()
        val combinedCookies = linkedMapOf<String, CookieEntry>()
        var combinedSessionBytes = 0L
        var combinedSessionCount = 0

        matchingTabs.forEachIndexed { index, (_, session) ->
            val raw = runSessionInspect(session, action = "INSPECT")
            if (!raw.isNullOrBlank()) {
                val parsed = OrbitSiteDataBridge.parseInspectPayload(raw)
                if (index == 0) {
                    aggregated = parsed
                }
                combinedSession.addAll(parsed.sessionStorageEntries)
                combinedSessionBytes += parsed.sessionStorageBytes
                combinedSessionCount += parsed.sessionStorageCount
                parsed.cookies.forEach { cookie ->
                    combinedCookies.putIfAbsent("${cookie.name}|${cookie.domain}|${cookie.path}", cookie)
                }
            }
        }

        val finalSnapshot = aggregated.copy(
            sessionStorageEntries = combinedSession.distinctBy { it.key },
            sessionStorageCount = combinedSessionCount,
            sessionStorageBytes = combinedSessionBytes,
            cookies = combinedCookies.values.sortedBy { it.name.lowercase() }
        )
        matchingTabs.size to finalSnapshot
    }

    suspend fun clearSiteCategory(
        origin: String,
        category: SiteDataCategory,
        specificItemKey: String?,
        pool: OrbitSessionPool
    ) {
        val host = UrlUtils.extractHost(origin)
        val matching = withContext(Dispatchers.Main.immediate) {
            pool.getLiveSessions().filter { (tabId, session) ->
                !pool.isTabIncognito(tabId) && UrlUtils.extractOrigin(session.currentUrl) == origin
            }
        }

        when (category) {
            SiteDataCategory.COOKIES -> {
                withContext(Dispatchers.Main.immediate) {
                    matching.forEach { (_, session) ->
                        runSessionInspect(session, action = "COOKIES", keyOrName = specificItemKey)
                    }
                    if (specificItemKey == null && host.isNotBlank()) {
                        clearHostData(host, StorageController.ClearFlags.COOKIES)
                    }
                }
            }

            SiteDataCategory.SESSION_STORAGE -> {
                withContext(Dispatchers.Main.immediate) {
                    matching.forEach { (_, session) ->
                        runSessionInspect(session, action = "SESSION_STORAGE", keyOrName = specificItemKey)
                    }
                }
            }

            SiteDataCategory.LOCAL_STORAGE -> {
                withContext(Dispatchers.Main.immediate) {
                    matching.forEach { (_, session) ->
                        runSessionInspect(session, action = "LOCAL_STORAGE", keyOrName = specificItemKey)
                    }
                    if (specificItemKey == null && host.isNotBlank()) {
                        clearHostData(host, StorageController.ClearFlags.SITE_DATA)
                    }
                }
            }

            SiteDataCategory.INDEXED_DB -> {
                withContext(Dispatchers.Main.immediate) {
                    matching.forEach { (_, session) ->
                        runSessionInspect(session, action = "INDEXED_DB", keyOrName = specificItemKey)
                    }
                    if (specificItemKey == null && host.isNotBlank()) {
                        clearHostData(host, StorageController.ClearFlags.SITE_DATA)
                    }
                }
            }

            SiteDataCategory.CACHE -> {
                val unregisterSw = specificItemKey == null
                withContext(Dispatchers.Main.immediate) {
                    matching.forEach { (_, session) ->
                        runSessionInspect(
                            session = session,
                            action = "CACHE",
                            keyOrName = specificItemKey,
                            unregisterSw = unregisterSw
                        )
                    }
                    if (specificItemKey == null && host.isNotBlank()) {
                        clearHostData(host, StorageController.ClearFlags.ALL_CACHES)
                    }
                }
            }
        }
    }

    suspend fun clearAllForSite(
        origin: String,
        pool: OrbitSessionPool
    ) {
        val host = UrlUtils.extractHost(origin)
        withContext(Dispatchers.Main.immediate) {
            val matching = pool.getLiveSessions().filter { (tabId, session) ->
                !pool.isTabIncognito(tabId) && UrlUtils.extractOrigin(session.currentUrl) == origin
            }
            matching.forEach { (_, session) ->
                runSessionInspect(session, "COOKIES", null)
                runSessionInspect(session, "SESSION_STORAGE", null)
                runSessionInspect(session, "LOCAL_STORAGE", null)
                runSessionInspect(session, "INDEXED_DB", null)
                runSessionInspect(session, "CACHE", null, unregisterSw = true)
            }
            if (host.isNotBlank()) {
                clearHostData(
                    host = host,
                    flags = StorageController.ClearFlags.COOKIES or
                        StorageController.ClearFlags.SITE_DATA or
                        StorageController.ClearFlags.ALL_CACHES
                )
            }
        }
    }

    suspend fun clearCookiesGlobally() = withContext(Dispatchers.Main.immediate) {
        clearGlobalFlags(
            StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.AUTH_SESSIONS
        )
    }

    suspend fun clearSiteStorageGlobally() = withContext(Dispatchers.Main.immediate) {
        clearGlobalFlags(StorageController.ClearFlags.SITE_DATA)
    }

    suspend fun clearHttpAndAppCacheGlobally(context: Context) {
        withContext(Dispatchers.Main.immediate) {
            clearGlobalFlags(StorageController.ClearFlags.ALL_CACHES)
        }
        withContext(Dispatchers.IO) {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name == "image_manager_disk_cache" ||
                    file.name == "http_cache" ||
                    file.name.startsWith("temp_")
                ) {
                    runCatching { file.deleteRecursively() }
                }
            }
        }
    }

    suspend fun clearAllBrowsingData() = withContext(Dispatchers.Main.immediate) {
        clearGlobalFlags(StorageController.ClearFlags.ALL)
    }

    suspend fun clearSessionStorageAllTabs(pool: OrbitSessionPool) = withContext(Dispatchers.Main.immediate) {
        pool.getLiveSessions()
            .filter { (tabId, _) -> !pool.isTabIncognito(tabId) }
            .forEach { (_, session) ->
                runSessionInspect(session, "SESSION_STORAGE", null)
            }
    }

    suspend fun computeEngineDiskTelemetry(context: Context): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val mozillaDir = File(context.filesDir, "mozilla")
        val legacyWebViewDir = (context.applicationInfo.dataDir?.let { File(it) } ?: context.filesDir.parentFile)
            ?.let { File(it, "app_webview") }
        val totalEngineBytes = safeDirSize(mozillaDir) + (legacyWebViewDir?.let(::safeDirSize) ?: 0L)

        var cacheBytes = safeDirSize(context.cacheDir)
        if (mozillaDir.exists()) {
            mozillaDir.walkTopDown()
                .maxDepth(3)
                .filter { it.isDirectory && (it.name == "cache2" || it.name == "startupCache") }
                .forEach { cacheBytes += safeDirSize(it) }
        }
        totalEngineBytes to cacheBytes
    }

    private suspend fun clearHostData(host: String, flags: Long) {
        val controller = GeckoRuntimeManager.storageControllerOrNull() ?: return
        withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                runCatching {
                    controller.clearDataFromHost(host, flags).accept(
                        { _ -> if (cont.isActive) cont.resume(Unit) },
                        { _ -> if (cont.isActive) cont.resume(Unit) }
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    private suspend fun clearGlobalFlags(flags: Long) {
        val controller = GeckoRuntimeManager.storageControllerOrNull() ?: return
        withTimeoutOrNull(3_500L) {
            suspendCancellableCoroutine<Unit> { cont ->
                runCatching {
                    controller.clearData(flags).accept(
                        { _ -> if (cont.isActive) cont.resume(Unit) },
                        { _ -> if (cont.isActive) cont.resume(Unit) }
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    private suspend fun runSessionInspect(
        session: WebEngineSession,
        action: String,
        keyOrName: String? = null,
        unregisterSw: Boolean = false
    ): String? {
        return withTimeoutOrNull(3_200L) {
            suspendCancellableCoroutine<String?> { cont ->
                session.inspectSiteData(
                    action = action,
                    keyOrName = keyOrName,
                    unregisterServiceWorker = unregisterSw
                ) { payload ->
                    if (cont.isActive) cont.resume(payload)
                }
            }
        }
    }

    private fun safeDirSize(root: File): Long {
        if (!root.exists()) return 0L
        return runCatching {
            root.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        }.getOrDefault(0L)
    }
}
