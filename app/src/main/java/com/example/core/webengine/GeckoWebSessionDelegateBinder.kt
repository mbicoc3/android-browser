package com.example.core.webengine

import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.SlowScriptResponse
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * Attaches GeckoView navigation, progress, content, blocking, permission, prompt, and scroll
 * delegates onto a tab's [GeckoSession], keeping [GeckoWebEngineSession] under the 550-line cap.
 */
internal object GeckoWebSessionDelegateBinder {

    internal interface Host {
        val tabId: String
        val isIncognito: Boolean
        val appContext: Context
        val mainHandler: Handler
        val preferencesProvider: () -> BrowserPreferences
        val callbacks: EngineSessionCallbacks
        val passwordCoordinator: BrowserPasswordCoordinator?
        val companionHost: GeckoCompanionSessionHost
        val contextMenuProvider: () -> ((WebContextMenuTarget) -> Unit)?
        val chromeHandlersProvider: () -> EngineChromeUiHandlers?

        var currentUrl: String?
        var currentTitle: String?
        var lastDispatchedUrl: String?
        var pendingTargetUrl: String?
        var errorTargetUrl: String?
        var errorDataUri: String?
        var currentDocHost: String?
        var canGoBack: Boolean
        var canGoForward: Boolean
        var latestSessionState: GeckoSession.SessionState?
        var lastLoadFailed: Boolean
        var isCurrentlyLoading: Boolean
        var hasCompositedSinceOpen: Boolean
        var hasCompositedSinceAttach: Boolean

        fun syncExternalOpenStateIfNeeded()
        fun resolveErrorMaskUrl(rawUrl: String): String
        fun loadUrl(url: String)
        fun executeIo(task: () -> Unit)
        fun dispatchDownloadRequest(req: EngineDownloadRequest)
        fun onContentProcessLost()
        fun onScrollUpdated(scrollY: Int)
        fun printContext(): Context? = appContext
    }

