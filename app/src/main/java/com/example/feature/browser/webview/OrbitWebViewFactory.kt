package com.example.feature.browser.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.View
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewRenderProcess
import androidx.webkit.WebViewRenderProcessClient
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.webengine.ContentBlockerEngine
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.autofill.WebFormInspector
import com.example.feature.sandbox.engine.SandboxProfileEngine
import com.example.feature.sitedata.engine.OrbitSiteDataBridge
import java.util.Collections
import java.util.WeakHashMap

object OrbitWebViewFactory {

    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    @Volatile
    private var cachedCleanMobileUa: String? = null
    private val downloadBridges = Collections.synchronizedMap(WeakHashMap<WebView, WebDownloadBridge>())

    fun releaseDownloadBridge(webView: WebView?) {
        if (webView == null) return
        downloadBridges.remove(webView)?.release()
    }

    private fun resolveCleanMobileUserAgent(context: Context): String {
        cachedCleanMobileUa?.let { return it }
        val rawDefault = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()
        return MobileWebCompatHelper.buildMobileBrowserUserAgent(rawDefault).also {
            cachedCleanMobileUa = it
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun createWebView(
        context: Context,
        tabId: String,
        isIncognito: Boolean,
        isDesktopMode: Boolean,
        preferencesProvider: () -> BrowserPreferences,
        contentBlocker: ContentBlockerEngine,
        callbacks: WebViewCallbacks,
        downloadInterceptProvider: (() -> ((url: String, contentDisposition: String?, mimeType: String?) -> Unit)?)? = null,
        chromeHandlersProvider: (() -> WebChromeUiHandlers?)? = null,
        passwordCoordinator: BrowserPasswordCoordinator? = null,
        sandboxProfileName: String? = null,
        detailedDownloadInterceptProvider: (() -> ((WebDownloadRequest) -> Unit)?)? = null
    ): WebView {
        val initialPreferences = preferencesProvider()
        val mainHandler = Handler(Looper.getMainLooper())
        val dispatchDownloadRequest: (WebDownloadRequest) -> Unit = { req ->
            callbacks.onDownloadStartedClearLoading(tabId)
            val detailedInterceptor = detailedDownloadInterceptProvider?.invoke()
            val legacyInterceptor = downloadInterceptProvider?.invoke()
            when {
                detailedInterceptor != null -> detailedInterceptor(req)
                legacyInterceptor != null -> legacyInterceptor(req.url, req.contentDisposition, req.mimeType)
                else -> callbacks.onDownloadRequested(req)
            }
        }
        val downloadBridge = WebDownloadBridge(
            appContext = context.applicationContext,
            isIncognito = isIncognito,
            sandboxProfileName = sandboxProfileName,
            onDownloadRequest = dispatchDownloadRequest,
            onBlobCaptureFailed = { reason ->
                callbacks.onDownloadStartedClearLoading(tabId)
                callbacks.onDownloadStatusMessage(tabId, reason)
            }
        )
        return OrbitPullRefreshWebView(context).apply {
            if (!isIncognito && !sandboxProfileName.isNullOrBlank()) {
                SandboxProfileEngine.attachProfileToWebView(this, sandboxProfileName)
            }
            applySettings(
                webView = this,
                isIncognito = isIncognito,
                isDesktopMode = isDesktopMode,
                preferences = initialPreferences,
                sandboxProfileName = sandboxProfileName
            )

            downloadBridges[this] = downloadBridge
            addJavascriptInterface(downloadBridge, WebDownloadBridge.BRIDGE_NAME)
            addJavascriptInterface(
                OrbitSiteDataBridge.createJsInterface(),
                OrbitSiteDataBridge.BRIDGE_NAME
            )
            if (passwordCoordinator != null) {
                addJavascriptInterface(
                    WebFormInspector.JsBridge(
                        tabId = tabId,
                        onFieldFocused = { focusTabId, pageUrl, formType, hasUser, hasPass ->
                            passwordCoordinator.onLoginFieldFocused(
                                tabId = focusTabId,
                                pageUrl = pageUrl,
                                formType = formType,
                                hasUsernameField = hasUser,
                                hasPasswordField = hasPass,
                                isIncognito = isIncognito
                            )
                        },
                        onUsernameEntered = { subTabId, pageUrl, username ->
                            if (!isIncognito) {
                                passwordCoordinator.onUsernameEntered(
                                    tabId = subTabId,
                                    pageUrl = pageUrl,
                                    username = username
                                )
                            }
                        },
                        onFormSubmitted = { subTabId, pageUrl, formType, username, password ->
                            if (!isIncognito) {
                                passwordCoordinator.onCredentialFormSubmitted(
                                    tabId = subTabId,
                                    pageUrl = pageUrl,
                                    formType = formType,
                                    username = username,
                                    password = password
                                )
                            }
                        }
                    ),
                    WebFormInspector.BRIDGE_NAME
                )
            }

            setFindListener { activeOrdinal, count, isDoneCounting ->
                if (isDoneCounting) {
                    callbacks.onFindMatchesUpdated(tabId, activeOrdinal, count)
                }
            }

            setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                if (!url.isNullOrBlank()) {
                    callbacks.onDownloadStartedClearLoading(tabId)
                    if (!downloadBridge.markAndCheckDispatchAllowed(url)) return@setDownloadListener
                    if (DownloadUriHelper.isBlobUrl(url)) {
                        WebDownloadBridge.fetchBlobToBridge(
                            webView = this,
                            blobUrl = url,
                            suggestedName = DownloadUriHelper.extractFileNameFromContentDisposition(contentDisposition),
                            mimeType = mimeType
                        )
                    } else {
                        val pageUrl = this.url
                        val cookies = downloadBridge.resolveCookiesSafely(url, this)
                        val guessed = DownloadUriHelper.safeGuessFileName(url, contentDisposition, mimeType)
                        val req = WebDownloadRequest(
                            url = url,
                            contentDisposition = contentDisposition,
                            mimeType = mimeType,
                            suggestedFileName = guessed,
                            contentLength = contentLength,
                            userAgent = userAgent,
                            refererUrl = pageUrl,
                            cookieHeader = cookies
                        )
                        mainHandler.post { dispatchDownloadRequest(req) }
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    if (!isUserGesture || view == null || resultMsg == null) return false
                    return WebDownloadBridge.attachPopupDownloadTransport(
                        hostWebView = view,
                        resultMsg = resultMsg,
                        downloadBridge = downloadBridge,
                        onOpenPopupPage = chromeHandlersProvider?.invoke()?.onOpenPopupUrl,
                        onDispatchDownload = dispatchDownloadRequest
                    )
                }
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    callbacks.onProgressChanged(tabId, newProgress)
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        callbacks.onTitleReceived(tabId, title)
                    }
                }

                override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                    val pageUrl = view?.url.orEmpty()
                    if (icon != null && pageUrl.isNotBlank() && !UrlUtils.isStartPage(pageUrl)) {
                        callbacks.onPageFaviconBitmap(tabId, pageUrl, icon)
                    }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    val cb = filePathCallback ?: return false
                    val handler = chromeHandlersProvider?.invoke()?.onShowFileChooser
                    return handler?.invoke(cb, fileChooserParams) ?: run {
                        cb.onReceiveValue(null)
                        false
                    }
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view != null && callback != null) {
                        chromeHandlersProvider?.invoke()?.onShowCustomView?.invoke(view, callback)
                            ?: callback.onCustomViewHidden()
                    }
                }

                override fun onHideCustomView() {
                    chromeHandlersProvider?.invoke()?.onHideCustomView?.invoke()
                }

                override fun onJsAlert(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: android.webkit.JsResult?
                ): Boolean {
                    val jsResult = result ?: return super.onJsAlert(view, url, message, result)
                    val handler = chromeHandlersProvider?.invoke()?.onJsDialog ?: return false
                    handler(
                        WebJsDialogRequest.Alert(
                            tabId = tabId,
                            url = url ?: view?.url.orEmpty(),
                            message = message.orEmpty(),
                            result = jsResult
                        )
                    )
                    return true
                }

                override fun onJsConfirm(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: android.webkit.JsResult?
                ): Boolean {
                    val jsResult = result ?: return super.onJsConfirm(view, url, message, result)
                    val handler = chromeHandlersProvider?.invoke()?.onJsDialog ?: return false
                    handler(
                        WebJsDialogRequest.Confirm(
                            tabId = tabId,
                            url = url ?: view?.url.orEmpty(),
                            message = message.orEmpty(),
                            result = jsResult
                        )
                    )
                    return true
                }

                override fun onJsPrompt(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    defaultValue: String?,
                    result: android.webkit.JsPromptResult?
                ): Boolean {
                    val jsResult = result ?: return super.onJsPrompt(view, url, message, defaultValue, result)
                    val handler = chromeHandlersProvider?.invoke()?.onJsDialog ?: return false
                    handler(
                        WebJsDialogRequest.Prompt(
                            tabId = tabId,
                            url = url ?: view?.url.orEmpty(),
                            message = message.orEmpty(),
                            defaultValue = defaultValue.orEmpty(),
                            result = jsResult
                        )
                    )
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                @Volatile
                private var currentDocumentHost: String? = null

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    val rawUrl = uri.toString()
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if (scheme == "file") {
                        return !UrlUtils.isOfflineArchiveUrl(rawUrl)
                    }
                    val action = MobileWebCompatHelper.resolveNavigationAction(
                        rawUrl = rawUrl,
                        currentDocHost = currentDocumentHost,
                        isRedirect = request.isRedirect,
                        keepInBrowser = preferencesProvider().keepMobileSitesInBrowser
                    )
                    return when (action) {
                        MobileNavigationAction.LoadInWebView -> false
                        MobileNavigationAction.BlockStayInBrowser -> true
                        is MobileNavigationAction.LoadFallbackUrl -> {
                            currentDocumentHost = WebViewRequestHelper.extractHostLower(action.url)
                            view?.loadUrl(action.url)
                            true
                        }
                        MobileNavigationAction.AllowExternalIntent -> {
                            launchExternalUri(context, view, rawUrl, uri, scheme) { fallbackUrl ->
                                currentDocumentHost = WebViewRequestHelper.extractHostLower(fallbackUrl)
                            }
                            true
                        }
                    }
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    if (request == null) {
                        return super.shouldInterceptRequest(view, null as WebResourceRequest?)
                    }
                    if (request.isForMainFrame) {
                        currentDocumentHost = request.url?.host?.lowercase()?.takeIf { it.isNotBlank() }
                        return super.shouldInterceptRequest(view, request)
                    }
                    val currentPreferences = preferencesProvider()
                    if (!currentPreferences.blockTrackers) {
                        return super.shouldInterceptRequest(view, request)
                    }
                    val reqUrl = request.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                    val docHost = currentDocumentHost ?: request.requestHeaders["Referer"]?.let { ref ->
                        WebViewRequestHelper.extractHostLower(ref)
                    }
                    val category = WebViewRequestHelper.classifyResource(reqUrl, request.requestHeaders)
                    val decision = contentBlocker.evaluateRequest(
                        requestUrl = reqUrl,
                        documentHost = docHost,
                        category = category
                    )
                    if (decision.shouldBlock) {
                        callbacks.onTrackerBlocked(tabId)
                        return WebViewRequestHelper.emptyBlockedResponse()
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank()) {
                        currentDocumentHost = WebViewRequestHelper.extractHostLower(url)
                        passwordCoordinator?.onPageNavigated(tabId, url)
                        callbacks.onPageStarted(tabId, url)
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true && error != null) {
                        val failedUrl = request.url?.toString().orEmpty()
                        if (WebViewRequestHelper.isLikelyBlockedNetworkError(error.errorCode) &&
                            failedUrl.isNotBlank()
                        ) {
                            callbacks.onMainFrameNetworkError(
                                tabId = tabId,
                                url = failedUrl,
                                errorCode = error.errorCode,
                                description = error.description?.toString().orEmpty()
                            )
                        }
                    }
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    super.onPageCommitVisible(view, url)
                    if (view != null && !url.isNullOrBlank() && !UrlUtils.isStartPage(url) && preferencesProvider().javaScriptEnabled) {
                        view.evaluateJavascript(WebDownloadBridge.buildAnchorDownloadHelperScript(), null)
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    val resolvedUrl = url ?: view?.url.orEmpty()
                    val resolvedTitle = view?.title?.takeIf { it.isNotBlank() } ?: resolvedUrl
                    val host = WebViewRequestHelper.extractHostLower(resolvedUrl)
                    currentDocumentHost = host

                    val currentPreferences = preferencesProvider()
                    injectCosmeticCssIfEnabled(view, resolvedUrl, host, currentPreferences, contentBlocker)
                    if (view != null && currentPreferences.javaScriptEnabled && !UrlUtils.isStartPage(resolvedUrl)) {
                        view.evaluateJavascript(WebDownloadBridge.buildAnchorDownloadHelperScript(), null)
                        if (currentPreferences.keepMobileSitesInBrowser) {
                            view.evaluateJavascript(MobileWebCompatHelper.buildMobileCompatScript(host), null)
                        }
                    }

                    if (view != null && !UrlUtils.isStartPage(resolvedUrl)) {
                        WebMediaInspector.inspectDirectImage(view, resolvedUrl) { imageInfo ->
                            callbacks.onDirectImageDetected(tabId, imageInfo)
                        }
                        WebMediaInspector.extractFaviconUrls(view, resolvedUrl) { iconUrls ->
                            callbacks.onPageFaviconUrls(tabId, resolvedUrl, iconUrls)
                        }
                        if (passwordCoordinator != null && currentPreferences.javaScriptEnabled) {
                            WebFormInspector.attachFormDetector(view, resolvedUrl, isIncognito = isIncognito)
                        }
                        passwordCoordinator?.onPageNavigated(tabId, resolvedUrl)
                    } else {
                        callbacks.onDirectImageDetected(tabId, null)
                    }

                    if (view != null && !UrlUtils.isStartPage(resolvedUrl) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        view.postVisualStateCallback(
                            System.nanoTime(),
                            object : WebView.VisualStateCallback() {
                                override fun onComplete(requestId: Long) {
                                    callbacks.onVisualStateReady(tabId, resolvedUrl)
                                }
                            }
                        )
                    }

                    callbacks.onPageFinished(
                        tabId = tabId,
                        url = resolvedUrl,
                        title = resolvedTitle,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true
                    )
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (!url.isNullOrBlank() && !UrlUtils.isStartPage(url)) {
                        val currentPreferences = preferencesProvider()
                        val host = WebViewRequestHelper.extractHostLower(url)
                        currentDocumentHost = host
                        passwordCoordinator?.onPageNavigated(tabId, url)
                        injectCosmeticCssIfEnabled(view, url, host, currentPreferences, contentBlocker)
                        if (view != null && currentPreferences.javaScriptEnabled) {
                            view.evaluateJavascript(WebDownloadBridge.buildAnchorDownloadHelperScript(), null)
                            if (currentPreferences.keepMobileSitesInBrowser) {
                                view.evaluateJavascript(MobileWebCompatHelper.buildMobileCompatScript(host), null)
                            }
                        }
                        if (view != null && passwordCoordinator != null && currentPreferences.javaScriptEnabled) {
                            WebFormInspector.attachFormDetector(view, url, isIncognito = isIncognito)
                        }
                        if (view != null && !isReload) {
                            WebMediaInspector.inspectDirectImage(view, url) { imageInfo ->
                                callbacks.onDirectImageDetected(tabId, imageInfo)
                            }
                            WebMediaInspector.extractFaviconUrls(view, url) { iconUrls ->
                                callbacks.onPageFaviconUrls(tabId, url, iconUrls)
                            }
                        }
                        callbacks.onUrlHistoryUpdated(
                            tabId = tabId,
                            url = url,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true,
                            isReload = isReload,
                            pageTitle = view?.title?.takeIf { it.isNotBlank() }
                        )
                        if (view != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            view.postVisualStateCallback(
                                System.nanoTime(),
                                object : WebView.VisualStateCallback() {
                                    override fun onComplete(requestId: Long) {
                                        callbacks.onVisualStateReady(tabId, url)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE)) {
                WebViewCompat.setWebViewRenderProcessClient(
                    this,
                    object : WebViewRenderProcessClient() {
                        override fun onRenderProcessUnresponsive(
                            view: WebView,
                            renderer: WebViewRenderProcess?
                        ) {
                            renderer?.terminate()
                        }

                        override fun onRenderProcessResponsive(
                            view: WebView,
                            renderer: WebViewRenderProcess?
                        ) = Unit
                    }
                )
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun applySettings(
        webView: WebView,
        isIncognito: Boolean,
        isDesktopMode: Boolean,
        preferences: BrowserPreferences,
        sandboxProfileName: String? = null
    ) {
        val settings = webView.settings
        settings.javaScriptEnabled = preferences.javaScriptEnabled
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(true)
        settings.domStorageEnabled = !isIncognito
        settings.databaseEnabled = !isIncognito
        settings.allowFileAccess = true
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = if (isIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        settings.userAgentString = when {
            isDesktopMode -> DESKTOP_USER_AGENT
            preferences.keepMobileSitesInBrowser -> resolveCleanMobileUserAgent(webView.context)
            else -> null
        }

        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
            ) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, preferences.forceDarkWeb)
            } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
                @Suppress("DEPRECATION")
                WebSettingsCompat.setForceDark(
                    settings,
                    if (preferences.forceDarkWeb) {
                        WebSettingsCompat.FORCE_DARK_ON
                    } else {
                        WebSettingsCompat.FORCE_DARK_OFF
                    }
                )
            }
        }

        runCatching {
            val cookieManager = if (isIncognito) {
                CookieManager.getInstance()
            } else {
                SandboxProfileEngine.resolveCookieManager(webView, sandboxProfileName)
            }
            cookieManager?.apply {
                setAcceptCookie(!isIncognito)
                setAcceptThirdPartyCookies(webView, !isIncognito && !preferences.blockTrackers)
            }
        }
    }

    private fun injectCosmeticCssIfEnabled(
        view: WebView?,
        url: String,
        host: String?,
        preferences: BrowserPreferences,
        contentBlocker: ContentBlockerEngine
    ) {
        if (view != null &&
            preferences.blockTrackers &&
            preferences.cosmeticFilteringEnabled &&
            preferences.javaScriptEnabled &&
            !UrlUtils.isStartPage(url)
        ) {
            val css = contentBlocker.cosmeticCssForHost(host)
            if (!css.isNullOrBlank()) {
                view.evaluateJavascript(WebViewRequestHelper.buildCosmeticInjectScript(css), null)
            }
        }
    }

    private fun launchExternalUri(
        context: Context,
        view: WebView?,
        rawUrl: String,
        uri: Uri,
        scheme: String,
        onFallbackLoad: (String) -> Unit = {}
    ) {
        if (scheme == "intent") {
            val parsed = WebViewRequestHelper.parseAndSanitizeExternalIntent(rawUrl)
            if (parsed != null) {
                val launched = runCatching {
                    context.startActivity(parsed)
                    true
                }.getOrDefault(false)
                if (!launched) {
                    val fallbackUrl = parsed.getStringExtra("browser_fallback_url")
                    if (!fallbackUrl.isNullOrBlank() &&
                        (fallbackUrl.startsWith("http://", ignoreCase = true) ||
                            fallbackUrl.startsWith("https://", ignoreCase = true))
                    ) {
                        onFallbackLoad(fallbackUrl)
                        view?.loadUrl(fallbackUrl)
                    }
                }
            }
            return
        }
        runCatching {
            val intent = WebViewRequestHelper.sanitizeExternalIntent(Intent(Intent.ACTION_VIEW, uri))
            context.startActivity(intent)
        }
    }
}
