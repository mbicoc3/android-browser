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

    internal val ALLOWED_EXTERNAL_SCHEMES: Set<String> = setOf(
        "http",
        "https",
        "mailto",
        "tel",
        "sms",
        "smsto",
        "mms",
        "mmsto",
        "geo",
        "market",
        "upi"
    )

    internal fun isAllowedExternalScheme(rawScheme: String?): Boolean {
        val scheme = rawScheme?.trim()?.lowercase().orEmpty()
        return scheme in ALLOWED_EXTERNAL_SCHEMES
    }

    fun parseExternalIntent(rawUrl: String): Intent? {
        val parsed = runCatching {
            Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
        }.getOrNull() ?: return null
        val sanitized = sanitizeExternalIntent(parsed)
        val innerScheme = sanitized.data?.scheme
        if (innerScheme != null && !isAllowedExternalScheme(innerScheme)) {
            return null
        }
        return sanitized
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
            if (context is android.app.Activity) {
                parsed.flags = parsed.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
            }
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
        if (!isAllowedExternalScheme(scheme)) {
            return
        }
        val viewIntent = sanitizeExternalIntent(Intent(Intent.ACTION_VIEW, uri))
        if (context is android.app.Activity) {
            viewIntent.flags = viewIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
        }
        runCatching {
            context.startActivity(viewIntent)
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
        if (error.code == WebRequestError.ERROR_UNKNOWN) return true
        return when (error.category) {
            WebRequestError.ERROR_CATEGORY_NETWORK,
            WebRequestError.ERROR_CATEGORY_PROXY,
            WebRequestError.ERROR_CATEGORY_SECURITY -> true
            else -> false
        }
    }

    internal const val ERROR_PAGE_MARKER = OrbitErrorPageBuilder.ERROR_PAGE_MARKER

    fun shouldIgnoreSpuriousBlankNavigation(
        incomingUrl: String?,
        currentOrPendingUrl: String?
    ): Boolean = UrlUtils.isStartPage(incomingUrl) && !UrlUtils.isStartPage(currentOrPendingUrl)

    fun buildLoadErrorHtmlDataUri(
        uri: String?,
        error: WebRequestError,
        isDarkTheme: Boolean? = null,
        isIncognito: Boolean = false
    ): String = OrbitErrorPageBuilder.buildLoadErrorHtmlDataUri(
        uri = uri,
        error = error,
        isDarkTheme = isDarkTheme,
        isIncognito = isIncognito
    )

    fun buildPromptDelegate(
        tabId: String,
        urlProvider: () -> String,
        chromeHandlersProvider: () -> EngineChromeUiHandlers?
    ): GeckoSession.PromptDelegate = GeckoPromptDelegateFactory.build(
        tabId = tabId,
        urlProvider = urlProvider,
        appContextProvider = { GeckoRuntimeManager.getOrNull()?.let { appContextRef } },
        chromeHandlersProvider = chromeHandlersProvider
    )

    internal const val MAX_HTTP_STAGE_BYTES = 25L * 1024L * 1024L
    private const val STALE_STAGE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

    @Volatile
    private var appContextRef: Context? = null

    fun setAppContext(context: Context) {
        appContextRef = context.applicationContext
    }

    fun pruneStaleDownloadStagingFiles(context: Context, maxAgeMs: Long = STALE_STAGE_MAX_AGE_MS) {
        val stagingDir = File(context.cacheDir, "download_staging")
        val cutoff = System.currentTimeMillis() - maxAgeMs
        stagingDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".part") && f.lastModified() < cutoff) {
                runCatching { f.delete() }
            }
        }
    }

    fun stageExternalResponseBodyIfNeeded(
        context: Context,
        response: WebResponse,
        maxBytes: Long = Long.MAX_VALUE
    ): File? {
        val body = response.body ?: return null
        pruneStaleDownloadStagingFiles(context)
        val stagingDir = File(context.cacheDir, "download_staging").apply { mkdirs() }
        val file = File(stagingDir, "orbit_gecko_${UUID.randomUUID()}.part")
        return runCatching {
            body.use { input ->
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalStateException("Response stream exceeded staging limit ($maxBytes)")
                        }
                        output.write(buffer, 0, read)
                    }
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
        val isBlobOrData = DownloadUriHelper.isBlobUrl(uri) || DownloadUriHelper.isDataUrl(uri)
        val shouldStageHttpStream = response.body != null &&
            (contentLength in 0L..MAX_HTTP_STAGE_BYTES || contentLength == -1L)
        if (isBlobOrData || shouldStageHttpStream) {
            val cap = if (isBlobOrData) Long.MAX_VALUE else MAX_HTTP_STAGE_BYTES
            executeIo {
                val staged = stageExternalResponseBodyIfNeeded(appContext, response, maxBytes = cap)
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
        parsed: OrbitCompanionBridge.ParsedPasswordFocus,
        systemAutofillEnabled: Boolean = true,
        autofillMode: com.example.core.datastore.BrowserAutofillMode = com.example.core.datastore.BrowserAutofillMode.SMART,
        externalSystemAutofillActive: Boolean = false
    ) {
        coordinator?.onLoginFieldFocused(
            tabId = tabId,
            pageUrl = parsed.pageUrl,
            formType = parsed.formType,
            hasUsernameField = parsed.hasUser,
            hasPasswordField = parsed.hasPass,
            isIncognito = isIncognito,
            systemAutofillEnabled = systemAutofillEnabled,
            autofillMode = autofillMode,
            externalSystemAutofillActive = externalSystemAutofillActive
        )
    }
}
