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

enum class EngineFileCaptureMode {
    NONE,
    ANY,
    USER,
    ENVIRONMENT
}

data class EngineFileChooserRequest(
    val allowMultiple: Boolean,
    val acceptTypes: List<String>,
    val captureEnabled: Boolean,
    val onResult: (Array<Uri>?) -> Unit,
    val captureMode: EngineFileCaptureMode = if (captureEnabled) {
        EngineFileCaptureMode.ANY
    } else {
        EngineFileCaptureMode.NONE
    },
    val isDirectory: Boolean = false
)

data class EngineChoiceOption(
    val id: String,
    val label: String,
    val selected: Boolean = false,
    val disabled: Boolean = false,
    val separator: Boolean = false,
    val isGroupHeader: Boolean = false,
    val isIndented: Boolean = false
)

enum class EngineDateTimeMode { DATE, TIME, DATETIME_LOCAL, MONTH, WEEK }

enum class EngineConfirmActionKind {
    REPOST,
    BEFORE_UNLOAD,
    POPUP,
    FOLDER_UPLOAD,
    SLOW_SCRIPT,
    REDIRECT
}

sealed interface EngineWebPromptRequest {
    val tabId: String
    val url: String

    data class Choice(
        override val tabId: String,
        override val url: String,
        val title: String,
        val isMultiple: Boolean,
        val items: List<EngineChoiceOption>,
        val onConfirm: (List<String>) -> Unit,
        val onCancel: () -> Unit
    ) : EngineWebPromptRequest

    data class DateTime(
        override val tabId: String,
        override val url: String,
        val title: String,
        val mode: EngineDateTimeMode,
        val defaultValue: String,
        val minValue: String,
        val maxValue: String,
        val onConfirm: (String) -> Unit,
        val onCancel: () -> Unit
    ) : EngineWebPromptRequest

    data class Color(
        override val tabId: String,
        override val url: String,
        val title: String,
        val defaultValue: String,
        val predefinedValues: List<String>,
        val onConfirm: (String) -> Unit,
        val onCancel: () -> Unit
    ) : EngineWebPromptRequest

    data class Auth(
        override val tabId: String,
        override val url: String,
        val message: String,
        val defaultUsername: String,
        val onlyPassword: Boolean,
        val previousFailed: Boolean,
        val isProxy: Boolean,
        val onConfirm: (username: String?, password: String) -> Unit,
        val onCancel: () -> Unit
    ) : EngineWebPromptRequest

    data class ConfirmAction(
        override val tabId: String,
        override val url: String,
        val kind: EngineConfirmActionKind,
        val targetUrl: String = "",
        val onConfirm: () -> Unit,
        val onCancel: () -> Unit
    ) : EngineWebPromptRequest
}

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
    fun reloadBypassingCache() = reload()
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

    fun detectPageMedia(onResult: (String?) -> Unit): () -> Unit {
        onResult(null)
        return {}
    }

    fun extractReaderArticle(onResult: (String?) -> Unit): () -> Unit {
        onResult(null)
        return {}
    }

    fun saveAsPdf(
        outputFile: File,
        onResult: (Result<File>) -> Unit
    ) {
        onResult(Result.failure(UnsupportedOperationException("PDF export not supported by backend")))
    }

    fun destroySession()
}
