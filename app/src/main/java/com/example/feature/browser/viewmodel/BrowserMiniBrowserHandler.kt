package com.example.feature.browser.viewmodel

import android.graphics.Bitmap
import com.example.core.common.UrlUtils
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.EngineSessionCallbacks
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.MiniWebCommand
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.downloads.engine.DownloadUriHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * Modular state & engine-callback coordinator for the multitasking Mini-Browser bottom sheet.
 * Runs cleanly alongside main tabs without mutating [BrowserUiState.tabs].
 */
internal class BrowserMiniBrowserHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val repository: BrowserRepository,
    private val onLoadUrlInActiveMainTab: (String) -> Unit,
    private val onOpenInNewMainTab: (url: String, isIncognito: Boolean) -> Unit
) {
    private val _miniCommands = MutableSharedFlow<MiniWebCommand>(extraBufferCapacity = 16)
    val miniCommands: SharedFlow<MiniWebCommand> = _miniCommands.asSharedFlow()

    private val pendingLoadUrl = AtomicReference<String?>(null)

    @Volatile
    private var lastRecordedMiniHistoryUrl: String? = null

    val sessionCallbacks: EngineSessionCallbacks = object : EngineSessionCallbacks {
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
        }

        override fun onPageFinished(
            tabId: String,
            url: String,
            title: String,
            canGoBack: Boolean,
            canGoForward: Boolean
        ) {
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
            if (isRealWeb) {
                recordVisitIfNew(current.isIncognito, effectiveTitle, effectiveUrl)
            }
        }

        override fun onProgressChanged(tabId: String, progress: Int) {
            uiState.update { state ->
                val cur = state.miniBrowser
                if (!cur.hasActiveSession) return@update state
                state.copy(
                    miniBrowser = cur.copy(
                        progress = progress,
                        isLoading = progress in 1..99
                    )
                )
            }
        }

        override fun onTitleReceived(tabId: String, title: String) {
            if (title.isBlank() || UrlUtils.isStartPage(title)) return
            uiState.update { state ->
                val cur = state.miniBrowser
                if (!cur.hasActiveSession || cur.title == title) return@update state
                state.copy(miniBrowser = cur.copy(title = title))
            }
        }

        override fun onTrackerBlocked(tabId: String) = Unit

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

        override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) = Unit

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

    fun openSheet(initialUrl: String? = null, isIncognitoOverride: Boolean? = null) {
        val cleanUrl = initialUrl?.trim()?.takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }
        if (cleanUrl != null) {
            val resolvedIncognito = isIncognitoOverride
                ?: uiState.value.miniBrowser.takeIf { it.hasActiveSession }?.isIncognito
                ?: (uiState.value.activeTab?.isIncognito == true)
            pendingLoadUrl.set(cleanUrl)
            uiState.update { state ->
                state.copy(
                    miniBrowser = state.miniBrowser.copy(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        url = cleanUrl,
                        title = UrlUtils.extractHost(cleanUrl),
                        isIncognito = resolvedIncognito,
                        isLoading = true,
                        progress = 12
                    )
                )
            }
            _miniCommands.tryEmit(MiniWebCommand.LoadUrl(cleanUrl))
        } else {
            val current = uiState.value.miniBrowser
            if (current.hasActiveSession && !UrlUtils.isStartPage(current.url)) {
                uiState.update { state ->
                    state.copy(miniBrowser = state.miniBrowser.copy(isSheetVisible = true))
                }
            } else {
                val defaultIncognito = isIncognitoOverride ?: (uiState.value.activeTab?.isIncognito == true)
                uiState.update { state ->
                    state.copy(
                        miniBrowser = MiniBrowserUiState(
                            isSheetVisible = true,
                            hasActiveSession = false,
                            isIncognito = defaultIncognito,
                            isExpandedHeight = state.miniBrowser.isExpandedHeight
                        )
                    )
                }
            }
        }
    }

    fun minimizeSheet() {
        uiState.update { state ->
            if (!state.miniBrowser.isSheetVisible) state
            else state.copy(miniBrowser = state.miniBrowser.copy(isSheetVisible = false))
        }
    }

    fun closeAndDestroy() {
        pendingLoadUrl.set(null)
        lastRecordedMiniHistoryUrl = null
        uiState.update { state ->
            state.copy(miniBrowser = MiniBrowserUiState())
        }
        _miniCommands.tryEmit(MiniWebCommand.Destroy)
    }

    fun resetToStartWorkspace() {
        pendingLoadUrl.set(null)
        lastRecordedMiniHistoryUrl = null
        uiState.update { state ->
            state.copy(
                miniBrowser = MiniBrowserUiState(
                    isSheetVisible = true,
                    hasActiveSession = false,
                    isIncognito = state.miniBrowser.isIncognito,
                    isExpandedHeight = state.miniBrowser.isExpandedHeight
                )
            )
        }
        _miniCommands.tryEmit(MiniWebCommand.Destroy)
    }

    fun toggleExpandedHeight() {
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isExpandedHeight = !state.miniBrowser.isExpandedHeight
                )
            )
        }
    }

    fun setIncognito(enabled: Boolean) {
        val current = uiState.value.miniBrowser
        if (current.isIncognito == enabled) return
        if (current.hasActiveSession) {
            _miniCommands.tryEmit(MiniWebCommand.Destroy)
            pendingLoadUrl.set(current.url.takeIf { !UrlUtils.isStartPage(it) })
        }
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isIncognito = enabled,
                    canGoBack = false,
                    canGoForward = false
                )
            )
        }
        val targetUrl = current.url.takeIf { current.hasActiveSession && !UrlUtils.isStartPage(it) }
        if (targetUrl != null) {
            _miniCommands.tryEmit(MiniWebCommand.LoadUrl(targetUrl))
        }
    }

    fun submitOmnibox(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return
        val resolved = UrlUtils.resolveInputToUrl(trimmed, uiState.value.preferences.searchEngine)
        if (UrlUtils.isStartPage(resolved)) {
            resetToStartWorkspace()
        } else {
            loadUrl(resolved)
        }
    }

    fun loadUrl(url: String) {
        val clean = url.trim()
        if (clean.isBlank() || UrlUtils.isStartPage(clean)) return
        pendingLoadUrl.set(clean)
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isSheetVisible = true,
                    hasActiveSession = true,
                    url = clean,
                    title = UrlUtils.extractHost(clean),
                    isLoading = true,
                    progress = 12
                )
            )
        }
        _miniCommands.tryEmit(MiniWebCommand.LoadUrl(clean))
    }

    fun reloadOrStop() {
        val cur = uiState.value.miniBrowser
        if (!cur.hasActiveSession) return
        if (cur.isLoading) {
            uiState.update { it.copy(miniBrowser = it.miniBrowser.copy(isLoading = false, progress = 100)) }
            _miniCommands.tryEmit(MiniWebCommand.StopLoading)
        } else {
            uiState.update { it.copy(miniBrowser = it.miniBrowser.copy(isLoading = true, progress = 10)) }
            _miniCommands.tryEmit(MiniWebCommand.Reload)
        }
    }

    fun goBack() {
        val cur = uiState.value.miniBrowser
        if (!cur.hasActiveSession) return
        if (cur.canGoBack) {
            _miniCommands.tryEmit(MiniWebCommand.GoBack)
        } else {
            resetToStartWorkspace()
        }
    }

    fun goForward() {
        if (uiState.value.miniBrowser.canGoForward) {
            _miniCommands.tryEmit(MiniWebCommand.GoForward)
        }
    }

    fun loadTabIntoMini(tabId: String) {
        val tab = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(tab.url)) return
        loadUrl(tab.url)
    }

    fun pullActiveMainTabToMini() {
        val activeUrl = uiState.value.activeTab?.url ?: return
        if (UrlUtils.isStartPage(activeUrl)) return
        loadUrl(activeUrl)
    }

    fun swapWithActiveMainTab() {
        val activeTab = uiState.value.activeTab ?: return
        val mainUrl = activeTab.url.takeIf { !UrlUtils.isStartPage(it) }
        val mini = uiState.value.miniBrowser
        val miniUrl = mini.url.takeIf { mini.hasActiveSession && !UrlUtils.isStartPage(it) }

        when {
            mainUrl != null && miniUrl != null -> {
                onLoadUrlInActiveMainTab(miniUrl)
                loadUrl(mainUrl)
            }
            miniUrl != null -> {
                onLoadUrlInActiveMainTab(miniUrl)
                resetToStartWorkspace()
            }
            mainUrl != null -> {
                loadUrl(mainUrl)
                onLoadUrlInActiveMainTab(UrlUtils.START_PAGE_URL)
            }
        }
    }

    fun promoteMiniToMainTab() {
        val mini = uiState.value.miniBrowser
        val miniUrl = mini.url.takeIf { mini.hasActiveSession && !UrlUtils.isStartPage(it) } ?: return
        val isPrivate = mini.isIncognito
        closeAndDestroy()
        onOpenInNewMainTab(miniUrl, isPrivate)
    }

    fun consumePendingLoad(): String? = pendingLoadUrl.getAndSet(null)

    fun clearPendingLoad(expectedUrl: String) {
        pendingLoadUrl.compareAndSet(expectedUrl, null)
    }

    private fun recordVisitIfNew(isIncognito: Boolean, title: String, url: String) {
        if (isIncognito || UrlUtils.isStartPage(url)) return
        if (lastRecordedMiniHistoryUrl == url) return
        lastRecordedMiniHistoryUrl = url
        scope.launch {
            repository.recordHistoryIfAllowed(title, url, false)
        }
    }
}