    fun bind(geckoSession: GeckoSession, host: Host) {
        geckoSession.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                if (url.isNullOrBlank()) return
                host.syncExternalOpenStateIfNeeded()
                val isErrorPage = url == host.errorDataUri || url.contains(GeckoSessionDelegates.ERROR_PAGE_MARKER)
                val resolvedUrl = host.resolveErrorMaskUrl(url)
                if (GeckoSessionDelegates.shouldIgnoreSpuriousBlankNavigation(
                        resolvedUrl,
                        host.pendingTargetUrl ?: host.currentUrl
                    )
                ) {
                    return
                }
                if (!isErrorPage) {
                    host.errorTargetUrl = null
                    host.errorDataUri = null
                    if (UrlUtils.isStartPage(resolvedUrl)) {
                        OrbitMediaPipController.clearTab(host.tabId)
                    }
                    if (HttpsFirstPolicy.isInsecureHttpPage(resolvedUrl) || UrlUtils.isStartPage(resolvedUrl)) {
                        HttpsFirstPolicy.defaultTracker.clearFailedUpgradeOffer(host.tabId)
                    } else if (UrlUtils.isSecureHttps(resolvedUrl)) {
                        HttpsFirstPolicy.defaultTracker.clearUpgradeStateForTab(host.tabId)
                    }
                }
                host.currentUrl = resolvedUrl
                host.lastDispatchedUrl = resolvedUrl
                if (!UrlUtils.isStartPage(resolvedUrl) && resolvedUrl != host.pendingTargetUrl) {
                    host.pendingTargetUrl = null
                }
                host.currentDocHost = UrlUtils.extractHost(resolvedUrl).lowercase().takeIf { it.isNotBlank() }
                host.passwordCoordinator?.onPageNavigated(host.tabId, resolvedUrl)
                host.companionHost.pushSessionConfig(resolvedUrl)
                host.callbacks.onUrlHistoryUpdated(
                    host.tabId,
                    resolvedUrl,
                    host.canGoBack,
                    host.canGoForward,
                    pageTitle = host.currentTitle
                )
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                host.canGoBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                host.canGoForward = canGoForward
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                host.syncExternalOpenStateIfNeeded()
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT &&
                    host.preferencesProvider().httpsFirstMode
                ) {
                    val upgraded = HttpsFirstPolicy.resolveNavigationUpgrade(
                        tabId = host.tabId,
                        rawUrl = request.uri,
                        httpsFirstEnabled = true,
                        isRedirect = request.isRedirect
                    )
                    if (upgraded != null) {
                        host.loadUrl(upgraded)
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    val offer = HttpsFirstPolicy.defaultTracker.failedUpgradeOffers.value[host.tabId]
                    if (request.isRedirect &&
                        offer != null &&
                        offer.httpFallbackUrl.equals(request.uri.trim(), ignoreCase = true)
                    ) {
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                }
                val decision = GeckoSessionDelegates.handleNavigationRequest(
                    context = host.appContext,
                    rawUrl = request.uri,
                    currentDocHost = host.currentDocHost,
                    isRedirect = request.isRedirect,
                    keepInBrowser = host.preferencesProvider().keepMobileSitesInBrowser,
                    onLoadFallback = { fallbackUrl -> host.loadUrl(fallbackUrl) }
                )
                return GeckoResult.fromValue(decision)
            }

            override fun onSubframeLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                host.syncExternalOpenStateIfNeeded()
                return null
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                val trimmed = uri.trim()
                if (trimmed.isNotBlank() && isExternalPopupScheme(trimmed)) {
                    GeckoSessionDelegates.handleNavigationRequest(
                        context = host.appContext,
                        rawUrl = trimmed,
                        currentDocHost = host.currentDocHost,
                        isRedirect = false,
                        keepInBrowser = host.preferencesProvider().keepMobileSitesInBrowser,
                        onLoadFallback = { fallbackUrl -> host.loadUrl(fallbackUrl) }
                    )
                    return GeckoResult.fromValue(null)
                }
                val handlers = host.chromeHandlersProvider() ?: return GeckoResult.fromValue(null)
                val popupSession = handlers.onOpenPopupSession?.invoke(uri)
                if (popupSession != null) {
                    return GeckoResult.fromValue(popupSession)
                }
                if (trimmed.isNotBlank()) {
                    host.mainHandler.post { handlers.onOpenPopupUrl?.invoke(trimmed) }
                }
                return GeckoResult.fromValue(null)
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                host.lastLoadFailed = true
                val failedUri = uri?.takeIf { it.isNotBlank() } ?: host.pendingTargetUrl ?: host.currentUrl
                val httpFallbackUrl = HttpsFirstPolicy.defaultTracker.consumeUpgradeFallback(host.tabId, failedUri)
                if (!httpFallbackUrl.isNullOrBlank() && !failedUri.isNullOrBlank()) {
                    HttpsFirstPolicy.defaultTracker.recordFailedUpgradeOffer(host.tabId, failedUri, httpFallbackUrl)
                }
                if (!failedUri.isNullOrBlank() && GeckoSessionDelegates.isLikelyBlockedNetworkError(error)) {
                    host.callbacks.onMainFrameNetworkError(
                        host.tabId,
                        failedUri,
                        error.code,
                        "Network error (${error.code})"
                    )
                }
                val prefs = host.preferencesProvider()
                val isSystemDark = (host.appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
                val isDarkTheme = when {
                    prefs.forceDarkWeb -> true
                    prefs.themeMode == AppThemeMode.DARK -> true
                    prefs.themeMode == AppThemeMode.LIGHT -> false
                    else -> isSystemDark
                }
                val dataUri = GeckoSessionDelegates.buildLoadErrorHtmlDataUri(
                    uri = failedUri,
                    error = error,
                    isDarkTheme = isDarkTheme,
                    isIncognito = host.isIncognito
                )
                host.errorTargetUrl = failedUri
                host.errorDataUri = dataUri
                return GeckoResult.fromValue(dataUri)
            }
        }

