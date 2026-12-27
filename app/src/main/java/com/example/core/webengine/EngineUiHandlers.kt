package com.example.core.webengine

import android.graphics.Bitmap
import com.example.feature.browser.model.DirectImageInfo

data class EngineDownloadRequest(
    val url: String,
    val contentDisposition: String? = null,
    val mimeType: String? = null,
    val suggestedFileName: String? = null,
    val stagedFilePath: String? = null,
    val contentLength: Long = -1L,
    val userAgent: String? = null,
    val refererUrl: String? = null,
    val cookieHeader: String? = null
)

data class SitePermissionPromptRequest(
    val tabId: String,
    val url: String,
    val permissions: List<SitePermissionType>,
    val isIncognito: Boolean,
    val onAllow: (remember: Boolean) -> Unit,
    val onBlock: (remember: Boolean) -> Unit
)

data class AndroidPermissionPromptRequest(
    val tabId: String,
    val permissions: List<String>,
    val onResult: (granted: Boolean) -> Unit
)

data class EngineChromeUiHandlers(
    val onShowFileChooser: ((EngineFileChooserRequest) -> Boolean)? = null,
    val onFullscreenChanged: ((Boolean) -> Unit)? = null,
    val onJsDialog: ((EngineJsDialogRequest) -> Unit)? = null,
    val onWebPrompt: ((EngineWebPromptRequest) -> Unit)? = null,
    val onSitePermissionPrompt: ((SitePermissionPromptRequest) -> Unit)? = null,
    val onAndroidPermissionsPrompt: ((AndroidPermissionPromptRequest) -> Unit)? = null,
    val onOpenPopupUrl: ((String) -> Unit)? = null,
    val onOpenPopupSession: ((String) -> org.mozilla.geckoview.GeckoSession?)? = null,
    val onCloseTabRequested: (() -> Unit)? = null,
    val onCloseSpecificTabRequested: ((tabId: String) -> Unit)? = null,
    val onInstallExtensionFromUrl: ((String) -> Unit)? = null
)

interface EngineSessionCallbacks {
    fun onPageStarted(tabId: String, url: String)
    fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean)
    fun onProgressChanged(tabId: String, progress: Int)
    fun onTitleReceived(tabId: String, title: String)
    fun onTrackerBlocked(tabId: String)
    fun onTrackerBlockedBatch(tabId: String, count: Int) {
        if (count > 0) repeat(count) { onTrackerBlocked(tabId) }
    }
    fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?)
    fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?)
    fun onDownloadRequested(request: EngineDownloadRequest) =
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
