package com.example.core.webengine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.core.common.UrlUtils
import com.example.feature.browser.model.ContextTargetKind
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Pure GeckoView delegate builders and URI/context-menu/error mappers for [GeckoWebEngineSession].
 */
internal object GeckoSessionDelegates {

    fun parseExternalIntent(rawUrl: String): Intent? {
        val parsed = runCatching {
            Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
        }.getOrNull() ?: return null
        return sanitizeExternalIntent(parsed)
    }

    fun sanitizeExternalIntent(intent: Intent): Intent = intent.apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        component = null
        selector = null
        clipData = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            identifier = null
        }
        val unsafeGrantFlags =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        flags = (flags and unsafeGrantFlags.inv()) or Intent.FLAG_ACTIVITY_NEW_TASK
    }

    fun launchExternalUri(
        context: Context,
        rawUrl: String,
        onFallbackUrl: (String) -> Unit
    ) {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "intent") {
            val parsed = parseExternalIntent(rawUrl) ?: return
            val launched = runCatching {
                context.startActivity(parsed)
                true
            }.getOrDefault(false)
            if (!launched) {
                val fallback = parsed.getStringExtra("browser_fallback_url")
                if (!fallback.isNullOrBlank() &&
                    (fallback.startsWith("http://", ignoreCase = true) ||
                        fallback.startsWith("https://", ignoreCase = true))
                ) {
                    onFallbackUrl(fallback)
                }
            }
            return
        }
        runCatching {
            context.startActivity(sanitizeExternalIntent(Intent(Intent.ACTION_VIEW, uri)))
        }
    }

    fun mapContextElementToTarget(
        tabId: String,
        screenX: Int,
        screenY: Int,
        element: GeckoSession.ContentDelegate.ContextElement
    ): WebContextMenuTarget? {
        val linkUri = element.linkUri?.trim()?.takeIf { it.isNotBlank() }
        val srcUri = element.srcUri?.trim()?.takeIf { it.isNotBlank() }
        val isImage = element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE ||
            srcUri != null && element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_NONE && linkUri == null

        val kind = when {
            linkUri != null && linkUri.startsWith("mailto:", ignoreCase = true) -> ContextTargetKind.EMAIL
            linkUri != null && linkUri.startsWith("tel:", ignoreCase = true) -> ContextTargetKind.PHONE
            linkUri != null && linkUri.startsWith("geo:", ignoreCase = true) -> ContextTargetKind.GEO
            linkUri != null && isImage -> ContextTargetKind.IMAGE_LINK
            isImage -> ContextTargetKind.IMAGE
            linkUri != null -> ContextTargetKind.LINK
            else -> return null
        }

        return WebContextMenuTarget(
            tabId = tabId,
            kind = kind,
            linkUrl = if (kind == ContextTargetKind.IMAGE) null else linkUri,
            linkText = element.title?.takeIf { it.isNotBlank() },
            imageUrl = if (isImage) srcUri else null,
            imageAlt = element.altText?.takeIf { it.isNotBlank() },
            touchX = screenX.toFloat(),
            touchY = screenY.toFloat()
        )
    }

    fun isXpiExtensionResponse(
        url: String,
        mimeType: String?,
        contentDisposition: String? = null
    ): Boolean {
        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (cleanMime == "application/x-xpinstall") return true
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        if (path.endsWith(".xpi")) return true
        val guessed = DownloadUriHelper.safeGuessFileName(url, contentDisposition, mimeType)
        return guessed.endsWith(".xpi", ignoreCase = true)
    }

    fun isLikelyBlockedNetworkError(error: WebRequestError): Boolean {
        return when (error.category) {
            WebRequestError.ERROR_CATEGORY_NETWORK,
            WebRequestError.ERROR_CATEGORY_PROXY,
            WebRequestError.ERROR_CATEGORY_SECURITY -> true
            else -> false
        }
    }

    internal const val ERROR_PAGE_MARKER = "orbit-load-error-page"

    fun shouldIgnoreSpuriousBlankNavigation(
        incomingUrl: String?,
        currentOrPendingUrl: String?
    ): Boolean = UrlUtils.isStartPage(incomingUrl) && !UrlUtils.isStartPage(currentOrPendingUrl)

    fun buildLoadErrorHtmlDataUri(uri: String?, error: WebRequestError): String {
        val safeUrl = uri?.trim().orEmpty()
        val displayUrl = safeUrl.ifBlank { "This page" }
        val categoryLabel = when (error.category) {
            WebRequestError.ERROR_CATEGORY_NETWORK -> "Network connection could not be reached."
            WebRequestError.ERROR_CATEGORY_PROXY -> "Local unblock proxy could not reach this site."
            WebRequestError.ERROR_CATEGORY_SECURITY -> "Secure connection (TLS/HTTPS) could not be verified."
            WebRequestError.ERROR_CATEGORY_CONTENT -> "The page content could not be loaded."
            else -> "The page could not be loaded right now."
        }
        val canRetry = safeUrl.startsWith("http://", ignoreCase = true) ||
            safeUrl.startsWith("https://", ignoreCase = true)
        val retryButton = if (canRetry) {
            "<a class=\"btn\" href=\"${escapeHtml(safeUrl)}\">Try Again</a>"
        } else {
            ""
        }
        val html = buildString {
            append("<!doctype html><html><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<!-- $ERROR_PAGE_MARKER -->")
            append("<style>")
            append(":root{color-scheme:light dark;}")
            append("body{margin:0;padding:24px;font-family:system-ui,-apple-system,sans-serif;background:#f8fafc;color:#0f172a;display:flex;align-items:center;justify-content:center;min-height:85vh;}")
            append("@media(prefers-color-scheme:dark){body{background:#0b1220;color:#e2e8f0;}.card{background:#111c33;border-color:#23314d;}.muted{color:#94a3b8;}}")
            append(".card{max-width:440px;width:100%;background:#ffffff;border:1px solid #e2e8f0;border-radius:16px;padding:24px;box-sizing:border-box;}")
            append("h1{margin:0 0 8px 0;font-size:20px;line-height:1.3;}p{margin:0 0 14px 0;font-size:14px;line-height:1.5;}")
            append(".muted{color:#475569;word-break:break-word;font-size:13px;}.code{font-family:monospace;font-size:12px;margin-bottom:18px;}")
            append(".btn{display:inline-block;padding:10px 18px;border-radius:10px;background:#2563eb;color:#ffffff;text-decoration:none;font-weight:600;font-size:14px;}")
            append("</style></head><body><div class=\"card\">")
            append("<h1>Unable to open page</h1>")
            append("<p>${escapeHtml(categoryLabel)}</p>")
            append("<p class=\"muted\">${escapeHtml(displayUrl)}</p>")
            append("<p class=\"muted code\">Error code: ${error.code}</p>")
            append(retryButton)
            append("</div></body></html>")
        }
        return "data:text/html;charset=utf-8,${Uri.encode(html)}"
    }

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        raw.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    fun buildPromptDelegate(
        tabId: String,
        urlProvider: () -> String,
        chromeHandlersProvider: () -> EngineChromeUiHandlers?
    ): GeckoSession.PromptDelegate = object : GeckoSession.PromptDelegate {
        override fun onAlertPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.AlertPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onJsDialog ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineJsDialogRequest.Alert(
                    tabId = tabId,
                    url = urlProvider(),
                    message = prompt.message.orEmpty(),
                    onConfirm = { result.complete(prompt.dismiss()) },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onButtonPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.ButtonPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onJsDialog ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineJsDialogRequest.Confirm(
                    tabId = tabId,
                    url = urlProvider(),
                    message = prompt.message.orEmpty(),
                    onConfirm = {
                        result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE))
                    },
                    onCancel = {
                        result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                    }
                )
            )
            return result
        }

        override fun onTextPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.TextPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onJsDialog ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineJsDialogRequest.Prompt(
                    tabId = tabId,
                    url = urlProvider(),
                    message = prompt.message.orEmpty(),
                    defaultValue = prompt.defaultValue.orEmpty(),
                    onConfirm = { text -> result.complete(prompt.confirm(text)) },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onFilePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.FilePrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onShowFileChooser ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            val allowMultiple = prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE
            val mimeTypes = prompt.mimeTypes?.toList().orEmpty()
            val handled = handler(
                EngineFileChooserRequest(
                    allowMultiple = allowMultiple,
                    acceptTypes = mimeTypes,
                    captureEnabled = prompt.capture != GeckoSession.PromptDelegate.FilePrompt.Capture.NONE,
                    onResult = { uris ->
                        if (uris.isNullOrEmpty()) {
                            result.complete(prompt.dismiss())
                        } else {
                            result.complete(prompt.confirm(session.getContextOrFallback(), uris))
                        }
                    }
                )
            )
            if (!handled) {
                result.complete(prompt.dismiss())
            }
            return result
        }

        private fun GeckoSession.getContextOrFallback(): Context {
            return checkNotNull(GeckoRuntimeManager.getOrNull()?.let { appContextRef }) {
                "Application context unavailable for file prompt"
            }
        }
    }

    @Volatile
    private var appContextRef: Context? = null

    fun setAppContext(context: Context) {
        appContextRef = context.applicationContext
    }

    fun stageExternalResponseBodyIfNeeded(
        context: Context,
        response: WebResponse
    ): File? {
        val body = response.body ?: return null
        val stagingDir = File(context.cacheDir, "download_staging").apply { mkdirs() }
        val file = File(stagingDir, "orbit_gecko_${UUID.randomUUID()}.part")
        return runCatching {
            body.use { input ->
                FileOutputStream(file).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            file
        }.onFailure {
            runCatching { file.delete() }
        }.getOrNull()
    }

    fun extractHeaderCaseInsensitive(headers: Map<String, String>, target: String): String? {
        headers[target]?.let { return it }
        return headers.entries.firstOrNull { it.key.equals(target, ignoreCase = true) }?.value
    }

    fun handleNavigationRequest(
        context: Context,
        rawUrl: String,
        currentDocHost: String?,
        isRedirect: Boolean,
        keepInBrowser: Boolean,
        onLoadFallback: (String) -> Unit
    ): AllowOrDeny {
        val scheme = Uri.parse(rawUrl).scheme?.lowercase().orEmpty()
        if (scheme == "file") {
            return if (UrlUtils.isOfflineArchiveUrl(rawUrl)) AllowOrDeny.ALLOW else AllowOrDeny.DENY
        }
        if (scheme == "moz-extension" || scheme == "about") {
            return AllowOrDeny.ALLOW
        }
        val action = com.example.feature.browser.webview.MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = rawUrl,
            currentDocHost = currentDocHost,
            isRedirect = isRedirect,
            keepInBrowser = keepInBrowser
        )
        return when (action) {
            com.example.feature.browser.webview.MobileNavigationAction.LoadInWebView -> AllowOrDeny.ALLOW
            com.example.feature.browser.webview.MobileNavigationAction.BlockStayInBrowser -> AllowOrDeny.DENY
            is com.example.feature.browser.webview.MobileNavigationAction.LoadFallbackUrl -> {
                onLoadFallback(action.url)
                AllowOrDeny.DENY
            }
            com.example.feature.browser.webview.MobileNavigationAction.AllowExternalIntent -> {
                launchExternalUri(context, rawUrl, onLoadFallback)
                AllowOrDeny.DENY
            }
        }
    }

    fun handleExternalResponse(
        appContext: Context,
        response: WebResponse,
        refererUrl: String?,
        executeIo: (() -> Unit) -> Unit,
        onInstallExtension: (String) -> Unit,
        onDownloadRequest: (EngineDownloadRequest) -> Unit
    ) {
        val uri = response.uri
        val disp = extractHeaderCaseInsensitive(response.headers, "Content-Disposition")
        val mime = extractHeaderCaseInsensitive(response.headers, "Content-Type")
            ?.substringBefore(';')?.trim()
        if (isXpiExtensionResponse(uri, mime, disp)) {
            runCatching { response.body?.close() }
            onInstallExtension(uri)
            return
        }
        val contentLength = extractHeaderCaseInsensitive(response.headers, "Content-Length")
            ?.toLongOrNull() ?: -1L
        val guessed = DownloadUriHelper.safeGuessFileName(uri, disp, mime)
        if (DownloadUriHelper.isBlobUrl(uri) || DownloadUriHelper.isDataUrl(uri)) {
            executeIo {
                val staged = stageExternalResponseBodyIfNeeded(appContext, response)
                onDownloadRequest(
                    EngineDownloadRequest(
                        url = uri,
                        contentDisposition = disp,
                        mimeType = mime,
                        suggestedFileName = guessed,
                        stagedFilePath = staged?.absolutePath,
                        contentLength = staged?.length() ?: contentLength,
                        refererUrl = refererUrl
                    )
                )
            }
        } else {
            runCatching { response.body?.close() }
            onDownloadRequest(
                EngineDownloadRequest(
                    url = uri,
                    contentDisposition = disp,
                    mimeType = mime,
                    suggestedFileName = guessed,
                    contentLength = contentLength,
                    refererUrl = refererUrl
                )
            )
        }
    }

    fun notifyPasswordCoordinatorFocus(
        coordinator: BrowserPasswordCoordinator?,
        tabId: String,
        isIncognito: Boolean,
        parsed: OrbitCompanionBridge.ParsedPasswordFocus
    ) {
        coordinator?.onLoginFieldFocused(
            tabId = tabId,
            pageUrl = parsed.pageUrl,
            formType = parsed.formType,
            hasUsernameField = parsed.hasUser,
            hasPasswordField = parsed.hasPass,
            isIncognito = isIncognito
        )
    }

    fun attachScrollTracking(
        session: GeckoSession,
        mainHandler: android.os.Handler,
        onScrollChangedPx: (Int) -> Unit
    ) {
        session.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                onScrollChangedPx(scrollY.coerceAtLeast(0))
            }
        }
        session.compositorScrollDelegate = object : GeckoSession.CompositorScrollDelegate {
            override fun onScrollChanged(
                session: GeckoSession,
                update: GeckoSession.ScrollPositionUpdate
            ) {
                val zoom = if (update.zoom.isFinite() && update.zoom > 0.05f) update.zoom else 1f
                val computedScrollY = (update.scrollY * zoom).toInt().coerceAtLeast(0)
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                    onScrollChangedPx(computedScrollY)
                } else {
                    mainHandler.post { onScrollChangedPx(computedScrollY) }
                }
            }
        }
    }
}
