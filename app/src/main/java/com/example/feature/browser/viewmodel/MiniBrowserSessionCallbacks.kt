package com.example.feature.browser.viewmodel

import android.graphics.Bitmap
import com.example.core.common.UrlUtils
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.EngineSessionCallbacks
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.downloads.engine.DownloadUriHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Isolated [EngineSessionCallbacks] implementation for the single-engine Mini Browser session.
 * Keeps [BrowserMiniBrowserHandler] modular and well under 550 lines.
 */
internal fun createMiniBrowserSessionCallbacks(
    scope: CoroutineScope,
    uiState: MutableStateFlow<BrowserUiState>,
    repository: BrowserRepository,
    armWatchdog: () -> Unit,
    cancelWatchdog: () -> Unit,
    refreshBookmarkState: (String) -> Unit,
    recordVisitIfNew: (isIncognito: Boolean, title: String, url: String) -> Unit,
    syncActiveTabSnapshot: () -> Unit
): EngineSessionCallbacks = object : EngineSessionCallbacks {
    override fun onPageStarted(tabId: String, url: String) {
        if (UrlUtils.isStartPage(url)) return
        uiState.update { state ->
            val cur = state.miniBrowser
            if (!cur.hasActiveSession) return@update state
            val nextProgress = if (cur.url != url || !cur.isLoading) 10 else cur.progress.coerceAtLeast(10)
            state.copy(
                miniBrowser = cur.copy(
                    url = url,
                    isLoading = true,
                    progress = nextProgress
                )
            )
        }
        syncActiveTabSnapshot()
        armWatchdog()
    }

    override fun onPageFinished(
        tabId: String,
        url: String,
        title: String,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) {
        cancelWatchdog()
        val isRealWeb = !UrlUtils.isStartPage(url)
        val current = uiState.value.miniBrowser
        val effectiveUrl = if (isRealWeb) url else current.url
        val effectiveTitle = title.takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }
            ?: current.title.takeIf { it.isNotBlank() && it != "Mini Browser" }
            ?: UrlUtils.extractHost(effectiveUrl).ifBlank { "Mini Browser" }
        uiState.update { state ->
            if (!state.miniBrowser.hasActiveSession) return@update state
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    url = effectiveUrl,
                    title = effectiveTitle,
                    isLoading = false,
                    progress = 100,
                    canGoBack = canGoBack,
                    canGoForward = canGoForward
                )
            )
        }
        syncActiveTabSnapshot()
        if (isRealWeb) {
            refreshBookmarkState(effectiveUrl)
            recordVisitIfNew(current.isIncognito, effectiveTitle, effectiveUrl)
        }
    }

    override fun onProgressChanged(tabId: String, progress: Int) {
        var shouldCancel = false
        var shouldRearm = false
        uiState.update { state ->
            val cur = state.miniBrowser
            if (!cur.hasActiveSession) return@update state
            val (nextLoading, nextProgress) = GeckoSessionRuntimeSupport.resolveNextLoadingState(
                previousIsLoading = cur.isLoading,
                previousProgress = cur.progress,
                incomingProgress = progress
            )
            if (!nextLoading || progress >= 100) shouldCancel = true
            else if (progress > 0 && (!cur.isLoading || progress > cur.progress)) shouldRearm = true
            state.copy(miniBrowser = cur.copy(progress = nextProgress, isLoading = nextLoading))
        }
        if (shouldCancel) cancelWatchdog() else if (shouldRearm) armWatchdog()
    }

    override fun onTitleReceived(tabId: String, title: String) {
        if (title.isBlank() || UrlUtils.isStartPage(title)) return
        uiState.update { state ->
            val cur = state.miniBrowser
            if (!cur.hasActiveSession || cur.title == title) return@update state
            state.copy(miniBrowser = cur.copy(title = title))
        }
        syncActiveTabSnapshot()
    }

    override fun onTrackerBlocked(tabId: String) = Unit

    override fun onTrackerBlockedBatch(tabId: String, count: Int) = Unit

    override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) = Unit

    override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) {
        onDownloadRequested(
            EngineDownloadRequest(
                url = url,
                contentDisposition = contentDisposition,
                mimeType = mimeType,
                suggestedFileName = DownloadUriHelper.safeGuessFileName(url, contentDisposition, mimeType)
            )
        )
    }

    override fun onDownloadRequested(request: EngineDownloadRequest) {
        val guessedName = DownloadUriHelper.safeGuessFileName(
            url = request.url,
            contentDisposition = request.contentDisposition,
            mimeType = request.mimeType,
            preferredName = request.suggestedFileName
        )
        val isPrivate = uiState.value.miniBrowser.isIncognito
        scope.launch {
            repository.enqueueDownload(
                url = request.url,
                fileName = guessedName,
                mimeType = request.mimeType,
                isPrivateTab = isPrivate,
                stagedFilePath = request.stagedFilePath,
                userAgent = request.userAgent,
                refererUrl = request.refererUrl,
                cookieHeader = request.cookieHeader
            )
            uiState.update { it.copy(statusBanner = "Download queued: $guessedName") }
        }
    }

    override fun onDownloadStartedClearLoading(tabId: String) {
        cancelWatchdog()
        uiState.update { state ->
            val cur = state.miniBrowser
            if (!cur.isLoading) state
            else state.copy(miniBrowser = cur.copy(isLoading = false, progress = 100))
        }
    }

    override fun onDownloadStatusMessage(tabId: String, message: String) {
        if (message.isNotBlank()) {
            uiState.update { it.copy(statusBanner = message) }
        }
    }

    override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) {
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    findMatchIndex = if (numberOfMatches > 0) activeMatchOrdinal + 1 else 0,
                    findTotalMatches = numberOfMatches
                )
            )
        }
    }

    override fun onPageFaviconBitmap(tabId: String, pageUrl: String, bitmap: Bitmap) {
        if (UrlUtils.isStartPage(pageUrl)) return
        scope.launch { repository.onLiveFaviconBitmap(pageUrl, bitmap) }
    }

    override fun onPageFaviconUrls(tabId: String, pageUrl: String, iconUrls: List<String>) {
        if (UrlUtils.isStartPage(pageUrl) || iconUrls.isEmpty()) return
        scope.launch { repository.onLiveFaviconUrls(pageUrl, iconUrls) }
    }

    override fun onUrlHistoryUpdated(
        tabId: String,
        url: String,
        canGoBack: Boolean,
        canGoForward: Boolean,
        isReload: Boolean,
        pageTitle: String?
    ) {
        if (UrlUtils.isStartPage(url)) return
        val current = uiState.value.miniBrowser
        if (!current.hasActiveSession) return
        val urlChanged = current.url != url
        val nextTitle = pageTitle?.takeIf { it.isNotBlank() }
        uiState.update { state ->
            val cur = state.miniBrowser
            if (!cur.hasActiveSession) return@update state
            state.copy(
                miniBrowser = cur.copy(
                    url = url,
                    title = if (urlChanged) {
                        nextTitle ?: UrlUtils.extractHost(url)
                    } else {
                        nextTitle ?: cur.title
                    },
                    canGoBack = canGoBack,
                    canGoForward = canGoForward
                )
            )
        }
        syncActiveTabSnapshot()
        if (urlChanged && !isReload) {
            recordVisitIfNew(current.isIncognito, nextTitle ?: UrlUtils.extractHost(url), url)
        }
    }

    override fun onMainFrameNetworkError(
        tabId: String,
        url: String,
        errorCode: Int,
        description: String
    ) {
        cancelWatchdog()
        uiState.update { state ->
            val cur = state.miniBrowser
            if (!cur.hasActiveSession) return@update state
            val host = UrlUtils.extractHost(url).ifBlank { url }
            state.copy(
                miniBrowser = cur.copy(isLoading = false, progress = 100),
                statusBanner = "Unable to load $host (error $errorCode)"
            )
        }
    }
}
