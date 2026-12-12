package com.example.core.webengine

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.os.BundleCompat
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.domain.DomainMatcher
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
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
    private val onScrollPositionChanged: (scrollY: Int) -> Unit = {}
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

    @Volatile private var _lastDispatchedUrl: String? = null
    override val lastDispatchedUrl: String? get() = _lastDispatchedUrl

    @Volatile private var _pendingTargetUrl: String? = null
    @Volatile private var _errorTargetUrl: String? = null
    @Volatile private var _errorDataUri: String? = null

    @Volatile private var currentDocHost: String? = null
    @Volatile private var desktopMode: Boolean = initialDesktopMode
    @Volatile private var latestSessionState: GeckoSession.SessionState? = null
    @Volatile private var attachedGeckoViewRef: WeakReference<GeckoView>? = null
    @Volatile private var isOpen = false
    @Volatile private var isSessionActive = false
    @Volatile private var isDestroyed = false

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
        ensureOpen()
        val runtime = GeckoRuntimeManager.getOrCreate(appContext, prefs)
        companionHost.installOn(runtime, geckoSession)
        GeckoRuntimeManager.getSessionExtensionHost()?.registerSession(tabId, geckoSession, isSessionActive)
    }

    fun attachGeckoView(view: GeckoView?) {
        attachedGeckoViewRef = view?.let { WeakReference(it) }
    }

    fun detachGeckoView(view: GeckoView) {
        if (attachedGeckoViewRef?.get() === view) {
            attachedGeckoViewRef = null
        }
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
            geckoSession.reload()
        }
    }

    override fun loadUrl(url: String) {
        if (isDestroyed || url.isBlank()) return
        _lastDispatchedUrl = url
        _pendingTargetUrl = url
        _errorTargetUrl = null
        _errorDataUri = null
        ensureOpen()
        geckoSession.loadUri(url)
    }

    override fun reload() {
        if (isDestroyed) return
        ensureOpen()
        geckoSession.reload()
    }

    override fun stopLoading() {
        if (!isDestroyed) geckoSession.stop()
    }

    override fun goBack() {
        if (!isDestroyed) geckoSession.goBack()
    }

    override fun goForward() {
        if (!isDestroyed) geckoSession.goForward()
    }

    override fun findAllAsync(query: String) {
        if (isDestroyed) return
        if (query.isBlank()) {
            clearMatches()
            return
        }
        geckoSession.finder.find(query, 0).accept(
            { res -> if (res != null) callbacks.onFindMatchesUpdated(tabId, res.current, res.total) },
            { _ -> callbacks.onFindMatchesUpdated(tabId, 0, 0) }
        )
    }

    override fun findNext(forward: Boolean) {
        if (isDestroyed) return
        val flags = if (forward) 0 else GeckoSession.FINDER_FIND_BACKWARDS
        geckoSession.finder.find(null, flags).accept(
            { res -> if (res != null) callbacks.onFindMatchesUpdated(tabId, res.current, res.total) },
            { _ -> }
        )
    }

    override fun clearMatches() {
        if (!isDestroyed) geckoSession.finder.clear()
    }

    override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) {
        onResult?.invoke(null)
    }

    override fun clearHttpCache() {
        GeckoRuntimeManager.storageControllerOrNull()?.clearData(StorageController.ClearFlags.ALL_CACHES)
    }

    override fun pauseSession() {
        if (!isDestroyed && isOpen) {
            isSessionActive = false
            runCatching {
                GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, false)
                geckoSession.setFocused(false)
            }
            geckoSession.setActive(false)
            GeckoRuntimeManager.getSessionExtensionHost()?.onSessionActiveChanged(tabId, geckoSession, false)
        }
    }

    override fun resumeSession() {
        if (!isDestroyed) {
            ensureOpen()
            if (isSessionActive) return
            isSessionActive = true
            geckoSession.setActive(true)
            runCatching {
                geckoSession.setFocused(true)
                GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, true)
            }
            GeckoRuntimeManager.getSessionExtensionHost()?.onSessionActiveChanged(tabId, geckoSession, true)
        }
    }

    override fun saveSessionState(outState: Bundle): Boolean {
        val state = latestSessionState ?: return false
        outState.putParcelable(KEY_GECKO_STATE, state)
        _currentUrl?.let { outState.putString(KEY_LAST_URL, it) }
        _currentTitle?.let { outState.putString(KEY_LAST_TITLE, it) }
        return true
    }

    override fun restoreSessionState(inState: Bundle): Boolean {
        val state = BundleCompat.getParcelable(inState, KEY_GECKO_STATE, GeckoSession.SessionState::class.java)
            ?: return false
        ensureOpen()
        geckoSession.restoreState(state)
        latestSessionState = state
        _currentUrl = inState.getString(KEY_LAST_URL) ?: _currentUrl
        _currentTitle = inState.getString(KEY_LAST_TITLE) ?: _currentTitle
        return true
    }

    override fun captureVisualPreview(onResult: (Bitmap?) -> Unit) {
        val gv = attachedGeckoViewRef?.get()
        if (gv == null || isDestroyed) {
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
        val reqId = OrbitCompanionBridge.registerSiteDataCallback(onResult)
        val msg = if (action == "INSPECT") {
            OrbitCompanionBridge.encodeSiteDataInspect(reqId)
        } else {
            OrbitCompanionBridge.encodeSiteDataClear(reqId, action, keyOrName, unregisterServiceWorker)
        }
        companionHost.send(msg)
    }

    override fun saveAsPdf(outputFile: File, onResult: (Result<File>) -> Unit) {
        if (isDestroyed) {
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
        companionHost.release()
        attachedGeckoViewRef?.clear()
        attachedGeckoViewRef = null
        blobStaging.release()
        isSessionActive = false
        GeckoRuntimeManager.getSessionExtensionHost()?.unregisterSession(tabId, geckoSession)
        runCatching {
            if (isOpen) {
                GeckoRuntimeManager.webExtensionControllerOrNull()?.setTabActive(geckoSession, false)
                geckoSession.setFocused(false)
                geckoSession.setActive(false)
                geckoSession.close()
                isOpen = false
            }
        }
    }

    private fun ensureOpen() {
        if (isOpen || isDestroyed) return
        val runtime: GeckoRuntime = GeckoRuntimeManager.getOrCreate(appContext, preferencesProvider())
        geckoSession.open(runtime)
        isOpen = true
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
        geckoSession.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                if (url.isNullOrBlank()) return
                val resolvedUrl = resolveErrorMaskUrl(url)
                if (GeckoSessionDelegates.shouldIgnoreSpuriousBlankNavigation(resolvedUrl, _pendingTargetUrl ?: _currentUrl)) {
                    return
                }
                _currentUrl = resolvedUrl
                _lastDispatchedUrl = resolvedUrl
                if (!UrlUtils.isStartPage(resolvedUrl) && resolvedUrl != _pendingTargetUrl) {
                    _pendingTargetUrl = null
                }
                currentDocHost = UrlUtils.extractHost(resolvedUrl).lowercase().takeIf { it.isNotBlank() }
                passwordCoordinator?.onPageNavigated(tabId, resolvedUrl)
                companionHost.pushSessionConfig(resolvedUrl)
                callbacks.onUrlHistoryUpdated(tabId, resolvedUrl, _canGoBack, _canGoForward, pageTitle = _currentTitle)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                _canGoBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                _canGoForward = canGoForward
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                val decision = GeckoSessionDelegates.handleNavigationRequest(
                    context = appContext,
                    rawUrl = request.uri,
                    currentDocHost = currentDocHost,
                    isRedirect = request.isRedirect,
                    keepInBrowser = preferencesProvider().keepMobileSitesInBrowser,
                    onLoadFallback = { fallbackUrl -> loadUrl(fallbackUrl) }
                )
                return GeckoResult.fromValue(decision)
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (uri.isNotBlank()) {
                    mainHandler.post { chromeHandlersProvider()?.onOpenPopupUrl?.invoke(uri) }
                }
                return GeckoResult.fromValue(null)
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                val failedUri = uri?.takeIf { it.isNotBlank() } ?: _pendingTargetUrl ?: _currentUrl
                if (!failedUri.isNullOrBlank() && GeckoSessionDelegates.isLikelyBlockedNetworkError(error)) {
                    callbacks.onMainFrameNetworkError(tabId, failedUri, error.code, "Network error (${error.code})")
                }
                val dataUri = GeckoSessionDelegates.buildLoadErrorHtmlDataUri(failedUri, error)
                _errorTargetUrl = failedUri
                _errorDataUri = dataUri
                return GeckoResult.fromValue(dataUri)
            }
        }

        geckoSession.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                val resolvedUrl = resolveErrorMaskUrl(url)
                if (GeckoSessionDelegates.shouldIgnoreSpuriousBlankNavigation(resolvedUrl, _pendingTargetUrl ?: _currentUrl)) {
                    return
                }
                _currentUrl = resolvedUrl
                if (!UrlUtils.isStartPage(resolvedUrl)) {
                    _pendingTargetUrl = null
                }
                currentDocHost = UrlUtils.extractHost(resolvedUrl).lowercase().takeIf { it.isNotBlank() }
                passwordCoordinator?.onPageNavigated(tabId, resolvedUrl)
                callbacks.onPageStarted(tabId, resolvedUrl)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                callbacks.onProgressChanged(tabId, progress)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                val url = (_currentUrl?.takeIf { !UrlUtils.isStartPage(it) }
                    ?: _pendingTargetUrl?.takeIf { !UrlUtils.isStartPage(it) }
                    ?: _lastDispatchedUrl?.takeIf { !UrlUtils.isStartPage(it) })
                    .orEmpty()
                if (url.isBlank()) return
                val title = _currentTitle?.takeIf { it.isNotBlank() } ?: url
                companionHost.pushSessionConfig(url)
                if (!UrlUtils.isStartPage(url)) {
                    companionHost.send(JSONObject().put("type", "inspect_media"))
                } else {
                    callbacks.onDirectImageDetected(tabId, null)
                }
                callbacks.onPageFinished(tabId, url, title, _canGoBack, _canGoForward)
                callbacks.onVisualStateReady(tabId, url)
            }

            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                latestSessionState = sessionState
            }
        }

        geckoSession.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank()) {
                    _currentTitle = title
                    callbacks.onTitleReceived(tabId, title)
                }
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                chromeHandlersProvider()?.onFullscreenChanged?.invoke(fullScreen)
            }

            override fun onContextMenu(
                session: GeckoSession,
                screenX: Int,
                screenY: Int,
                element: GeckoSession.ContentDelegate.ContextElement
            ) {
                val target = GeckoSessionDelegates.mapContextElementToTarget(tabId, screenX, screenY, element) ?: return
                contextMenuProvider()?.invoke(target)
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                GeckoSessionDelegates.handleExternalResponse(
                    appContext = appContext,
                    response = response,
                    refererUrl = _currentUrl,
                    executeIo = { task -> blobStaging.executeIo(task) },
                    onInstallExtension = { uri ->
                        mainHandler.post { chromeHandlersProvider()?.onInstallExtensionFromUrl?.invoke(uri) }
                    },
                    onDownloadRequest = ::dispatchDownloadRequest
                )
            }
        }

        geckoSession.contentBlockingDelegate = object : ContentBlocking.Delegate {
            override fun onContentBlocked(session: GeckoSession, event: ContentBlocking.BlockEvent) {
                callbacks.onTrackerBlocked(tabId)
            }
        }

        geckoSession.promptDelegate = GeckoSessionDelegates.buildPromptDelegate(
            tabId = tabId,
            urlProvider = { _currentUrl.orEmpty() },
            chromeHandlersProvider = chromeHandlersProvider
        )

        GeckoSessionDelegates.attachScrollTracking(geckoSession, mainHandler) { scrollY ->
            lastKnownScrollY = scrollY
            onScrollPositionChanged(scrollY)
        }
    }

    companion object {
        private const val KEY_GECKO_STATE = "orbit_gecko_session_state"
        private const val KEY_LAST_URL = "orbit_gecko_last_url"
        private const val KEY_LAST_TITLE = "orbit_gecko_last_title"
    }
}
