package com.example.core.webengine

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MINI_BROWSER_SESSION_ID
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.webview.PoolMemoryStats
import com.example.feature.browser.webview.WebTabHibernationStore
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.tabs.preview.TabPreviewStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

typealias WebEngineSessionFactory = (
    context: Context,
    tab: BrowserTabModel,
    preferencesProvider: () -> BrowserPreferences,
    contentBlocker: ContentBlockerEngine,
    callbacks: EngineSessionCallbacks,
    passwordCoordinator: BrowserPasswordCoordinator?,
    contextMenuProvider: () -> ((WebContextMenuTarget) -> Unit)?,
    chromeHandlersProvider: () -> EngineChromeUiHandlers?,
    downloadInterceptProvider: () -> ((EngineDownloadRequest) -> Unit)?,
    onScrollPositionChanged: (Int) -> Unit
) -> WebEngineSession

/**
 * Engine-agnostic session pool managing live [WebEngineSession] instances per tabId with:
 * - Per-session pause/resume (`GeckoSession.setActive`) so background tabs suspend JS/media work
 * - LRU cap and idle hibernation saving navigation/scroll state via [WebTabHibernationStore]
 * - OS `onTrimMemory` reaction and URL-verified [TabPreviewStore] captures
 */
class OrbitSessionPool(
    private val contentBlocker: ContentBlockerEngine,
    private val passwordCoordinator: BrowserPasswordCoordinator? = null,
    private val sessionFactory: WebEngineSessionFactory = OrbitSessionPoolCallbacks::defaultGeckoSessionFactory,
    val previewStore: TabPreviewStore = TabPreviewStore()
) {
    private val sessions = ConcurrentHashMap<String, WebEngineSession>()
    private val lruLock = Any()
    private val lruAccessOrder = LinkedHashMap<String, Long>(16, 0.75f, true)
    private val incognitoByTabId = ConcurrentHashMap<String, Boolean>()
    private val sandboxProfileByTabId = ConcurrentHashMap<String, String>()
    private val openerTabIdByPopupId = ConcurrentHashMap<String, String>()
    private val lastSettingsSignature = ConcurrentHashMap<String, String>()
    private val runtimePreferences = ConcurrentHashMap<String, AtomicReference<BrowserPreferences>>()
    private val contextMenuCallbacks = ConcurrentHashMap<String, AtomicReference<((WebContextMenuTarget) -> Unit)?>>()
    private val downloadCallbacks = ConcurrentHashMap<String, AtomicReference<((String, String?, String?) -> Unit)?>>()
    private val detailedDownloadCallbacks = ConcurrentHashMap<String, AtomicReference<((EngineDownloadRequest) -> Unit)?>>()
    private val chromeHandlers = ConcurrentHashMap<String, AtomicReference<EngineChromeUiHandlers?>>()
    private val scrollCallbacks = ConcurrentHashMap<String, AtomicReference<((String, Int) -> Unit)?>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingCaptureRunnables = ConcurrentHashMap<String, Runnable>()
    private var totalHibernatedCount = 0
    @Volatile
    private var currentActiveTabId: String? = null
    @Volatile
    private var isAppInForeground: Boolean = true
    @Volatile
    private var miniSession: WebEngineSession? = null
    @Volatile
    private var miniIncognito: Boolean = false
    @Volatile
    private var miniDesktopMode: Boolean = false
    @Volatile
    private var miniSettingsSignature: String = ""
    private val miniPrefRef = AtomicReference<BrowserPreferences?>(null)
    private val miniContextRef = AtomicReference<((WebContextMenuTarget) -> Unit)?>(null)
    private val miniChromeRef = AtomicReference<EngineChromeUiHandlers?>(null)
    private val miniDetailedDownloadRef = AtomicReference<((EngineDownloadRequest) -> Unit)?>(null)

    val hibernationStore = WebTabHibernationStore()

    private val _memoryStats = MutableStateFlow(PoolMemoryStats())
    val memoryStats: StateFlow<PoolMemoryStats> = _memoryStats.asStateFlow()

    fun getOrCreate(
        context: Context,
        tab: BrowserTabModel,
        preferences: BrowserPreferences,
        callbacks: EngineSessionCallbacks,
        onContextMenuRequested: ((WebContextMenuTarget) -> Unit)? = null,
        onDownloadRequested: ((url: String, contentDisposition: String?, mimeType: String?) -> Unit)? = null,
        chromeUiHandlers: EngineChromeUiHandlers? = null,
        restoreSavedState: Boolean = true,
        onDownloadRequestDetailed: ((EngineDownloadRequest) -> Unit)? = null,
        onScrollPositionChanged: ((tabId: String, scrollY: Int) -> Unit)? = null,
        resumeImmediately: Boolean = true
    ): WebEngineSession {
        val targetProfile = if (tab.isIncognito) null else tab.sandboxProfileName
        val normalizedProfile = targetProfile.orEmpty()
        var existing = sessions[tab.id]
        if (existing != null && sandboxProfileByTabId[tab.id] != normalizedProfile) {
            destroyTab(tab.id)
            existing = null
        }

        val signature = buildSettingsSignature(tab, preferences, normalizedProfile)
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
        val chromeRef = chromeHandlers.computeIfAbsent(tab.id) { AtomicReference(chromeUiHandlers) }
        if (chromeUiHandlers != null) chromeRef.set(chromeUiHandlers)
        val scrollRef = scrollCallbacks.computeIfAbsent(tab.id) { AtomicReference(onScrollPositionChanged) }
        if (onScrollPositionChanged != null) scrollRef.set(onScrollPositionChanged)

        synchronized(lruLock) {
            lruAccessOrder[tab.id] = System.currentTimeMillis()
        }

        if (existing != null) {
            (existing as? GeckoWebEngineSession)?.let { gecko ->
                gecko.setAppForeground(isAppInForeground)
                gecko.rememberFallbackUrl(tab.url)
            }
            if (lastSettingsSignature[tab.id] != signature) {
                (existing as? GeckoWebEngineSession)?.applyRuntimeSettings(tab.isDesktopMode, preferences)
                lastSettingsSignature[tab.id] = signature
            }
            if (resumeImmediately) {
                if (!UrlUtils.isStartPage(tab.url) && isAppInForeground) {
                    existing.resumeSession()
                } else {
                    existing.pauseSession()
                }
            } else if (UrlUtils.isStartPage(tab.url)) {
                existing.pauseSession()
            }
            return existing
        }

        val poolAwareCallbacks = createPoolAwareCallbacks(callbacks)
        val created = sessionFactory(
            context,
            tab,
            { prefRef.get() },
            contentBlocker,
            poolAwareCallbacks,
            passwordCoordinator,
            { contextRef.get() },
            { chromeRef.get() },
            { detailedDownloadRef.get() },
            { scrollY -> scrollRef.get()?.invoke(tab.id, scrollY) }
        )

        (created as? GeckoWebEngineSession)?.let { gecko ->
            gecko.setAppForeground(isAppInForeground)
            gecko.rememberFallbackUrl(tab.url)
        }
        sessions[tab.id] = created
        lastSettingsSignature[tab.id] = signature

        hibernationStore.consumeBundle(tab.id)?.let { savedBundle ->
            if (restoreSavedState && !UrlUtils.isStartPage(tab.url)) {
                if (created.restoreSessionState(savedBundle)) {
                    hibernationStore.markJustRestored(tab.id)
                }
            }
        }
        publishMemoryStats()
        return created
    }

    fun createDeferredExtensionTabSession(
        context: Context,
        tab: BrowserTabModel,
        preferences: BrowserPreferences,
        callbacks: EngineSessionCallbacks,
        initialDispatchedUrl: String? = null,
        openerTabId: String? = null
    ): org.mozilla.geckoview.GeckoSession {
        val targetProfile = if (tab.isIncognito) null else tab.sandboxProfileName
        val normalizedProfile = targetProfile.orEmpty()
        val signature = buildSettingsSignature(tab, preferences, normalizedProfile)
        incognitoByTabId[tab.id] = tab.isIncognito
        sandboxProfileByTabId[tab.id] = normalizedProfile
        val validOpenerId = openerTabId?.takeIf { it.isNotBlank() && it != tab.id }
        if (validOpenerId != null) {
            openerTabIdByPopupId[tab.id] = validOpenerId
        }
        val prefRef = runtimePreferences.computeIfAbsent(tab.id) { AtomicReference(preferences) }
        prefRef.set(preferences)
        val contextRef = contextMenuCallbacks.computeIfAbsent(tab.id) {
            AtomicReference(validOpenerId?.let { contextMenuCallbacks[it]?.get() })
        }
        val downloadRef = downloadCallbacks.computeIfAbsent(tab.id) {
            AtomicReference(validOpenerId?.let { downloadCallbacks[it]?.get() })
        }
        val detailedDownloadRef = detailedDownloadCallbacks.computeIfAbsent(tab.id) {
            AtomicReference(validOpenerId?.let { detailedDownloadCallbacks[it]?.get() })
        }
        val chromeRef = chromeHandlers.computeIfAbsent(tab.id) {
            AtomicReference(validOpenerId?.let { chromeHandlers[it]?.get() })
        }
        val scrollRef = scrollCallbacks.computeIfAbsent(tab.id) {
            AtomicReference(validOpenerId?.let { scrollCallbacks[it]?.get() })
        }

        synchronized(lruLock) {
            lruAccessOrder[tab.id] = System.currentTimeMillis()
        }

        val poolAwareCallbacks = createPoolAwareCallbacks(callbacks)
        val created = GeckoWebEngineSession(
            context = context,
            tabId = tab.id,
            isIncognito = tab.isIncognito,
            sandboxProfileName = targetProfile,
            initialDesktopMode = tab.isDesktopMode,
            preferencesProvider = { prefRef.get() },
            contentBlocker = contentBlocker,
            callbacks = poolAwareCallbacks,
            passwordCoordinator = passwordCoordinator,
            contextMenuProvider = { contextRef.get() },
            chromeHandlersProvider = { chromeRef.get() },
            downloadInterceptProvider = { detailedDownloadRef.get() },
            onScrollPositionChanged = { scrollY -> scrollRef.get()?.invoke(tab.id, scrollY) },
            deferOpen = true,
            initialDispatchedUrl = initialDispatchedUrl
        )
        sessions[tab.id] = created
        lastSettingsSignature[tab.id] = signature
        publishMemoryStats()
        return created.geckoSession
    }

    fun applyGlobalPreferences(preferences: BrowserPreferences) {
        if (GeckoRuntimeManager.isInitialized()) {
            GeckoRuntimeManager.applyPreferences(preferences)
        }
        runtimePreferences.forEach { (tabId, ref) ->
            ref.set(preferences)
            val session = sessions[tabId] as? GeckoWebEngineSession ?: return@forEach
            val desktop = session.isDesktopModeEnabled
            val isIncognito = incognitoByTabId[tabId] == true
            val profile = sandboxProfileByTabId[tabId].orEmpty()
            val nextSig = buildSettingsSignature(isIncognito, desktop, preferences, profile)
            if (lastSettingsSignature[tabId] != nextSig) {
                session.applyRuntimeSettings(desktop, preferences)
                lastSettingsSignature[tabId] = nextSig
            }
        }
        miniPrefRef.set(preferences)
        (miniSession as? GeckoWebEngineSession)?.let { activeMini ->
            val nextMiniSig = buildSettingsSignature(miniIncognito, miniDesktopMode, preferences, "")
            if (miniSettingsSignature != nextMiniSig) {
                activeMini.applyRuntimeSettings(miniDesktopMode, preferences)
                miniSettingsSignature = nextMiniSig
            }
        }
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
        val keepAliveOpenerIds = if (isActiveTabStartPage || !isAppInForeground) emptySet() else collectActiveOpenerIds(newActiveTabId)
        sessions.forEach { (tabId, session) ->
            when {
                isAppInForeground && !isActiveTabStartPage && tabId == newActiveTabId -> session.resumeSession()
                tabId in keepAliveOpenerIds -> (session as? GeckoWebEngineSession)?.keepAliveWithoutFocus()
                else -> session.pauseSession()
            }
        }
    }

    fun getOpenerTabId(popupTabId: String): String? = openerTabIdByPopupId[popupTabId]

    private fun collectActiveOpenerIds(activeTabId: String?): Set<String> {
        if (activeTabId.isNullOrBlank()) return emptySet()
        val result = linkedSetOf<String>()
        var current: String? = openerTabIdByPopupId[activeTabId]
        var depth = 0
        while (!current.isNullOrBlank() && depth < 4 && current != activeTabId && result.add(current)) {
            current = openerTabIdByPopupId[current]
            depth++
        }
        return result
    }

    fun onAppBackgrounded() {
        isAppInForeground = false
        sessions.values.forEach { session ->
            (session as? GeckoWebEngineSession)?.setAppForeground(false)
            session.pauseSession()
        }
        miniSession?.let { mini ->
            (mini as? GeckoWebEngineSession)?.setAppForeground(false)
            mini.pauseSession()
        }
    }

    fun onAppForegrounded(
        activeTabId: String?,
        isActiveTabStartPage: Boolean = false
    ) {
        isAppInForeground = true
        currentActiveTabId = activeTabId
        sessions.values.forEach { (it as? GeckoWebEngineSession)?.setAppForeground(true) }
        (miniSession as? GeckoWebEngineSession)?.setAppForeground(true)
        if (isActiveTabStartPage || activeTabId.isNullOrBlank()) {
            sessions.values.forEach { it.pauseSession() }
            return
        }
        val keepAliveOpenerIds = collectActiveOpenerIds(activeTabId)
        sessions.forEach { (tabId, session) ->
            when {
                tabId == activeTabId -> {
                    val gecko = session as? GeckoWebEngineSession
                    if (gecko != null) gecko.resumeSession(forceActiveSync = true) else session.resumeSession()
                }
                tabId in keepAliveOpenerIds -> (session as? GeckoWebEngineSession)?.keepAliveWithoutFocus()
                else -> session.pauseSession()
            }
        }
    }

    fun hibernateTab(tabId: String, capturePreview: Boolean = true): Boolean {
        val session = sessions[tabId] ?: return false
        val currentUrl = session.currentUrl?.trim().orEmpty()
        if (capturePreview && currentUrl.isNotBlank() && !UrlUtils.isStartPage(currentUrl)) {
            capturePreviewIfEnabled(tabId = tabId, enabled = true, force = true, expectedUrl = currentUrl)
        }
        val savedBundle = Bundle()
        if (session.saveSessionState(savedBundle) && !savedBundle.isEmpty) {
            hibernationStore.saveBundle(tabId, savedBundle)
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
        if (sessions.isEmpty() || (sessions.size == 1 && activeTabId != null && sessions.containsKey(activeTabId))) {
            return emptySet()
        }
        val tabsById = tabs.associateBy { it.id }
        val orderedIds = synchronized(lruLock) {
            lruAccessOrder.keys.filter { sessions.containsKey(it) } +
                sessions.keys.filter { !lruAccessOrder.containsKey(it) }
        }
        val protectedOpenerIds = collectActiveOpenerIds(activeTabId)
        val targets = WebTabHibernationStore.selectPoolEvictionCandidates(
            liveOrderOldestFirst = orderedIds,
            tabsById = tabsById,
            activeTabId = activeTabId,
            preferences = preferences,
            nowMs = nowMs,
            protectedTabIds = protectedOpenerIds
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
            val protectedOpenerIds = collectActiveOpenerIds(activeTabId)
            sessions.keys.toList()
                .filter { it != activeTabId && it !in protectedOpenerIds }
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
        if (!isAppInForeground) return
        if (!force && currentActiveTabId != null && tabId != currentActiveTabId) return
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

    fun getSessionIfPresent(tabId: String): WebEngineSession? = sessions[tabId]

    fun isTabLive(tabId: String): Boolean = sessions.containsKey(tabId)

    fun isTabIncognito(tabId: String): Boolean = incognitoByTabId[tabId] == true

    fun findTabIdForUrl(pageUrl: String): String? {
        if (pageUrl.isBlank()) return null
        val activeId = currentActiveTabId
        if (activeId != null && sessions[activeId]?.currentUrl == pageUrl) {
            return activeId
        }
        sessions.entries.firstOrNull { it.value.currentUrl == pageUrl }?.let { return it.key }
        val targetHost = UrlUtils.extractHost(pageUrl).lowercase()
        if (targetHost.isBlank()) return activeId
        if (activeId != null && UrlUtils.extractHost(sessions[activeId]?.currentUrl.orEmpty()).equals(targetHost, ignoreCase = true)) {
            return activeId
        }
        return sessions.entries.firstOrNull {
            UrlUtils.extractHost(it.value.currentUrl.orEmpty()).equals(targetHost, ignoreCase = true)
        }?.key ?: activeId
    }

    fun capturePreviewIfEnabled(
        tabId: String,
        enabled: Boolean,
        force: Boolean = false,
        minIntervalMs: Long = 1000L,
        expectedUrl: String? = null
    ) {
        if (!enabled) return
        val session = sessions[tabId] ?: return
        previewStore.captureFromSession(
            tabId = tabId,
            session = session,
            force = force,
            minIntervalMs = minIntervalMs,
            expectedUrl = expectedUrl,
            onCompleted = { publishMemoryStats() }
        )
    }

    fun getPreviewBitmap(tabId: String, expectedUrl: String? = null): Bitmap? =
        previewStore.getPreview(tabId, expectedUrl)

    fun clearPreviews() {
        previewStore.clear()
        publishMemoryStats()
    }

    fun getLiveSessions(): List<Pair<String, WebEngineSession>> =
        sessions.entries.map { it.key to it.value }

    fun getAnyLiveSession(): WebEngineSession? = sessions.values.firstOrNull()

    fun getOpenTabCount(): Int = sessions.size

    fun destroyTab(tabId: String) {
        destroyLiveSessionOnly(tabId)
        hibernationStore.remove(tabId)
        previewStore.remove(tabId)
        incognitoByTabId.remove(tabId)
        sandboxProfileByTabId.remove(tabId)
        openerTabIdByPopupId.remove(tabId)
        openerTabIdByPopupId.entries.removeIf { it.value == tabId }
        lastSettingsSignature.remove(tabId)
        runtimePreferences.remove(tabId)
        contextMenuCallbacks.remove(tabId)?.set(null)
        downloadCallbacks.remove(tabId)?.set(null)
        detailedDownloadCallbacks.remove(tabId)?.set(null)
        chromeHandlers.remove(tabId)?.set(null)
        scrollCallbacks.remove(tabId)?.set(null)
        passwordCoordinator?.clearTabState(tabId)
        publishMemoryStats()
    }

    fun getOrCreateMiniSession(
        context: Context,
        isIncognito: Boolean,
        preferences: BrowserPreferences,
        callbacks: EngineSessionCallbacks,
        isDesktopMode: Boolean = miniDesktopMode,
        onContextMenuRequested: ((WebContextMenuTarget) -> Unit)? = null,
        chromeUiHandlers: EngineChromeUiHandlers? = null,
        onDownloadRequestDetailed: ((EngineDownloadRequest) -> Unit)? = null
    ): WebEngineSession {
        miniPrefRef.set(preferences)
        if (onContextMenuRequested != null) miniContextRef.set(onContextMenuRequested)
        if (chromeUiHandlers != null) miniChromeRef.set(chromeUiHandlers)
        if (onDownloadRequestDetailed != null) miniDetailedDownloadRef.set(onDownloadRequestDetailed)
        var existing = miniSession
        if (existing != null && miniIncognito != isIncognito) {
            destroyMiniSession()
            existing = null
        }
        val sig = buildSettingsSignature(isIncognito, isDesktopMode, preferences, "")
        if (existing != null) {
            if (miniSettingsSignature != sig) {
                (existing as? GeckoWebEngineSession)?.applyRuntimeSettings(isDesktopMode, preferences)
                miniDesktopMode = isDesktopMode
                miniSettingsSignature = sig
            }
            return existing
        }
        val created = OrbitSessionPoolCallbacks.createDetachedMiniSession(
            context = context,
            sessionId = MINI_BROWSER_SESSION_ID,
            isIncognito = isIncognito,
            preferencesProvider = { miniPrefRef.get() ?: preferences },
            contentBlocker = contentBlocker,
            callbacks = callbacks,
            passwordCoordinator = passwordCoordinator,
            contextMenuProvider = { miniContextRef.get() },
            chromeHandlersProvider = { miniChromeRef.get() },
            downloadInterceptProvider = { miniDetailedDownloadRef.get() }
        )
        if (isDesktopMode) {
            (created as? GeckoWebEngineSession)?.applyRuntimeSettings(true, preferences)
        }
        miniIncognito = isIncognito
        miniDesktopMode = isDesktopMode
        miniSettingsSignature = sig
        miniSession = created
        return created
    }

    fun setMiniDesktopMode(enabled: Boolean, preferences: BrowserPreferences) {
        miniDesktopMode = enabled
        val activeMini = miniSession as? GeckoWebEngineSession ?: return
        val nextSig = buildSettingsSignature(miniIncognito, enabled, preferences, "")
        if (miniSettingsSignature != nextSig) {
            activeMini.applyRuntimeSettings(enabled, preferences)
            miniSettingsSignature = nextSig
        }
    }

    fun getMiniSessionIfPresent(): WebEngineSession? = miniSession

    fun markExternalSystemAutofillApplied(tabId: String) {
        passwordCoordinator?.markExternalSystemAutofillApplied(tabId)
    }

    fun destroyMiniSession() {
        miniSession?.destroySession()
        miniSession = null
        miniDesktopMode = false
        miniSettingsSignature = ""
        miniContextRef.set(null)
        miniChromeRef.set(null)
        miniDetailedDownloadRef.set(null)
        passwordCoordinator?.clearTabState(MINI_BROWSER_SESSION_ID)
    }

    fun destroyAll() {
        destroyMiniSession()
        pendingCaptureRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        pendingCaptureRunnables.clear()
        sessions.values.forEach { it.destroySession() }
        sessions.clear()
        synchronized(lruLock) {
            lruAccessOrder.clear()
        }
        hibernationStore.clear()
        previewStore.clear()
        incognitoByTabId.clear()
        sandboxProfileByTabId.clear()
        openerTabIdByPopupId.clear()
        lastSettingsSignature.clear()
        runtimePreferences.clear()
        contextMenuCallbacks.values.forEach { it.set(null) }
        contextMenuCallbacks.clear()
        downloadCallbacks.values.forEach { it.set(null) }
        downloadCallbacks.clear()
        detailedDownloadCallbacks.values.forEach { it.set(null) }
        detailedDownloadCallbacks.clear()
        chromeHandlers.values.forEach { it.set(null) }
        chromeHandlers.clear()
        scrollCallbacks.values.forEach { it.set(null) }
        scrollCallbacks.clear()
        publishMemoryStats()
    }

    private fun destroyLiveSessionOnly(tabId: String) {
        cancelPendingCapture(tabId)
        synchronized(lruLock) {
            lruAccessOrder.remove(tabId)
        }
        sessions.remove(tabId)?.destroySession()
    }

    private fun cancelPendingCapture(tabId: String) {
        pendingCaptureRunnables.remove(tabId)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun publishMemoryStats() {
        _memoryStats.value = PoolMemoryStats(
            liveWebViewCount = sessions.size,
            savedStateCount = hibernationStore.savedCount(),
            savedStateApproxKb = hibernationStore.approximateSizeKb(),
            previewCacheKb = previewStore.approximateSizeKb(),
            totalHibernatedCount = totalHibernatedCount
        )
    }

    private fun buildSettingsSignature(
        tab: BrowserTabModel,
        preferences: BrowserPreferences,
        normalizedProfile: String
    ): String = buildSettingsSignature(tab.isIncognito, tab.isDesktopMode, preferences, normalizedProfile)

    private fun buildSettingsSignature(
        isIncognito: Boolean,
        isDesktopMode: Boolean,
        preferences: BrowserPreferences,
        normalizedProfile: String
    ): String {
        return "${isIncognito}_${isDesktopMode}_${preferences.javaScriptEnabled}_" +
            "${preferences.forceDarkWeb}_${preferences.blockTrackers}_${preferences.cosmeticFilteringEnabled}_" +
            "${preferences.keepMobileSitesInBrowser}_${preferences.systemAutofillEnabled}_" +
            "${preferences.systemAutofillInPrivateTabs}_${preferences.browserAutofillMode.name}_$normalizedProfile"
    }

    private fun createPoolAwareCallbacks(callbacks: EngineSessionCallbacks): EngineSessionCallbacks =
        OrbitSessionPoolCallbacks.createPoolAwareCallbacks(
            callbacks = callbacks,
            previewStore = previewStore,
            cancelPendingCapture = ::cancelPendingCapture,
            scheduleVisualPreviewCapture = { tabId, delayMs, force, minIntervalMs, expectedUrl ->
                scheduleVisualPreviewCapture(
                    tabId = tabId,
                    delayMs = delayMs,
                    force = force,
                    minIntervalMs = minIntervalMs,
                    expectedUrl = expectedUrl
                )
            }
        )
}
