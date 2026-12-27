package com.example.core.webengine

import android.content.Context
import android.graphics.Bitmap
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.tabs.preview.TabPreviewStore

/**
 * Callback decorator and default session factory extracted from [OrbitSessionPool] to keep
 * session-pool management concise and modular.
 */
internal object OrbitSessionPoolCallbacks {

    fun defaultGeckoSessionFactory(
        context: Context,
        tab: BrowserTabModel,
        preferencesProvider: () -> BrowserPreferences,
        contentBlocker: ContentBlockerEngine,
        callbacks: EngineSessionCallbacks,
        passwordCoordinator: BrowserPasswordCoordinator?,
        contextMenuProvider: () -> ((WebContextMenuTarget) -> Unit)?,
        chromeHandlersProvider: () -> EngineChromeUiHandlers?,
        downloadInterceptProvider: () -> ((EngineDownloadRequest) -> Unit)?,
        onScrollPositionChanged: (Int) -> Unit
    ): WebEngineSession = GeckoWebEngineSession(
        context = context,
        tabId = tab.id,
        isIncognito = tab.isIncognito,
        sandboxProfileName = if (tab.isIncognito) null else tab.sandboxProfileName,
        initialDesktopMode = tab.isDesktopMode,
        preferencesProvider = preferencesProvider,
        contentBlocker = contentBlocker,
        callbacks = callbacks,
        passwordCoordinator = passwordCoordinator,
        contextMenuProvider = contextMenuProvider,
        chromeHandlersProvider = chromeHandlersProvider,
        downloadInterceptProvider = downloadInterceptProvider,
        onScrollPositionChanged = onScrollPositionChanged
    )

    fun createDetachedMiniSession(
        context: Context,
        sessionId: String,
        isIncognito: Boolean,
        preferencesProvider: () -> BrowserPreferences,
        contentBlocker: ContentBlockerEngine,
        callbacks: EngineSessionCallbacks,
        passwordCoordinator: BrowserPasswordCoordinator?,
        contextMenuProvider: () -> ((WebContextMenuTarget) -> Unit)?,
        chromeHandlersProvider: () -> EngineChromeUiHandlers?,
        downloadInterceptProvider: () -> ((EngineDownloadRequest) -> Unit)?
    ): WebEngineSession = GeckoWebEngineSession(
        context = context,
        tabId = sessionId,
        isIncognito = isIncognito,
        sandboxProfileName = null,
        initialDesktopMode = false,
        preferencesProvider = preferencesProvider,
        contentBlocker = contentBlocker,
        callbacks = callbacks,
        passwordCoordinator = passwordCoordinator,
        contextMenuProvider = contextMenuProvider,
        chromeHandlersProvider = chromeHandlersProvider,
        downloadInterceptProvider = downloadInterceptProvider
    )

    fun createPoolAwareCallbacks(
        callbacks: EngineSessionCallbacks,
        previewStore: TabPreviewStore,
        cancelPendingCapture: (tabId: String) -> Unit,
        scheduleVisualPreviewCapture: (tabId: String, delayMs: Long, force: Boolean, minIntervalMs: Long, expectedUrl: String?) -> Unit
    ): EngineSessionCallbacks = object : EngineSessionCallbacks {
        override fun onPageStarted(tabId: String, url: String) {
            cancelPendingCapture(tabId)
            previewStore.invalidateIfUrlChanged(tabId, url)
            callbacks.onPageStarted(tabId, url)
        }

        override fun onPageFinished(
            tabId: String,
            url: String,
            title: String,
            canGoBack: Boolean,
            canGoForward: Boolean
        ) {
            callbacks.onPageFinished(tabId, url, title, canGoBack, canGoForward)
            scheduleVisualPreviewCapture(tabId, 800L, false, 2_500L, url)
        }

        override fun onProgressChanged(tabId: String, progress: Int) =
            callbacks.onProgressChanged(tabId, progress)

        override fun onTitleReceived(tabId: String, title: String) =
            callbacks.onTitleReceived(tabId, title)

        override fun onTrackerBlocked(tabId: String) =
            callbacks.onTrackerBlocked(tabId)

        override fun onTrackerBlockedBatch(tabId: String, count: Int) =
            callbacks.onTrackerBlockedBatch(tabId, count)

        override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) =
            callbacks.onDirectImageDetected(tabId, imageInfo)

        override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) =
            callbacks.onDownloadRequested(url, contentDisposition, mimeType)

        override fun onDownloadRequested(request: EngineDownloadRequest) =
            callbacks.onDownloadRequested(request)

        override fun onDownloadStartedClearLoading(tabId: String) =
            callbacks.onDownloadStartedClearLoading(tabId)

        override fun onDownloadStatusMessage(tabId: String, message: String) =
            callbacks.onDownloadStatusMessage(tabId, message)

        override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) =
            callbacks.onFindMatchesUpdated(tabId, activeMatchOrdinal, numberOfMatches)

        override fun onPageFaviconBitmap(tabId: String, pageUrl: String, bitmap: Bitmap) =
            callbacks.onPageFaviconBitmap(tabId, pageUrl, bitmap)

        override fun onPageFaviconUrls(tabId: String, pageUrl: String, iconUrls: List<String>) =
            callbacks.onPageFaviconUrls(tabId, pageUrl, iconUrls)

        override fun onUrlHistoryUpdated(
            tabId: String,
            url: String,
            canGoBack: Boolean,
            canGoForward: Boolean,
            isReload: Boolean,
            pageTitle: String?
        ) {
            cancelPendingCapture(tabId)
            previewStore.invalidateIfUrlChanged(tabId, url)
            callbacks.onUrlHistoryUpdated(tabId, url, canGoBack, canGoForward, isReload, pageTitle)
            scheduleVisualPreviewCapture(tabId, 1_200L, false, 4_000L, url)
        }

        override fun onVisualStateReady(tabId: String, url: String?) {
            scheduleVisualPreviewCapture(tabId, 900L, false, 3_000L, url)
        }

        override fun onMainFrameNetworkError(
            tabId: String,
            url: String,
            errorCode: Int,
            description: String
        ) {
            callbacks.onMainFrameNetworkError(tabId, url, errorCode, description)
        }
    }
}
