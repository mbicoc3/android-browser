package com.example.feature.browser.webview

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.View
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.model.DirectImageInfo
import java.io.ByteArrayInputStream

sealed interface WebJsDialogRequest {
    val tabId: String
    val url: String
    val message: String

    data class Alert(
        override val tabId: String,
        override val url: String,
        override val message: String,
        val result: JsResult
    ) : WebJsDialogRequest

    data class Confirm(
        override val tabId: String,
        override val url: String,
        override val message: String,
        val result: JsResult
    ) : WebJsDialogRequest

    data class Prompt(
        override val tabId: String,
        override val url: String,
        override val message: String,
        val defaultValue: String,
        val result: JsPromptResult
    ) : WebJsDialogRequest
}

data class WebChromeUiHandlers(
    val onShowFileChooser: ((ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean)? = null,
    val onShowCustomView: ((View, WebChromeClient.CustomViewCallback) -> Unit)? = null,
    val onHideCustomView: (() -> Unit)? = null,
    val onJsDialog: ((WebJsDialogRequest) -> Unit)? = null,
    val onOpenPopupUrl: ((String) -> Unit)? = null
)

interface WebViewCallbacks {
    fun onPageStarted(tabId: String, url: String)
    fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean)
    fun onProgressChanged(tabId: String, progress: Int)
    fun onTitleReceived(tabId: String, title: String)
    fun onTrackerBlocked(tabId: String)
    fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?)
    fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?)
    fun onDownloadRequested(request: WebDownloadRequest) =
        onDownloadRequested(request.url, request.contentDisposition, request.mimeType)
    fun onDownloadStartedClearLoading(tabId: String) {}
    fun onDownloadStatusMessage(tabId: String, message: String) {}
    fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int)
    fun onPageFaviconBitmap(tabId: String, pageUrl: String, bitmap: Bitmap) {}
    fun onPageFaviconUrls(tabId: String, pageUrl: String, iconUrls: List<String>) {}
    fun onUrlHistoryUpdated(
        tabId: String,
        url: String,
        canGoBack: Boolean,
        canGoForward: Boolean,
        isReload: Boolean = false,
        pageTitle: String? = null
    ) {}
    fun onVisualStateReady(tabId: String, url: String?) {}
    fun onMainFrameNetworkError(
        tabId: String,
        url: String,
        errorCode: Int,
        description: String
    ) {}
}

/**
 * Low-allocation WebView request parsing, MIME classification, and cosmetic script utilities
 * for [OrbitWebViewFactory] hot paths (`shouldInterceptRequest` / `onPageFinished`).
 */
internal object WebViewRequestHelper {

    private val EMPTY_BYTES = ByteArray(0)

    fun emptyBlockedResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(EMPTY_BYTES))

    fun extractHostLower(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        var start = 0
        var end = rawUrl.length
        while (start < end && rawUrl[start].isWhitespace()) start++
        while (end > start && rawUrl[end - 1].isWhitespace()) end--
        if (start >= end) return null

        val schemeSep = rawUrl.indexOf("://", start)
        if (schemeSep >= 0 && schemeSep < end) {
            start = schemeSep + 3
        } else if (start + 1 < end && rawUrl[start] == '/' && rawUrl[start + 1] == '/') {
            start += 2
        } else {
            val colonIdx = rawUrl.indexOf(':', start)
            if (colonIdx in start until end) return null
        }

        var authEnd = end
        for (i in start until end) {
            val c = rawUrl[i]
            if (c == '/' || c == '?' || c == '#') {
                authEnd = i
                break
            }
        }
        if (start >= authEnd) return null

        val atIdx = rawUrl.indexOf('@', start)
        if (atIdx in start until authEnd) start = atIdx + 1
        if (start >= authEnd) return null

        if (rawUrl[start] == '[') {
            val closeBracket = rawUrl.indexOf(']', start + 1)
            if (closeBracket !in (start + 1) until authEnd) return null
            return rawUrl.substring(start + 1, closeBracket).lowercase()
        }

        val portColon = rawUrl.indexOf(':', start)
        if (portColon in start until authEnd) authEnd = portColon
        if (start >= authEnd) return null

        return rawUrl.substring(start, authEnd).lowercase().takeIf { it.isNotBlank() }
    }

    fun classifyResource(url: String, headers: Map<String, String>?): WebResourceCategory {
        val accept = extractAcceptHeaderLower(headers)
        var pathEnd = url.length
        for (i in 0 until url.length) {
            val c = url[i]
            if (c == '?' || c == '#') {
                pathEnd = i
                break
            }
        }
        return when {
            endsWithIgnoreCase(url, pathEnd, ".js") ||
                endsWithIgnoreCase(url, pathEnd, ".mjs") ||
                accept.contains("javascript") -> WebResourceCategory.SCRIPT
            endsWithIgnoreCase(url, pathEnd, ".css") ||
                accept.contains("text/css") -> WebResourceCategory.STYLESHEET
            endsWithIgnoreCase(url, pathEnd, ".png") ||
                endsWithIgnoreCase(url, pathEnd, ".jpg") ||
                endsWithIgnoreCase(url, pathEnd, ".jpeg") ||
                endsWithIgnoreCase(url, pathEnd, ".webp") ||
                endsWithIgnoreCase(url, pathEnd, ".gif") ||
                accept.startsWith("image/") -> WebResourceCategory.IMAGE
            accept.contains("application/json") -> WebResourceCategory.XHR_FETCH
            else -> WebResourceCategory.OTHER
        }
    }

    fun buildCosmeticInjectScript(css: String): String {
        val escaped = buildString(css.length + 16) {
            for (i in 0 until css.length) {
                when (val c = css[i]) {
                    '\\' -> append("\\\\")
                    '\'' -> append("\\'")
                    '\n', '\r' -> append(' ')
                    else -> append(c)
                }
            }
        }
        return "(function(){try{var id='__orbit_cosmetic';var el=document.getElementById(id);" +
            "if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}" +
            "el.textContent='$escaped';}catch(e){}})();"
    }

    private fun extractAcceptHeaderLower(headers: Map<String, String>?): String {
        if (headers.isNullOrEmpty()) return ""
        val direct = headers["Accept"] ?: headers["accept"]
        if (direct != null) return direct.lowercase()
        for ((k, v) in headers) {
            if (k.equals("Accept", ignoreCase = true)) return v.lowercase()
        }
        return ""
    }

    fun parseAndSanitizeExternalIntent(rawUrl: String): Intent? {
        val parsed = runCatching {
            Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
        }.getOrNull() ?: return null
        return sanitizeExternalIntent(parsed)
    }

    fun sanitizeExternalIntent(intent: Intent): Intent {
        return intent.apply {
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
    }

    private fun endsWithIgnoreCase(str: String, endIdx: Int, suffix: String): Boolean {
        val start = endIdx - suffix.length
        if (start < 0) return false
        return str.regionMatches(start, suffix, 0, suffix.length, ignoreCase = true)
    }

    fun isLikelyBlockedNetworkError(errorCode: Int): Boolean {
        return errorCode == WebViewClient.ERROR_HOST_LOOKUP ||
            errorCode == WebViewClient.ERROR_CONNECT ||
            errorCode == WebViewClient.ERROR_TIMEOUT ||
            errorCode == WebViewClient.ERROR_IO ||
            errorCode == WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ||
            errorCode == WebViewClient.ERROR_UNKNOWN
    }
}
