package com.example.core.webengine

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import java.io.File

/**
 * Abstraction layer decoupling Orbit's UI, tabs, and content blocker from a specific
 * browser rendering backend. Migrated from System WebView to Mozilla GeckoView so full
 * WebExtensions (.xpi / AMO / native messaging) run natively behind [WebEngineSession].
 */
enum class WebEngineBackend(val displayName: String) {
    MOZILLA_GECKOVIEW("Mozilla GeckoView (WebExtensions)"),
    ANDROID_SYSTEM_WEBVIEW("Android System WebView (Legacy)"),
    CHROMIUM_EMBEDDED("Embedded Chromium / ContentShell")
}

enum class WebResourceCategory {
    MAIN_FRAME,
    SCRIPT,
    IMAGE,
    STYLESHEET,
    XHR_FETCH,
    OTHER
}

data class BlockDecision(
    val shouldBlock: Boolean,
    val matchedRule: String? = null,
    val listSource: String? = null
)

interface ContentBlockerEngine {
    fun evaluateRequest(
        requestUrl: String,
        documentHost: String?,
        category: WebResourceCategory
    ): BlockDecision

    fun cosmeticCssForHost(host: String?): String?
}

sealed interface EngineJsDialogRequest {
    val tabId: String
    val url: String
    val message: String

    data class Alert(
        override val tabId: String,
        override val url: String,
        override val message: String,
        val onConfirm: () -> Unit,
        val onCancel: () -> Unit
    ) : EngineJsDialogRequest

    data class Confirm(
        override val tabId: String,
        override val url: String,
        override val message: String,
        val onConfirm: () -> Unit,
        val onCancel: () -> Unit
    ) : EngineJsDialogRequest

    data class Prompt(
        override val tabId: String,
        override val url: String,
        override val message: String,
        val defaultValue: String,
        val onConfirm: (String) -> Unit,
        val onCancel: () -> Unit
    ) : EngineJsDialogRequest
}

data class EngineFileChooserRequest(
    val allowMultiple: Boolean,
    val acceptTypes: List<String>,
    val captureEnabled: Boolean,
    val onResult: (Array<Uri>?) -> Unit
)

interface WebEngineSession {
    val backend: WebEngineBackend
    val currentUrl: String?
    val currentTitle: String?
    val canGoBack: Boolean
        get() = false
    val canGoForward: Boolean
        get() = false
    val lastDispatchedUrl: String?
        get() = null

    fun loadUrl(url: String)
    fun reload()
    fun stopLoading()
    fun goBack()
    fun goForward()
    fun findAllAsync(query: String)
    fun findNext(forward: Boolean)
    fun clearMatches()
    fun evaluateScript(script: String, onResult: ((String?) -> Unit)? = null)
    fun clearHttpCache()
    fun pauseSession()
    fun resumeSession()
    fun saveSessionState(outState: Bundle): Boolean
    fun restoreSessionState(inState: Bundle): Boolean
    fun captureVisualPreview(onResult: (Bitmap?) -> Unit) {
        onResult(null)
    }

    fun fillCredentials(
        expectedPageUrl: String,
        username: String,
        password: String,
        isIncognito: Boolean = false
    ) = Unit

    fun fillGeneratedPassword(
        expectedPageUrl: String,
        generatedPassword: String
    ) = Unit

    fun inspectSiteData(
        action: String,
        keyOrName: String? = null,
        unregisterServiceWorker: Boolean = false,
        onResult: (String?) -> Unit
    ) {
        onResult(null)
    }

    fun saveAsPdf(
        outputFile: File,
        onResult: (Result<File>) -> Unit
    ) {
        onResult(Result.failure(UnsupportedOperationException("PDF export not supported by backend")))
    }

    fun destroySession()
}
