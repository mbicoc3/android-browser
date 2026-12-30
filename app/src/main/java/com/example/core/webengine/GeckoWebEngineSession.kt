package com.example.core.webengine

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.autofill.SystemAutofillHelper
import com.example.feature.passwords.domain.DomainMatcher
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference

/**
 * Mozilla GeckoView-backed [WebEngineSession] wrapping [GeckoSession] and Orbit's
 * Companion WebExtension native messaging port.
 */
class GeckoWebEngineSession(
    context: Context,
    val tabId: String,
    val isIncognito: Boolean,
    val sandboxProfileName: String?,
    initialDesktopMode: Boolean,
    private val preferencesProvider: () -> BrowserPreferences,
    private val contentBlocker: ContentBlockerEngine,
    private val callbacks: EngineSessionCallbacks,
    private val passwordCoordinator: BrowserPasswordCoordinator? = null,
    private val contextMenuProvider: () -> ((WebContextMenuTarget) -> Unit)? = { null },
    private val chromeHandlersProvider: () -> EngineChromeUiHandlers? = { null },
    private val downloadInterceptProvider: () -> ((EngineDownloadRequest) -> Unit)? = { null },
    private val onScrollPositionChanged: (scrollY: Int) -> Unit = {},
    deferOpen: Boolean = false,
    initialDispatchedUrl: String? = null
) : WebEngineSession {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val blobStaging = GeckoBlobStagingHelper(
        appContext = appContext,
        onDownloadStaged = ::dispatchDownloadRequest,
        onError = { reason -> callbacks.onDownloadStatusMessage(tabId, reason) }
    )
    private val companionHost = GeckoCompanionSessionHost(
        tabId = tabId,
        isIncognito = isIncognito,
        mainHandler = mainHandler,
        preferencesProvider = preferencesProvider,
        contentBlocker = contentBlocker,
        callbacks = callbacks,
        passwordCoordinator = passwordCoordinator,
        blobStaging = blobStaging,
        urlProvider = { _currentUrl },
        externalSystemAutofillProvider = { SystemAutofillHelper.isExternalProviderActive(appContext) },
        onDownloadRequested = ::dispatchDownloadRequest
    )

    override val backend: WebEngineBackend = WebEngineBackend.MOZILLA_GECKOVIEW

    @Volatile private var _currentUrl: String? = null
    override val currentUrl: String? get() = _currentUrl

    @Volatile private var _currentTitle: String? = null
    override val currentTitle: String? get() = _currentTitle

    @Volatile private var _canGoBack: Boolean = false
    override val canGoBack: Boolean get() = _canGoBack

    @Volatile private var _canGoForward: Boolean = false
    override val canGoForward: Boolean get() = _canGoForward

    @Volatile private var _lastDispatchedUrl: String? = initialDispatchedUrl
    override val lastDispatchedUrl: String? get() = _lastDispatchedUrl

    @Volatile private var _pendingTargetUrl: String? = null
    @Volatile private var _errorTargetUrl: String? = null
    @Volatile private var _errorDataUri: String? = null

    @Volatile private var currentDocHost: String? = null
    @Volatile private var desktopMode: Boolean = initialDesktopMode
    @Volatile private var latestSessionState: GeckoSession.SessionState? = null
    @Volatile private var attachedGeckoViewRef: WeakReference<GeckoView>? = null
    @Volatile private var isOpen = false
    @Volatile private var hasEverOpened = false
    @Volatile private var needsDisplayRebind = false
    @Volatile private var deferredExternalOpenPending = deferOpen
    @Volatile private var isSessionActive = false
    @Volatile private var isEngineActive = !deferOpen
    @Volatile private var isEngineFocused = !deferOpen
    @Volatile private var isAppInForeground = true
    @Volatile private var isDestroyed = false
    internal val isClosedOrDestroyed: Boolean get() = isDestroyed
    @Volatile private var needsRecoveryOnResume = false
    @Volatile private var hasCompositedSinceOpen = false
    @Volatile private var hasCompositedSinceAttach = false
    @Volatile private var blankRecoveryAttemptedForOpen = false
    @Volatile private var isCurrentlyLoading = false
    @Volatile private var lastCrashRecoveryAtMs = 0L
    @Volatile private var lastLoadFailed = false
    @Volatile private var fallbackTabUrl: String? = initialDispatchedUrl
    @Volatile private var pendingBlankWatchdog: Runnable? = null

    val isDesktopModeEnabled: Boolean get() = desktopMode

    @Volatile var lastKnownScrollY: Int = 0
        private set

    val geckoSession: GeckoSession

    init {
        GeckoSessionDelegates.setAppContext(appContext)
        val prefs = preferencesProvider()
        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(isIncognito)
            .apply {
                if (!isIncognito && !sandboxProfileName.isNullOrBlank()) {
                    contextId(sandboxProfileName)
                }
            }
            .useTrackingProtection(prefs.blockTrackers)
            .allowJavascript(prefs.javaScriptEnabled)
            .userAgentMode(
                if (initialDesktopMode) {
                    GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                }
            )
            .build()

        geckoSession = GeckoSession(settings)
        attachDelegates()
        if (!deferOpen) {
            ensureOpen()
            val runtime = GeckoRuntimeManager.getOrCreate(appContext, prefs)
            companionHost.installOn(runtime, geckoSession)
        }
        GeckoRuntimeManager.getSessionExtensionHost()?.registerSession(tabId, geckoSession, isSessionActive)
    }

    fun attachGeckoView(view: GeckoView?) {
        val previous = attachedGeckoViewRef?.get()
        if (previous !== view) {
            hasCompositedSinceAttach = false
        }
        attachedGeckoViewRef = view?.let { WeakReference(it) }
    }

    fun detachGeckoView(view: GeckoView) {
        if (attachedGeckoViewRef?.get() === view) {
            attachedGeckoViewRef = null
            hasCompositedSinceAttach = false
            cancelBlankWatchdog()
        }
    }

    internal fun onHostWindowHidden() {
        hasCompositedSinceAttach = false
        cancelBlankWatchdog()
    }

    internal fun onHostWindowVisible() {
        if (isDestroyed || !isAppInForeground) return
        val view = attachedGeckoViewRef?.get() as? OrbitGeckoView ?: return
        if (!geckoSession.isOpen) return
        val needsRefresh = GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
            isAppForeground = isAppInForeground,
            isViewAttached = view.isAttachedToWindow,
            hasCompositedSinceAttach = hasCompositedSinceAttach,
            needsDisplayRebind = needsDisplayRebind
        )
        if (needsRefresh) {
            if (needsDisplayRebind || view.session !== geckoSession) {
                rebindDisplayIfNeeded(force = true)
            }
            if (isSessionActive) {
                isEngineActive = true
                isEngineFocused = true
                runCatching {
                    geckoSession.setActive(true)
                    geckoSession.setFocused(true)
                }
            }
            view.refreshSurfaceIfAttached()
        }
        scheduleBlankRecoveryWatchdogIfNeeded()
    }

    internal val hasPaintedForCurrentOpen: Boolean
        get() = hasCompositedSinceOpen

    internal fun setAppForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (!inForeground) {
            cancelBlankWatchdog()
        }
    }

    internal fun rememberFallbackUrl(url: String?) {
        if (!url.isNullOrBlank() && !UrlUtils.isStartPage(url) && url != UrlUtils.POPUP_BLANK_URL) {
            fallbackTabUrl = url
        }
    }

    internal fun consumeDisplayRebindPending(): Boolean {
        val pending = needsDisplayRebind
        needsDisplayRebind = false
        return pending
    }

    internal fun rebindDisplayIfNeeded(force: Boolean = false) {
        if (isDestroyed) return
        val perform = {
            val view = attachedGeckoViewRef?.get()
            if (view != null && !isDestroyed && geckoSession.isOpen) {
                if (force || needsDisplayRebind || view.session !== geckoSession) {
                    needsDisplayRebind = false
                    if (view.session != null) {
                        runCatching { view.releaseSession() }
                    }
                    runCatching { view.setSession(geckoSession) }
                    if (view is OrbitGeckoView) {
                        view.refreshSurfaceIfAttached()
                    } else {
                        view.requestLayout()
                        view.postInvalidateOnAnimation()
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) perform() else mainHandler.post { perform() }
    }

    fun applyRuntimeSettings(isDesktopMode: Boolean, preferences: BrowserPreferences) {
        val desktopChanged = desktopMode != isDesktopMode
        desktopMode = isDesktopMode
        geckoSession.settings.apply {
            allowJavascript = preferences.javaScriptEnabled
            useTrackingProtection = preferences.blockTrackers
            userAgentMode = if (isDesktopMode) {
                GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            } else {
                GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            }
        }
        companionHost.pushSessionConfig(_currentUrl)
        if (desktopChanged && !UrlUtils.isStartPage(_currentUrl)) {
            reloadInternal(bypassCache = false)
        }
    }

    override fun loadUrl(url: String) {
        if (isDestroyed || url.isBlank()) return
        cancelBlankWatchdog()
        deferredExternalOpenPending = false
        lastLoadFailed = false
        needsRecoveryOnResume = false
        blankRecoveryAttemptedForOpen = false
        isCurrentlyLoading = true
        _lastDispatchedUrl = url
        _pendingTargetUrl = url
        rememberFallbackUrl(url)
        _errorTargetUrl = null
        _errorDataUri = null
        ensureOpen(markRecoveryIfReopened = false)
        rebindDisplayIfNeeded(force = false)
        geckoSession.loadUri(url)
    }

    override fun reload() = reloadInternal(bypassCache = false)

    override fun reloadBypassingCache() = reloadInternal(bypassCache = true)

    private fun reloadInternal(bypassCache: Boolean) {
        if (isDestroyed) return
        cancelBlankWatchdog()
        deferredExternalOpenPending = false
        val flags = GeckoSessionRuntimeSupport.resolveReloadFlags(
            forceBypassCache = bypassCache,
            lastLoadFailed = lastLoadFailed
        )
        val wasOpen = isOpen && geckoSession.isOpen
        val wasUnrendered = !hasCompositedSinceOpen || !hasCompositedSinceAttach || needsRecoveryOnResume
        val recoveryUrl = pickEffectiveRecoveryUrl()
        lastLoadFailed = false
        needsRecoveryOnResume = false
        blankRecoveryAttemptedForOpen = true
        val reopened = ensureOpen(markRecoveryIfReopened = false)
        val shouldLoad = GeckoSessionRuntimeSupport.shouldReloadViaLoadUri(
            wasOpen = wasOpen && !reopened,
            isSessionBlankOrUnrendered = wasUnrendered,
            lastLoadFailed = flags == GeckoSession.LOAD_FLAGS_BYPASS_CACHE,
            hasRecoverableUrl = !recoveryUrl.isNullOrBlank(),
            currentUrl = _currentUrl
        )
        if (reopened || needsDisplayRebind || wasUnrendered) {
            rebindDisplayIfNeeded(force = true)
            (attachedGeckoViewRef?.get() as? OrbitGeckoView)?.refreshSurfaceIfAttached()
        }
        if (isAppInForeground && !isSessionActive) {
            isSessionActive = true
            isEngineActive = true
            isEngineFocused = true
            runCatching {
                geckoSession.setActive(true)
                geckoSession.setFocused(true)
                GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, true)
            }
            GeckoRuntimeManager.getSessionExtensionHost()?.onSessionActiveChanged(tabId, geckoSession, true)
        }
        isCurrentlyLoading = true
        if (shouldLoad && !recoveryUrl.isNullOrBlank()) {
            _pendingTargetUrl = recoveryUrl
            geckoSession.load(GeckoSession.Loader().uri(recoveryUrl).flags(flags))
        } else {
            geckoSession.reload(flags)
        }
    }

    override fun stopLoading() {
        syncExternalOpenStateIfNeeded()
        isCurrentlyLoading = false
        if (!isDestroyed && (isOpen || geckoSession.isOpen)) geckoSession.stop()
        mainHandler.post { callbacks.onDownloadStartedClearLoading(tabId) }
    }

    override fun goBack() {
        syncExternalOpenStateIfNeeded()
        if (!isDestroyed && (isOpen || geckoSession.isOpen)) geckoSession.goBack()
    }

    override fun goForward() {
        syncExternalOpenStateIfNeeded()
        if (!isDestroyed && (isOpen || geckoSession.isOpen)) geckoSession.goForward()
    }

    override fun findAllAsync(query: String) {
        if (isDestroyed) return
        if (query.isBlank()) {
            clearMatches()
            return
        }
        ensureOpen()
        geckoSession.finder.find(query, 0).accept(
            { res -> if (res != null) callbacks.onFindMatchesUpdated(tabId, res.current, res.total) },
            { _ -> callbacks.onFindMatchesUpdated(tabId, 0, 0) }
        )
    }

    override fun findNext(forward: Boolean) {
        if (isDestroyed || (!isOpen && !geckoSession.isOpen)) return
        val flags = if (forward) 0 else GeckoSession.FINDER_FIND_BACKWARDS
        geckoSession.finder.find(null, flags).accept(
            { res -> if (res != null) callbacks.onFindMatchesUpdated(tabId, res.current, res.total) },
            { _ -> }
        )
    }

    override fun clearMatches() {
        if (!isDestroyed && (isOpen || geckoSession.isOpen)) geckoSession.finder.clear()
    }

    override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) {
        onResult?.invoke(null)
    }

    override fun clearHttpCache() {
        GeckoRuntimeManager.storageControllerOrNull()?.clearData(StorageController.ClearFlags.ALL_CACHES)
    }

    override fun pauseSession() {
        if (isDestroyed) return
        cancelBlankWatchdog()
        syncExternalOpenStateIfNeeded()
        if (!isOpen && !geckoSession.isOpen) {
            isSessionActive = false
            isEngineActive = false
            isEngineFocused = false
            return
        }
        if (!GeckoSessionRuntimeSupport.shouldPauseEngineSession(
                isSessionActive = isSessionActive,
                isEngineActive = isEngineActive,
                isEngineFocused = isEngineFocused
            )
        ) {
            return
        }
        isSessionActive = false
        isEngineActive = false
        isEngineFocused = false
        runCatching {
            GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, false)
            geckoSession.setFocused(false)
        }
        runCatching { geckoSession.flushSessionState() }
        runCatching { geckoSession.setActive(false) }
        GeckoRuntimeManager.getSessionExtensionHost()?.onSessionActiveChanged(tabId, geckoSession, false)
    }

    override fun resumeSession() = resumeSession(forceActiveSync = false)

    internal fun resumeSession(forceActiveSync: Boolean) {
        if (isDestroyed) return
        syncExternalOpenStateIfNeeded()
        if (deferredExternalOpenPending && !geckoSession.isOpen) {
            isSessionActive = true
            return
        }
        val pendingRecovery = needsRecoveryOnResume
        val reopened = ensureOpen(markRecoveryIfReopened = true)
        val shouldRecoverNow = isAppInForeground &&
            (pendingRecovery || (reopened && hasRecoverableTarget()))
        if (shouldRecoverNow) {
            needsRecoveryOnResume = false
        }
        if (reopened || needsDisplayRebind) {
            rebindDisplayIfNeeded(force = reopened)
        }
        val shouldActivate = !isSessionActive || forceActiveSync || reopened || shouldRecoverNow
        if (shouldActivate && isAppInForeground) {
            val wasActive = isSessionActive
            isSessionActive = true
            isEngineActive = true
            isEngineFocused = true
            runCatching { geckoSession.setActive(true) }
            runCatching {
                geckoSession.setFocused(true)
                GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, true)
            }
            if (!wasActive || forceActiveSync) {
                GeckoRuntimeManager.getSessionExtensionHost()?.onSessionActiveChanged(tabId, geckoSession, true)
            }
            val view = attachedGeckoViewRef?.get()
            val needsSurfaceRefresh = view is OrbitGeckoView && (
                GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
                    isAppForeground = isAppInForeground,
                    isViewAttached = view.isAttachedToWindow,
                    hasCompositedSinceAttach = hasCompositedSinceAttach,
                    needsDisplayRebind = needsDisplayRebind
                ) || view.session !== geckoSession
            )
            if (needsSurfaceRefresh) {
                view.refreshSurfaceIfAttached()
            } else {
                view?.postInvalidateOnAnimation()
            }
        }
        if (shouldRecoverNow) {
            restoreOrReloadAfterProcessLoss()
        } else {
            scheduleBlankRecoveryWatchdogIfNeeded()
        }
    }

    override fun saveSessionState(outState: Bundle): Boolean {
        val state = latestSessionState ?: return false
        GeckoSessionRuntimeSupport.writeSessionSnapshot(
            outState = outState,
            sessionState = state,
            lastUrl = _currentUrl,
            lastTitle = _currentTitle,
            lastDispatchedUrl = _lastDispatchedUrl,
            canGoBack = _canGoBack,
            canGoForward = _canGoForward
        )
        return true
    }

    override fun restoreSessionState(inState: Bundle): Boolean {
        val snapshot = GeckoSessionRuntimeSupport.readSessionSnapshot(inState) ?: return false
        cancelBlankWatchdog()
        ensureOpen(markRecoveryIfReopened = false)
        hasCompositedSinceOpen = false
        hasCompositedSinceAttach = false
        blankRecoveryAttemptedForOpen = false
        val restored = runCatching { geckoSession.restoreState(snapshot.sessionState) }.isSuccess
        if (!restored) return false
        latestSessionState = snapshot.sessionState
        _currentUrl = snapshot.lastUrl ?: _currentUrl
        _currentTitle = snapshot.lastTitle ?: _currentTitle
        _lastDispatchedUrl = snapshot.lastDispatchedUrl ?: _lastDispatchedUrl
        rememberFallbackUrl(_currentUrl ?: _lastDispatchedUrl)
        _canGoBack = snapshot.canGoBack
        _canGoForward = snapshot.canGoForward
        currentDocHost = UrlUtils.extractHost(_currentUrl).lowercase().takeIf { it.isNotBlank() }
        needsDisplayRebind = true
        scheduleBlankRecoveryWatchdogIfNeeded()
        return true
    }

    override fun captureVisualPreview(onResult: (Bitmap?) -> Unit) {
        val gv = attachedGeckoViewRef?.get()
        if (gv == null || isDestroyed || !gv.isAttachedToWindow || gv.width <= 0 || gv.height <= 0) {
            onResult(null)
            return
        }
        gv.capturePixels().accept({ bmp -> onResult(bmp) }, { _ -> onResult(null) })
    }

    override fun fillCredentials(
        expectedPageUrl: String,
        username: String,
        password: String,
        isIncognito: Boolean
    ) {
        val origin = DomainMatcher.parseOrigin(expectedPageUrl)?.originKey ?: return
        companionHost.send(
            OrbitCompanionBridge.encodeFillCredentials(origin, username, password, !isIncognito)
        )
    }

    override fun fillGeneratedPassword(expectedPageUrl: String, generatedPassword: String) {
        val origin = DomainMatcher.parseOrigin(expectedPageUrl)?.originKey ?: return
        companionHost.send(OrbitCompanionBridge.encodeFillGeneratedPassword(origin, generatedPassword))
    }

    override fun inspectSiteData(
        action: String,
        keyOrName: String?,
        unregisterServiceWorker: Boolean,
        onResult: (String?) -> Unit
    ) {
        if (isDestroyed) {
            onResult(null)
            return
        }
        companionHost.sendSiteDataRequest(action, keyOrName, unregisterServiceWorker, onResult)
    }

    override fun detectPageMedia(onResult: (String?) -> Unit): () -> Unit {
        if (isDestroyed) {
            onResult(null)
            return {}
        }
        return companionHost.sendMediaDetectRequest(onResult)
    }

    override fun saveAsPdf(outputFile: File, onResult: (Result<File>) -> Unit) {
        syncExternalOpenStateIfNeeded()
        if (isDestroyed || (!isOpen && !geckoSession.isOpen)) {
            onResult(Result.failure(IllegalStateException("Session closed")))
            return
        }
        geckoSession.saveAsPdf().accept(
            { stream ->
                if (stream == null) {
                    onResult(Result.failure(IllegalStateException("Empty PDF stream")))
                    return@accept
                }
                blobStaging.executeIo {
                    val res = runCatching {
                        stream.use { input -> FileOutputStream(outputFile).use { input.copyTo(it) } }
                        outputFile
                    }
                    mainHandler.post { onResult(res) }
                }
            },
            { err -> onResult(Result.failure(err ?: IllegalStateException("PDF export failed"))) }
        )
    }

    override fun destroySession() {
        if (isDestroyed) return
        isDestroyed = true
        cancelBlankWatchdog()
        companionHost.release()
        blobStaging.release()
        isSessionActive = false
        isEngineActive = false
        isEngineFocused = false
        val performTeardown = {
            val attachedView = attachedGeckoViewRef?.get()
            attachedGeckoViewRef?.clear()
            attachedGeckoViewRef = null
            GeckoRuntimeManager.getSessionExtensionHost()?.unregisterSession(tabId, geckoSession)
            if (attachedView != null) {
                runCatching {
                    if (attachedView.session === geckoSession) {
                        attachedView.releaseSession()
                    }
                }
            }
            runCatching {
                if (isOpen || geckoSession.isOpen) {
                    GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, false)
                    geckoSession.setFocused(false)
                    geckoSession.setActive(false)
                    geckoSession.close()
                    isOpen = false
                }
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            performTeardown()
        } else {
            mainHandler.post { performTeardown() }
        }
    }

    private fun ensureOpen(markRecoveryIfReopened: Boolean = true): Boolean {
        if (isDestroyed) return false
        val runtime: GeckoRuntime = GeckoRuntimeManager.getOrCreate(appContext, preferencesProvider())
        if (isOpen && geckoSession.isOpen) return false
        val wasPreviouslyOpened = hasEverOpened
        var didOpen = false
        if (!geckoSession.isOpen) {
            val opened = runCatching { geckoSession.open(runtime) }.isSuccess
            if (!opened) {
                isOpen = false
                return false
            }
            didOpen = true
        }
        isOpen = true
        hasEverOpened = true
        if (didOpen) {
            isEngineActive = true
            isEngineFocused = true
        }
        if (didOpen && wasPreviouslyOpened) {
            needsDisplayRebind = true
            hasCompositedSinceOpen = false
            hasCompositedSinceAttach = false
            blankRecoveryAttemptedForOpen = false
            if (markRecoveryIfReopened && hasRecoverableTarget()) {
                needsRecoveryOnResume = true
            }
        }
        companionHost.installOn(runtime, geckoSession)
        GeckoRuntimeManager.getSessionExtensionHost()?.registerSession(tabId, geckoSession, isSessionActive)
        return didOpen && wasPreviouslyOpened
    }

    internal fun keepAliveWithoutFocus() {
        if (isDestroyed) return
        syncExternalOpenStateIfNeeded()
        if (isOpen || geckoSession.isOpen) {
            val needsActive = !isEngineActive
            val needsUnfocus = isSessionActive || isEngineFocused
            isSessionActive = false
            if (needsActive) {
                isEngineActive = true
                runCatching { geckoSession.setActive(true) }
            }
            if (needsUnfocus) {
                isEngineFocused = false
                runCatching { geckoSession.setFocused(false) }
            }
        }
    }

    internal fun syncExternalOpenStateIfNeeded() {
        if (isDestroyed || isOpen || !geckoSession.isOpen) return
        deferredExternalOpenPending = false
        isOpen = true
        GeckoRuntimeManager.getOrNull()?.let { runtime ->
            companionHost.installOn(runtime, geckoSession)
        }
        GeckoRuntimeManager.getSessionExtensionHost()?.registerSession(tabId, geckoSession, isSessionActive)
        if (isSessionActive) {
            isEngineActive = true
            isEngineFocused = true
            geckoSession.setActive(true)
            runCatching {
                geckoSession.setFocused(true)
                GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, true)
            }
        }
    }

    private fun handleContentProcessLost() {
        if (isDestroyed) return
        cancelBlankWatchdog()
        isOpen = false
        isSessionActive = false
        isEngineActive = false
        isEngineFocused = false
        isCurrentlyLoading = false
        hasCompositedSinceOpen = false
        hasCompositedSinceAttach = false
        blankRecoveryAttemptedForOpen = false
        needsDisplayRebind = true
        mainHandler.post { callbacks.onDownloadStartedClearLoading(tabId) }
        val recoveryUrl = pickEffectiveRecoveryUrl()
        val hasRecoverable = hasRecoverableTarget()
        val canRecoverNow = GeckoSessionRuntimeSupport.shouldRecoverProcessLossImmediately(
            isAppForeground = isAppInForeground,
            isViewAttached = attachedGeckoViewRef?.get() != null
        )
        if (canRecoverNow) {
            val nowMs = System.currentTimeMillis()
            if (GeckoSessionRuntimeSupport.shouldAttemptCrashRecovery(hasRecoverable, lastCrashRecoveryAtMs, nowMs)) {
                lastCrashRecoveryAtMs = nowMs
                needsRecoveryOnResume = false
                mainHandler.post {
                    if (isDestroyed || !isAppInForeground) {
                        if (hasRecoverable) needsRecoveryOnResume = true
                        return@post
                    }
                    ensureOpen(markRecoveryIfReopened = false)
                    rebindDisplayIfNeeded(force = true)
                    if (attachedGeckoViewRef?.get() != null) {
                        isSessionActive = true
                        isEngineActive = true
                        isEngineFocused = true
                        runCatching {
                            geckoSession.setActive(true)
                            geckoSession.setFocused(true)
                            GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, true)
                        }
                        GeckoRuntimeManager.getSessionExtensionHost()?.onSessionActiveChanged(tabId, geckoSession, true)
                    }
                    restoreOrReloadAfterProcessLoss()
                }
            } else if (hasRecoverable) {
                needsRecoveryOnResume = true
                lastLoadFailed = true
                if (!recoveryUrl.isNullOrBlank()) {
                    mainHandler.post {
                        callbacks.onMainFrameNetworkError(tabId, recoveryUrl, -1, "Page process crashed")
                    }
                }
            }
        } else if (hasRecoverable) {
            needsRecoveryOnResume = true
        }
    }

    private fun restoreOrReloadAfterProcessLoss() {
        if (isDestroyed) return
        cancelBlankWatchdog()
        val recoveryUrl = pickEffectiveRecoveryUrl()
        val savedState = latestSessionState
        if (savedState != null) {
            val restored = runCatching { geckoSession.restoreState(savedState) }.isSuccess
            if (restored) {
                scheduleBlankRecoveryWatchdogIfNeeded()
                return
            }
        }
        if (!recoveryUrl.isNullOrBlank()) {
            blankRecoveryAttemptedForOpen = true
            isCurrentlyLoading = true
            _pendingTargetUrl = recoveryUrl
            geckoSession.loadUri(recoveryUrl)
        }
    }

    private fun pickEffectiveRecoveryUrl(): String? =
        GeckoSessionRuntimeSupport.pickRecoverableUrl(
            currentUrl = _currentUrl,
            pendingTargetUrl = _pendingTargetUrl,
            lastDispatchedUrl = _lastDispatchedUrl ?: fallbackTabUrl
        ) ?: fallbackTabUrl?.takeIf { !UrlUtils.isStartPage(it) && it != UrlUtils.POPUP_BLANK_URL }

    private fun hasRecoverableTarget(): Boolean =
        latestSessionState != null || !pickEffectiveRecoveryUrl().isNullOrBlank()

    private fun cancelBlankWatchdog() {
        pendingBlankWatchdog?.let { mainHandler.removeCallbacks(it) }
        pendingBlankWatchdog = null
    }

    private fun scheduleBlankRecoveryWatchdogIfNeeded() {
        if (!GeckoSessionRuntimeSupport.shouldTriggerBlankSessionRecovery(
                isAppForeground = isAppInForeground,
                isViewAttached = attachedGeckoViewRef?.get() != null,
                isSessionActive = isSessionActive,
                hasCompositedSinceOpen = hasCompositedSinceOpen,
                isCurrentlyLoading = isCurrentlyLoading,
                hasRecoverableTarget = hasRecoverableTarget(),
                recoveryAttemptedForOpen = blankRecoveryAttemptedForOpen
            )
        ) {
            return
        }
        cancelBlankWatchdog()
        val task = Runnable {
            pendingBlankWatchdog = null
            if (isDestroyed) return@Runnable
            if (GeckoSessionRuntimeSupport.shouldTriggerBlankSessionRecovery(
                    isAppForeground = isAppInForeground,
                    isViewAttached = attachedGeckoViewRef?.get() != null,
                    isSessionActive = isSessionActive,
                    hasCompositedSinceOpen = hasCompositedSinceOpen,
                    isCurrentlyLoading = isCurrentlyLoading,
                    hasRecoverableTarget = hasRecoverableTarget(),
                    recoveryAttemptedForOpen = blankRecoveryAttemptedForOpen
                )
            ) {
                val recoveryUrl = pickEffectiveRecoveryUrl() ?: return@Runnable
                blankRecoveryAttemptedForOpen = true
                rebindDisplayIfNeeded(force = true)
                isCurrentlyLoading = true
                _pendingTargetUrl = recoveryUrl
                runCatching { geckoSession.loadUri(recoveryUrl) }
            }
        }
        pendingBlankWatchdog = task
        mainHandler.postDelayed(task, GeckoSessionRuntimeSupport.BLANK_RECOVERY_WATCHDOG_MS)
    }

    private fun dispatchDownloadRequest(req: EngineDownloadRequest) {
        mainHandler.post {
            callbacks.onDownloadStartedClearLoading(tabId)
            val intercept = downloadInterceptProvider()
            if (intercept != null) intercept(req) else callbacks.onDownloadRequested(req)
        }
    }

    private fun resolveErrorMaskUrl(rawUrl: String): String {
        val masked = _errorTargetUrl
        if (!masked.isNullOrBlank() &&
            (rawUrl == _errorDataUri || rawUrl.contains(GeckoSessionDelegates.ERROR_PAGE_MARKER))
        ) {
            return masked
        }
        return rawUrl
    }

    private fun attachDelegates() {
        val self = this
        GeckoWebSessionDelegateBinder.bind(
            geckoSession = geckoSession,
            host = object : GeckoWebSessionDelegateBinder.Host {
                override val tabId: String get() = self.tabId
                override val isIncognito: Boolean get() = self.isIncognito
                override val appContext: Context get() = self.appContext
                override val mainHandler: Handler get() = self.mainHandler
                override val preferencesProvider get() = self.preferencesProvider
                override val callbacks get() = self.callbacks
                override val passwordCoordinator get() = self.passwordCoordinator
                override val companionHost get() = self.companionHost
                override val contextMenuProvider get() = self.contextMenuProvider
                override val chromeHandlersProvider get() = self.chromeHandlersProvider
                override var currentUrl: String?
                    get() = _currentUrl
                    set(value) { _currentUrl = value }
                override var currentTitle: String?
                    get() = _currentTitle
                    set(value) { _currentTitle = value }
                override var lastDispatchedUrl: String?
                    get() = _lastDispatchedUrl
                    set(value) { _lastDispatchedUrl = value }
                override var pendingTargetUrl: String?
                    get() = _pendingTargetUrl
                    set(value) { _pendingTargetUrl = value }
                override var errorTargetUrl: String?
                    get() = _errorTargetUrl
                    set(value) { _errorTargetUrl = value }
                override var errorDataUri: String?
                    get() = _errorDataUri
                    set(value) { _errorDataUri = value }
                override var currentDocHost: String?
                    get() = self.currentDocHost
                    set(value) { self.currentDocHost = value }
                override var canGoBack: Boolean
                    get() = _canGoBack
                    set(value) { _canGoBack = value }
                override var canGoForward: Boolean
                    get() = _canGoForward
                    set(value) { _canGoForward = value }
                override var latestSessionState: GeckoSession.SessionState?
                    get() = self.latestSessionState
                    set(value) { self.latestSessionState = value }
                override var lastLoadFailed: Boolean
                    get() = self.lastLoadFailed
                    set(value) { self.lastLoadFailed = value }
                override var isCurrentlyLoading: Boolean
                    get() = self.isCurrentlyLoading
                    set(value) {
                        self.isCurrentlyLoading = value
                        if (value) self.cancelBlankWatchdog()
                    }
                override var hasCompositedSinceOpen: Boolean
                    get() = self.hasCompositedSinceOpen
                    set(value) {
                        self.hasCompositedSinceOpen = value
                        if (value) self.cancelBlankWatchdog()
                    }
                override var hasCompositedSinceAttach: Boolean
                    get() = self.hasCompositedSinceAttach
                    set(value) {
                        self.hasCompositedSinceAttach = value
                    }

                override fun syncExternalOpenStateIfNeeded() = self.syncExternalOpenStateIfNeeded()
                override fun resolveErrorMaskUrl(rawUrl: String): String = self.resolveErrorMaskUrl(rawUrl)
                override fun loadUrl(url: String) = self.loadUrl(url)
                override fun executeIo(task: () -> Unit) = self.blobStaging.executeIo(task)
                override fun dispatchDownloadRequest(req: EngineDownloadRequest) = self.dispatchDownloadRequest(req)
                override fun onContentProcessLost() = self.handleContentProcessLost()
                override fun onScrollUpdated(scrollY: Int) {
                    lastKnownScrollY = scrollY
                    onScrollPositionChanged(scrollY)
                }
                override fun printContext(): Context? = self.attachedGeckoViewRef?.get()?.context ?: self.appContext
            }
        )
    }
}