        geckoSession.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                host.syncExternalOpenStateIfNeeded()
                val isErrorPage = url == host.errorDataUri || url.contains(GeckoSessionDelegates.ERROR_PAGE_MARKER)
                val resolvedUrl = host.resolveErrorMaskUrl(url)
                if (GeckoSessionDelegates.shouldIgnoreSpuriousBlankNavigation(
                        resolvedUrl,
                        host.pendingTargetUrl ?: host.currentUrl
                    )
                ) {
                    return
                }
                if (GeckoSessionRuntimeSupport.shouldIgnoreFragmentOnlyPageStart(
                        previousUrl = host.currentUrl,
                        nextUrl = resolvedUrl,
                        isErrorPage = isErrorPage,
                        lastLoadFailed = host.lastLoadFailed,
                        isCurrentlyLoading = host.isCurrentlyLoading
                    )
                ) {
                    host.currentUrl = resolvedUrl
                    host.lastDispatchedUrl = resolvedUrl
                    host.passwordCoordinator?.onPageNavigated(host.tabId, resolvedUrl)
                    host.callbacks.onUrlHistoryUpdated(
                        host.tabId,
                        resolvedUrl,
                        host.canGoBack,
                        host.canGoForward,
                        pageTitle = host.currentTitle
                    )
                    return
                }
                if (!isErrorPage) {
                    host.lastLoadFailed = false
                    host.errorTargetUrl = null
                    host.errorDataUri = null
                    val prevBase = host.currentUrl?.substringBefore('#')
                    val nextBase = resolvedUrl.substringBefore('#')
                    if (!prevBase.equals(nextBase, ignoreCase = false)) {
                        host.currentTitle = null
                    }
                }
                host.isCurrentlyLoading = true
                host.currentUrl = resolvedUrl
                if (!UrlUtils.isStartPage(resolvedUrl)) {
                    host.pendingTargetUrl = null
                }
                host.currentDocHost = UrlUtils.extractHost(resolvedUrl).lowercase().takeIf { it.isNotBlank() }
                host.passwordCoordinator?.onPageNavigated(host.tabId, resolvedUrl)
                host.callbacks.onPageStarted(host.tabId, resolvedUrl)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                host.syncExternalOpenStateIfNeeded()
                host.callbacks.onProgressChanged(host.tabId, progress)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                host.isCurrentlyLoading = false
                val isErrorPage = host.errorDataUri != null && host.errorTargetUrl != null
                if (!success || isErrorPage) {
                    host.lastLoadFailed = true
                    host.callbacks.onDownloadStartedClearLoading(host.tabId)
                    return
                }
                host.lastLoadFailed = false
                val url = GeckoSessionRuntimeSupport.pickRecoverableUrl(
                    currentUrl = host.currentUrl,
                    pendingTargetUrl = host.pendingTargetUrl,
                    lastDispatchedUrl = host.lastDispatchedUrl
                ).orEmpty()
                if (url.isBlank()) {
                    host.callbacks.onDownloadStartedClearLoading(host.tabId)
                    return
                }
                val title = host.currentTitle?.takeIf { it.isNotBlank() } ?: url
                host.companionHost.pushSessionConfig(url)
                if (!UrlUtils.isStartPage(url)) {
                    host.companionHost.send(JSONObject().put("type", "inspect_media"))
                } else {
                    host.callbacks.onDirectImageDetected(host.tabId, null)
                }
                host.callbacks.onPageFinished(host.tabId, url, title, host.canGoBack, host.canGoForward)
                host.callbacks.onVisualStateReady(host.tabId, url)
            }

            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                host.latestSessionState = sessionState
            }
        }

        geckoSession.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                host.syncExternalOpenStateIfNeeded()
                if (!title.isNullOrBlank()) {
                    host.currentTitle = title
                    host.callbacks.onTitleReceived(host.tabId, title)
                }
            }

            override fun onFocusRequest(session: GeckoSession) {
                host.syncExternalOpenStateIfNeeded()
            }

            override fun onFirstComposite(session: GeckoSession) {
                host.syncExternalOpenStateIfNeeded()
                host.hasCompositedSinceOpen = true
                host.hasCompositedSinceAttach = true
            }

            override fun onFirstContentfulPaint(session: GeckoSession) {
                host.syncExternalOpenStateIfNeeded()
                host.hasCompositedSinceOpen = true
                host.hasCompositedSinceAttach = true
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                OrbitMediaPipController.setFullscreenFallback(host.tabId, fullScreen)
                host.chromeHandlersProvider()?.onFullscreenChanged?.invoke(fullScreen)
            }

            override fun onContextMenu(
                session: GeckoSession,
                screenX: Int,
                screenY: Int,
                element: GeckoSession.ContentDelegate.ContextElement
            ) {
                val target = GeckoSessionDelegates.mapContextElementToTarget(host.tabId, screenX, screenY, element) ?: return
                host.contextMenuProvider()?.invoke(target)
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                GeckoSessionDelegates.handleExternalResponse(
                    appContext = host.appContext,
                    response = response,
                    refererUrl = host.currentUrl,
                    executeIo = host::executeIo,
                    onInstallExtension = { uri ->
                        host.mainHandler.post { host.chromeHandlersProvider()?.onInstallExtensionFromUrl?.invoke(uri) }
                    },
                    onDownloadRequest = host::dispatchDownloadRequest
                )
            }

            override fun onCloseRequest(session: GeckoSession) {
                host.syncExternalOpenStateIfNeeded()
                host.mainHandler.post {
                    val handlers = host.chromeHandlersProvider() ?: return@post
                    handlers.onCloseSpecificTabRequested?.invoke(host.tabId)
                        ?: handlers.onCloseTabRequested?.invoke()
                }
            }

            override fun onCrash(session: GeckoSession) {
                OrbitMediaPipController.clearTab(host.tabId)
                host.onContentProcessLost()
            }

            override fun onKill(session: GeckoSession) {
                OrbitMediaPipController.clearTab(host.tabId)
                host.onContentProcessLost()
            }

            override fun onSlowScript(
                session: GeckoSession,
                scriptFileName: String
            ): GeckoResult<SlowScriptResponse>? {
                val handler = host.chromeHandlersProvider()?.onWebPrompt ?: return null
                val result = GeckoResult<SlowScriptResponse>()
                handler(
                    EngineWebPromptRequest.ConfirmAction(
                        tabId = host.tabId,
                        url = host.currentUrl.orEmpty(),
                        kind = EngineConfirmActionKind.SLOW_SCRIPT,
                        targetUrl = scriptFileName,
                        onConfirm = { result.complete(SlowScriptResponse.STOP) },
                        onCancel = { result.complete(SlowScriptResponse.CONTINUE) }
                    )
                )
                return result
            }
        }

        geckoSession.contentBlockingDelegate = object : ContentBlocking.Delegate {
            override fun onContentBlocked(session: GeckoSession, event: ContentBlocking.BlockEvent) {
                host.callbacks.onTrackerBlocked(host.tabId)
            }
        }

        geckoSession.permissionDelegate = GeckoSessionRuntimeSupport.buildPermissionDelegate(
            appContext = host.appContext,
            isIncognito = host.isIncognito,
            preferencesProvider = host.preferencesProvider,
            tabId = host.tabId,
            currentUrlProvider = { host.currentUrl.orEmpty() },
            chromeHandlersProvider = host.chromeHandlersProvider
        )

        geckoSession.promptDelegate = GeckoSessionDelegates.buildPromptDelegate(
            tabId = host.tabId,
            urlProvider = { host.currentUrl.orEmpty() },
            chromeHandlersProvider = host.chromeHandlersProvider
        )

        geckoSession.mediaSessionDelegate = OrbitMediaPipController.createMediaSessionDelegate(host.tabId)

        geckoSession.printDelegate = GeckoWebPrintHelper.buildPrintDelegate(
            contextProvider = host::printContext,
            titleProvider = { host.currentTitle ?: host.currentUrl }
        )

        geckoSession.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onVisited(
                session: GeckoSession,
                url: String,
                lastVisitedURL: String?,
                flags: Int
            ): GeckoResult<Boolean> {
                val isTopLevel = (flags and GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL) != 0
                val isError = (flags and GeckoSession.HistoryDelegate.VISIT_UNRECOVERABLE_ERROR) != 0
                if (isTopLevel && !isError) {
                    VisitedLinksStore.markVisited(url, isIncognito = host.isIncognito)
                    return GeckoResult.fromValue(true)
                }
                return GeckoResult.fromValue(false)
            }

            override fun getVisited(
                session: GeckoSession,
                urls: Array<out String>
            ): GeckoResult<BooleanArray> {
                return GeckoResult.fromValue(
                    VisitedLinksStore.getVisitedFlags(urls, isIncognito = host.isIncognito)
                )
            }
        }

        GeckoSessionRuntimeSupport.attachScrollTracking(geckoSession, host.mainHandler) { scrollY ->
            host.onScrollUpdated(scrollY)
        }
    }

    private val IN_BROWSER_POPUP_SCHEMES = setOf(
        "http", "https", "about", "data", "blob", "file", "moz-extension"
    )

    internal fun isExternalPopupScheme(uri: String): Boolean {
        val colon = uri.indexOf(':')
        if (colon <= 0) return false
        val scheme = uri.substring(0, colon).lowercase()
        return scheme.isNotBlank() && scheme !in IN_BROWSER_POPUP_SCHEMES
    }
}
