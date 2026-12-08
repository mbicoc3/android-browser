package com.example.feature.browser.webview

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.webengine.AndroidWebViewSession
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.WebEngineSession
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.tabs.preview.TabPreviewStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages live [WebEngineSession] / WebView instances per tabId with:
 * - Per-WebView pause/resume so background tabs stop burning CPU/timers
 * - LRU cap & idle hibernation saving navigation/scroll state via WebView.saveState/restoreState
 * - OS onTrimMemory reaction for low-RAM resilience across 50+ open tabs
 */
class OrbitWebViewPool(
    private val contentBlocker: ContentBlockerEngine,
    private val passwordCoordinator: BrowserPasswordCoordinator? = null
) {
    private val pool = ConcurrentHashMap<String, WebView>()
    private val sessions = ConcurrentHashMap<String, WebEngineSession>()
    private val lruLock = Any()
    private val lruAccessOrder = LinkedHashMap<String, Long>(16, 0.75f, true)
    private val incognitoByTabId = ConcurrentHashMap<String, Boolean>()
    private val sandboxProfileByTabId = ConcurrentHashMap<String, String>()
    private val lastSettingsSignature = ConcurrentHashMap<String, String>()
    private val lastDesktopMode = ConcurrentHashMap<String, Boolean>()
    private val runtimePreferences = ConcurrentHashMap<String, AtomicReference<BrowserPreferences>>()
    private val contextMenuCallbacks = ConcurrentHashMap<String, AtomicReference<((WebContextMenuTarget) -> Unit)?>>()
    private val downloadCallbacks = ConcurrentHashMap<String, AtomicReference<((String, String?, String?) -> Unit)?>>()
    private val detailedDownloadCallbacks = ConcurrentHashMap<String, AtomicReference<((WebDownloadRequest) -> Unit)?>>()
    private val chromeHandlers = ConcurrentHashMap<String, AtomicReference<WebChromeUiHandlers?>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingCaptureRunnables = ConcurrentHashMap<String, Runnable>()
    private var totalHibernatedCount = 0
    private var currentActiveTabId: String? = null

    val previewStore = TabPreviewStore()
    val hibernationStore = WebTabHibernationStore()

    private val _memoryStats = MutableStateFlow(PoolMemoryStats())
    val memoryStats: StateFlow<PoolMemoryStats> = _memoryStats.asStateFlow()

    fun getOrCreate(
        context: Context,
        tab: BrowserTabModel,
        preferences: BrowserPreferences,
        callbacks: WebViewCallbacks,
        onContextMenuRequested: ((WebContextMenuTarget) -> Unit)? = null,
        onDownloadRequested: ((url: String, contentDisposition: String?, mimeType: String?) -> Unit)? = null,
        webChromeUiHandlers: WebChromeUiHandlers? = null,
        restoreSavedState: Boolean = true,
        onDownloadRequestDetailed: ((WebDownloadRequest) -> Unit)? = null
    ): WebView {
        val targetProfile = if (tab.isIncognito) null else tab.sandboxProfileName
        val normalizedProfile = targetProfile.orEmpty()
        var existing = pool[tab.id]
        if (existing != null && sandboxProfileByTabId[tab.id] != normalizedProfile) {
            destroyTab(tab.id)
            existing = null
        }

        val signature = "${tab.isIncognito}_${tab.isDesktopMode}_${preferences.javaScriptEnabled}_${preferences.forceDarkWeb}_${preferences.blockTrackers}_${preferences.cosmeticFilteringEnabled}_${preferences.keepMobileSitesInBrowser}_$normalizedProfile"
        incognitoByTabId[tab.id] = tab.isIncognito
        sandboxProfileByTabId[tab.id] = normalizedProfile
        val prefRef = runtimePreferences.computeIfAbsent(tab.id) { AtomicReference(preferences) }
        prefRef.set(preferences)
        val contextRef = contextMenuCallbacks.computeIfAbsent(tab.id) { AtomicReference(onContextMenuRequested) }
        if (onContextMenuRequested != null) contextRef.set(onContextMenuRequested)
        val downloadRef = downloadCallbacks.computeIfAbsent(tab.id) { AtomicReference(onDownloadRequested) }
        if (onDownloadRequested != null) downloadRef.set(onDownloadRequested)
        val detailedDownloadRef = detailedDownloadCallbacks.computeIfAbsent(tab.id) { AtomicReference(onDownloadRequestDetailed) }
        if (onDownloadRequestDetailed != null) detailedDownloadRef.set(onDownloadRequestDetailed)
        val chromeRef = chromeHandlers.computeIfAbsent(tab.id) { AtomicReference(webChromeUiHandlers) }
        if (webChromeUiHandlers != null) chromeRef.set(webChromeUiHandlers)
        synchronized(lruLock) {
            lruAccessOrder[tab.id] = System.currentTimeMillis()
        }

        if (existing != null) {
            if (lastSettingsSignature[tab.id] != signature) {
                val desktopChanged = lastDesktopMode[tab.id] != tab.isDesktopMode
                OrbitWebViewFactory.applySettings(
                    webView = existing,
                    isIncognito = tab.isIncognito,
                    isDesktopMode = tab.isDesktopMode,
                    preferences = preferences,
                    sandboxProfileName = targetProfile
                )
                lastSettingsSignature[tab.id] = signature
                lastDesktopMode[tab.id] = tab.isDesktopMode
                if (desktopChanged) existing.reload()
            }
            if (!UrlUtils.isStartPage(tab.url)) {
                sessions[tab.id]?.resumeSession()
            } else {
                sessions[tab.id]?.pauseSession()
            }
            return existing
        }

        val poolAwareCallbacks = createPoolAwareCallbacks(tab.id, callbacks)
        val created = OrbitWebViewFactory.createWebView(
            context = context,
            tabId = tab.id,
            isIncognito = tab.isIncognito,
            isDesktopMode = tab.isDesktopMode,
            preferencesProvider = { prefRef.get() },
            contentBlocker = contentBlocker,
            callbacks = poolAwareCallbacks,
            downloadInterceptProvider = { downloadRef.get() },
            chromeHandlersProvider = { chromeRef.get() },
            passwordCoordinator = passwordCoordinator,
            sandboxProfileName = targetProfile,
            detailedDownloadInterceptProvider = { detailedDownloadRef.get() }
        ).apply {
            WebHitTestHelper.attach(
                webView = this,
                tabId = tab.id,
                onContextMenuTarget = { target -> contextRef.get()?.invoke(target) }
            )
        }

        val session = AndroidWebViewSession(created)
        pool[tab.id] = created
        sessions[tab.id] = session
        lastSettingsSignature[tab.id] = signature
        lastDesktopMode[tab.id] = tab.isDesktopMode

        hibernationStore.consumeBundle(tab.id)?.let { savedBundle ->
            if (restoreSavedState && !UrlUtils.isStartPage(tab.url)) {
                if (session.restoreSessionState(savedBundle)) {
                    hibernationStore.markJustRestored(tab.id)
                }
            }
        }
        publishMemoryStats()
        return created
    }

    fun consumeJustRestoredFlag(tabId: String): Boolean = hibernationStore.consumeJustRestored(tabId)

    fun onActiveTabChanged(
        newActiveTabId: String?,
        isActiveTabStartPage: Boolean = false
    ) {
        currentActiveTabId = newActiveTabId
        if (!newActiveTabId.isNullOrBlank() && !isActiveTabStartPage) {
            synchronized(lruLock) {
                lruAccessOrder[newActiveTabId] = System.currentTimeMillis()
            }
        }
        sessions.forEach { (tabId, session) ->
            if (!isActiveTabStartPage && tabId == newActiveTabId) {
                session.resumeSession()
            } else {
                session.pauseSession()
            }
        }
    }

    fun onAppBackgrounded() {
        sessions.values.forEach { it.pauseSession() }
    }

    fun onAppForegrounded(
        activeTabId: String?,
        isActiveTabStartPage: Boolean = false
    ) {
        currentActiveTabId = activeTabId
        if (isActiveTabStartPage || activeTabId.isNullOrBlank()) {
            sessions.values.forEach { it.pauseSession() }
            return
        }
        sessions.forEach { (tabId, session) ->
            if (tabId == activeTabId) {
                session.resumeSession()
            } else {
                session.pauseSession()
            }
        }
    }

    fun hibernateTab(tabId: String, capturePreview: Boolean = true): Boolean {
        val webView = pool[tabId] ?: return false
        val session = sessions[tabId]
        val currentUrl = webView.url?.trim().orEmpty()
        if (capturePreview && currentUrl.isNotBlank() && !UrlUtils.isStartPage(currentUrl)) {
            capturePreviewIfEnabled(tabId = tabId, enabled = true, force = true, expectedUrl = currentUrl)
        }
        if (session != null) {
            val savedBundle = Bundle()
            if (session.saveSessionState(savedBundle) && !savedBundle.isEmpty) {
                hibernationStore.saveBundle(tabId, savedBundle)
            }
        }
        destroyLiveSessionOnly(tabId)
        totalHibernatedCount++
        publishMemoryStats()
        return true
    }

    fun enforcePoolLimit(
        activeTabId: String?,
        tabs: List<BrowserTabModel>,
        preferences: BrowserPreferences,
        nowMs: Long = System.currentTimeMillis()
    ): Set<String> {
        if (pool.isEmpty() || (pool.size == 1 && activeTabId != null && pool.containsKey(activeTabId))) {
            return emptySet()
        }
        val tabsById = tabs.associateBy { it.id }
        val orderedIds = synchronized(lruLock) {
            lruAccessOrder.keys.filter { pool.containsKey(it) } + pool.keys.filter { !lruAccessOrder.containsKey(it) }
        }
        val targets = WebTabHibernationStore.selectPoolEvictionCandidates(
            liveOrderOldestFirst = orderedIds,
            tabsById = tabsById,
            activeTabId = activeTabId,
            preferences = preferences,
            nowMs = nowMs
        )
        if (targets.isEmpty()) return emptySet()
        val hibernated = linkedSetOf<String>()
        targets.forEach { targetId ->
            if (hibernateTab(targetId, capturePreview = preferences.tabPreviewEnabled)) {
                hibernated.add(targetId)
            }
        }
        return hibernated
    }

    fun onTrimMemory(level: Int, activeTabId: String?): Set<String> {
        val hibernated = linkedSetOf<String>()
        if (WebTabHibernationStore.shouldHibernateBackgroundOnTrim(level)) {
            pool.keys.toList()
                .filter { it != activeTabId }
                .forEach { bgTabId ->
                    if (hibernateTab(bgTabId, capturePreview = false)) {
                        hibernated.add(bgTabId)
                    }
                }
        }
        if (WebTabHibernationStore.shouldAggressivelyTrimPreviews(level)) {
            previewStore.trimMemory(aggressive = true)
            hibernationStore.trimHalf()
        } else if (WebTabHibernationStore.shouldHibernateBackgroundOnTrim(level)) {
            previewStore.trimMemory(aggressive = false)
        }
        publishMemoryStats()
        return hibernated
    }

    fun scheduleVisualPreviewCapture(
        tabId: String,
        delayMs: Long = 350L,
        force: Boolean = false,
        minIntervalMs: Long = 1000L,
        expectedUrl: String? = null
    ) {
        if (runtimePreferences[tabId]?.get()?.tabPreviewEnabled != true) return
        cancelPendingCapture(tabId)
        val task = Runnable {
            pendingCaptureRunnables.remove(tabId)
            val enabled = runtimePreferences[tabId]?.get()?.tabPreviewEnabled == true
            capturePreviewIfEnabled(
                tabId = tabId,
                enabled = enabled,
                force = force,
                minIntervalMs = minIntervalMs,
                expectedUrl = expectedUrl
            )
        }
        pendingCaptureRunnables[tabId] = task
        mainHandler.postDelayed(task, delayMs)
    }

    fun getIfPresent(tabId: String): WebView? = pool[tabId]

    fun getSessionIfPresent(tabId: String): WebEngineSession? = sessions[tabId]

    fun isTabLive(tabId: String): Boolean = pool.containsKey(tabId)

    fun capturePreviewIfEnabled(
        tabId: String,
        enabled: Boolean,
        force: Boolean = false,
        minIntervalMs: Long = 1000L,
        expectedUrl: String? = null
    ) {
        if (!enabled) return
        val webView = pool[tabId] ?: return
        previewStore.captureFromWebView(
            tabId = tabId,
            webView = webView,
            force = force,
            minIntervalMs = minIntervalMs,
            expectedUrl = expectedUrl
        )
        publishMemoryStats()
    }

    fun getPreviewBitmap(tabId: String, expectedUrl: String? = null): Bitmap? =
        previewStore.getPreview(tabId, expectedUrl)

    fun clearPreviews() {
        previewStore.clear()
        publishMemoryStats()
    }

    fun getLiveWebViews(): List<Pair<String, WebView>> = pool.entries.map { it.key to it.value }

    fun getAnyLiveWebView(): WebView? = pool.values.firstOrNull()

    fun getOpenTabCount(): Int = pool.size

    fun isTabIncognito(webView: WebView): Boolean {
        val tabId = pool.entries.firstOrNull { it.value === webView }?.key ?: return false
        return incognitoByTabId[tabId] == true
    }

    fun destroyTab(tabId: String) {
        destroyLiveSessionOnly(tabId)
        hibernationStore.remove(tabId)
        previewStore.remove(tabId)
        incognitoByTabId.remove(tabId)
        sandboxProfileByTabId.remove(tabId)
        lastSettingsSignature.remove(tabId)
        lastDesktopMode.remove(tabId)
        runtimePreferences.remove(tabId)
        contextMenuCallbacks.remove(tabId)?.set(null)
        downloadCallbacks.remove(tabId)?.set(null)
        detailedDownloadCallbacks.remove(tabId)?.set(null)
        chromeHandlers.remove(tabId)?.set(null)
        passwordCoordinator?.clearTabState(tabId)
        publishMemoryStats()
    }

    fun destroyAll() {
        pendingCaptureRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        pendingCaptureRunnables.clear()
        pool.values.forEach { OrbitWebViewFactory.releaseDownloadBridge(it) }
        sessions.values.forEach { it.destroySession() }
        sessions.clear()
        pool.clear()
        synchronized(lruLock) {
            lruAccessOrder.clear()
        }
        hibernationStore.clear()
        previewStore.clear()
        incognitoByTabId.clear()
        sandboxProfileByTabId.clear()
        lastSettingsSignature.clear()
        lastDesktopMode.clear()
        runtimePreferences.clear()
        contextMenuCallbacks.values.forEach { it.set(null) }
        contextMenuCallbacks.clear()
        downloadCallbacks.values.forEach { it.set(null) }
        downloadCallbacks.clear()
        detailedDownloadCallbacks.values.forEach { it.set(null) }
        detailedDownloadCallbacks.clear()
        chromeHandlers.values.forEach { it.set(null) }
        chromeHandlers.clear()
        publishMemoryStats()
    }

    private fun destroyLiveSessionOnly(tabId: String) {
        cancelPendingCapture(tabId)
        synchronized(lruLock) {
            lruAccessOrder.remove(tabId)
        }
        val session = sessions.remove(tabId)
        val removedWebView = pool.remove(tabId)
        OrbitWebViewFactory.releaseDownloadBridge(removedWebView)
        session?.destroySession()
    }

    private fun cancelPendingCapture(tabId: String) {
        pendingCaptureRunnables.remove(tabId)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun publishMemoryStats() {
        _memoryStats.value = PoolMemoryStats(
            liveWebViewCount = pool.size,
            savedStateCount = hibernationStore.savedCount(),
            savedStateApproxKb = hibernationStore.approximateSizeKb(),
            previewCacheKb = previewStore.approximateSizeKb(),
            totalHibernatedCount = totalHibernatedCount
        )
    }

    private fun createPoolAwareCallbacks(tabId: String, callbacks: WebViewCallbacks): WebViewCallbacks =
        object : WebViewCallbacks {
            override fun onPageStarted(tabId: String, url: String) {
                cancelPendingCapture(tabId)
                previewStore.invalidateIfUrlChanged(tabId, url)
                callbacks.onPageStarted(tabId, url)
            }

            override fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean) {
                callbacks.onPageFinished(tabId, url, title, canGoBack, canGoForward)
                scheduleVisualPreviewCapture(tabId = tabId, delayMs = 150L, force = true, expectedUrl = url)
            }

            override fun onProgressChanged(tabId: String, progress: Int) = callbacks.onProgressChanged(tabId, progress)
            override fun onTitleReceived(tabId: String, title: String) = callbacks.onTitleReceived(tabId, title)
            override fun onTrackerBlocked(tabId: String) = callbacks.onTrackerBlocked(tabId)
            override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) =
                callbacks.onDirectImageDetected(tabId, imageInfo)
            override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) =
                callbacks.onDownloadRequested(url, contentDisposition, mimeType)
            override fun onDownloadRequested(request: WebDownloadRequest) =
                callbacks.onDownloadRequested(request)
            override fun onDownloadStartedClearLoading(tabId: String) =
                callbacks.onDownloadStartedClearLoading(tabId)
            override fun onDownloadStatusMessage(tabId: String, message: String) =
                callbacks.onDownloadStatusMessage(tabId, message)
            override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) =
                callbacks.onFindMatchesUpdated(tabId, activeMatchOrdinal, numberOfMatches)
            override fun onPageFaviconBitmap(tabId: String, pageUrl: String, bitmap: Bitmap) =
                callbacks.onPageFaviconBitmap(tabId, pageUrl, bitmap)
            override fun onPageFaviconUrls(tabId: String, pageUrl: String, iconUrls: List<String>) =
                callbacks.onPageFaviconUrls(tabId, pageUrl, iconUrls)

            override fun onUrlHistoryUpdated(tabId: String, url: String, canGoBack: Boolean, canGoForward: Boolean, isReload: Boolean, pageTitle: String?) {
                cancelPendingCapture(tabId)
                previewStore.invalidateIfUrlChanged(tabId, url)
                callbacks.onUrlHistoryUpdated(tabId, url, canGoBack, canGoForward, isReload, pageTitle)
                scheduleVisualPreviewCapture(tabId = tabId, delayMs = 380L, force = true, expectedUrl = url)
            }

            override fun onVisualStateReady(tabId: String, url: String?) {
                scheduleVisualPreviewCapture(tabId = tabId, delayMs = 100L, force = true, expectedUrl = url)
            }

            override fun onMainFrameNetworkError(
                tabId: String,
                url: String,
                errorCode: Int,
                description: String
            ) {
                callbacks.onMainFrameNetworkError(tabId, url, errorCode, description)
            }
        }
}
