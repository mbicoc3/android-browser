package com.example.feature.browser.viewmodel

import android.graphics.Bitmap
import com.example.core.common.UrlUtils
import com.example.feature.browser.model.BlockedSiteHint
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.repository.BrowserRepository
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.EngineSessionCallbacks
import com.example.feature.downloads.engine.DownloadUriHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns browser engine callback events and syncs tab/progress/history/favicon state into [BrowserUiState].
 */
internal class BrowserWebCallbackHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val repository: BrowserRepository,
    private val persistTabById: (String) -> Unit,
    private val onEmitWebCommand: (WebCommand) -> Unit = {}
) : EngineSessionCallbacks {

    private val lastRecordedHistoryUrlByTab = ConcurrentHashMap<String, String>()
    private val stalledLoadWatchdogs = ConcurrentHashMap<String, Job>()
    private val zeroProgressCountByTab = ConcurrentHashMap<String, Int>()
    private val pendingBlockedByTab = ConcurrentHashMap<String, Int>()
    private val blockedFlushLock = Any()
    private var blockedFlushJob: Job? = null

    private fun updateTab(tabId: String, transform: (BrowserTabModel) -> BrowserTabModel) {
        uiState.update { state ->
            val idx = state.tabs.indexOfFirst { it.id == tabId }
            if (idx < 0) return@update state
            val current = state.tabs[idx]
            val updated = transform(current)
            if (updated === current || updated == current) return@update state
            val mutableTabs = state.tabs.toMutableList()
            mutableTabs[idx] = updated
            state.copy(tabs = mutableTabs)
        }
    }

    fun armLoadingWatchdog(tabId: String, timeoutMs: Long = STALLED_LOAD_TIMEOUT_MS) {
        stalledLoadWatchdogs.remove(tabId)?.cancel()
        lateinit var job: Job
        job = scope.launch {
            delay(timeoutMs)
            stalledLoadWatchdogs.remove(tabId, job)
            zeroProgressCountByTab.remove(tabId)
            updateTab(tabId) { tab ->
                if (!tab.isLoading) tab else tab.copy(isLoading = false, progress = 100)
            }
        }
        stalledLoadWatchdogs[tabId] = job
    }

    fun cancelLoadingWatchdog(tabId: String) {
        stalledLoadWatchdogs.remove(tabId)?.cancel()
        zeroProgressCountByTab.remove(tabId)
    }

    fun clearTabTracking(tabId: String) {
        lastRecordedHistoryUrlByTab.remove(tabId)
        pendingBlockedByTab.remove(tabId)
        cancelLoadingWatchdog(tabId)
    }

    fun fallbackToStartPageWhenWebViewCannotGoBack(tabId: String) {
        val active = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(active.url)) return
        uiState.update { state ->
            val isTargetActive = state.activeTabId == tabId
            state.copy(
                isOmniboxFocused = if (isTargetActive) false else state.isOmniboxFocused,
                suggestions = if (isTargetActive) emptyList() else state.suggestions,
                localMatches = if (isTargetActive) emptyList() else state.localMatches,
                omniboxText = if (isTargetActive) "" else state.omniboxText,
                findInPageVisible = if (isTargetActive) false else state.findInPageVisible,
                blockedSiteHint = if (state.blockedSiteHint?.tabId == tabId) null else state.blockedSiteHint,
                tabs = state.tabs.map { tab ->
                    if (tab.id == tabId) {
                        tab.copy(
                            url = UrlUtils.START_PAGE_URL,
                            title = "Start Page",
                            isLoading = false,
                            progress = 0,
                            canGoBack = false,
                            canGoForward = true,
                            directImage = null,
                            backToWebUrl = null,
                            backToWebTitle = null,
                            backToWebCanGoBack = false,
                            backToWebCanGoForward = false,
                            forwardToWebUrl = active.url,
                            forwardToWebTitle = active.title,
                            forwardToWebCanGoForward = active.canGoForward,
                            forwardToStartPage = false,
                            isSleeping = false,
                            lastActiveAt = System.currentTimeMillis()
                        )
                    } else tab
                }
            )
        }
        cancelLoadingWatchdog(tabId)
        onEmitWebCommand(WebCommand.HibernateTab(tabId))
        persistTabById(tabId)
    }

    override fun onPageStarted(tabId: String, url: String) {
        val matchedTab = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(matchedTab.url) || UrlUtils.isStartPage(url)) return
        pendingBlockedByTab.remove(tabId)
        uiState.update { state ->
            val idx = state.tabs.indexOfFirst { it.id == tabId }
            val nextOmnibox = if (state.activeTabId == tabId && !state.isOmniboxFocused) url else state.omniboxText
            val nextBlockedHint = if (state.blockedSiteHint?.tabId == tabId) null else state.blockedSiteHint
            val nextTabs = if (idx >= 0 && !UrlUtils.isStartPage(state.tabs[idx].url)) {
                val tab = state.tabs[idx]
                val sameRestoredPage = tab.url == url
                val nextProgress = if (tab.url != url || !tab.isLoading) 8 else tab.progress.coerceAtLeast(8)
                state.tabs.toMutableList().apply {
                    this[idx] = tab.copy(
                        url = url,
                        isLoading = true,
                        progress = nextProgress,
                        blockedTrackersCount = 0,
                        directImage = null,
                        backToWebUrl = null,
                        backToWebTitle = null,
                        backToWebCanGoBack = false,
                        backToWebCanGoForward = false,
                        forwardToWebUrl = null,
                        forwardToWebTitle = null,
                        forwardToWebCanGoForward = false,
                        forwardToStartPage = if (sameRestoredPage) tab.forwardToStartPage else false,
                        isSleeping = false,
                        lastActiveAt = System.currentTimeMillis()
                    )
                }
            } else state.tabs
            state.copy(
                blockedSiteHint = nextBlockedHint,
                omniboxText = nextOmnibox,
                tabs = nextTabs
            )
        }
        zeroProgressCountByTab[tabId] = 0
        armLoadingWatchdog(tabId, STALLED_LOAD_TIMEOUT_MS)
    }

    override fun onPageFinished(
        tabId: String,
        url: String,
        title: String,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) {
        val matchedTab = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(matchedTab.url)) return
        val isRealWebPage = !UrlUtils.isStartPage(url)
        val effectiveUrl = if (isRealWebPage) url else matchedTab.url
        val effectiveTitle = title.takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }
            ?: matchedTab.title.takeIf { it.isNotBlank() }
            ?: UrlUtils.extractHost(effectiveUrl)
        uiState.update { state ->
            val idx = state.tabs.indexOfFirst { it.id == tabId }
            val nextOmnibox = if (state.activeTabId == tabId && !state.isOmniboxFocused) effectiveUrl else state.omniboxText
            val nextTabs = if (idx >= 0 && !UrlUtils.isStartPage(state.tabs[idx].url)) {
                val tab = state.tabs[idx]
                val keepForwardToStart = tab.forwardToStartPage && tab.url == effectiveUrl
                state.tabs.toMutableList().apply {
                    this[idx] = tab.copy(
                        url = effectiveUrl,
                        title = effectiveTitle,
                        isLoading = false,
                        progress = 100,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward || keepForwardToStart,
                        isSleeping = false,
                        lastActiveAt = System.currentTimeMillis()
                    )
                }
            } else state.tabs
            state.copy(omniboxText = nextOmnibox, tabs = nextTabs)
        }
        cancelLoadingWatchdog(tabId)
        persistTabById(tabId)
        if (isRealWebPage) {
            recordVisitIfNew(tabId, matchedTab.isIncognito, effectiveTitle, effectiveUrl)
        }
    }

    override fun onProgressChanged(tabId: String, progress: Int) {
        var wasLoading = false
        var prevProgress = 0
        var isNowLoading = false
        var isStart = false
        updateTab(tabId) { tab ->
            if (UrlUtils.isStartPage(tab.url)) {
                isStart = true
                tab
            } else {
                wasLoading = tab.isLoading
                prevProgress = tab.progress
                val (nextLoading, nextProgress) = com.example.core.webengine.GeckoSessionRuntimeSupport
                    .resolveNextLoadingState(
                        previousIsLoading = tab.isLoading,
                        previousProgress = tab.progress,
                        incomingProgress = progress
                    )
                isNowLoading = nextLoading
                if (nextLoading == tab.isLoading && nextProgress == tab.progress) {
                    tab
                } else {
                    tab.copy(progress = nextProgress, isLoading = nextLoading)
                }
            }
        }
        if (isStart) return
        val clamped = progress.coerceIn(0, 100)
        when {
            !isNowLoading || clamped >= 100 -> cancelLoadingWatchdog(tabId)
            clamped > 0 && (!wasLoading || clamped > prevProgress) -> {
                zeroProgressCountByTab[tabId] = 0
                armLoadingWatchdog(tabId, STALLED_LOAD_TIMEOUT_MS)
            }
            clamped == 0 && wasLoading -> {
                val zeros = zeroProgressCountByTab.merge(tabId, 1, Int::plus) ?: 1
                if (zeros >= REPEATED_ZERO_PROGRESS_THRESHOLD) {
                    armLoadingWatchdog(tabId, REPEATED_ZERO_PROGRESS_TIMEOUT_MS)
                } else if (!stalledLoadWatchdogs.containsKey(tabId)) {
                    armLoadingWatchdog(tabId, STALLED_LOAD_TIMEOUT_MS)
                }
            }
            isNowLoading && !stalledLoadWatchdogs.containsKey(tabId) -> {
                armLoadingWatchdog(tabId, STALLED_LOAD_TIMEOUT_MS)
            }
        }
    }

    override fun onTitleReceived(tabId: String, title: String) {
        val existing = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(existing.url) || existing.title == title) return
        updateTab(tabId) {
            if (UrlUtils.isStartPage(it.url) || it.title == title) it else it.copy(title = title)
        }
        persistTabById(tabId)
    }

    override fun onTrackerBlocked(tabId: String) = onTrackerBlockedBatch(tabId, 1)

    override fun onTrackerBlockedBatch(tabId: String, count: Int) {
        if (count <= 0) return
        pendingBlockedByTab.merge(tabId, count, Int::plus)
        scheduleBlockedFlush()
    }

    private fun scheduleBlockedFlush() {
        synchronized(blockedFlushLock) {
            if (blockedFlushJob?.isActive == true) return
            blockedFlushJob = scope.launch {
                delay(TRACKER_BLOCK_FLUSH_DELAY_MS)
                flushPendingBlockedTrackers()
            }
        }
    }

    internal fun flushPendingBlockedTrackers() {
        val snapshot = HashMap<String, Int>(pendingBlockedByTab.size.coerceAtLeast(1))
        val keys = pendingBlockedByTab.keys.toList()
        for (key in keys) {
            val delta = pendingBlockedByTab.remove(key) ?: continue
            if (delta > 0) snapshot[key] = delta
        }
        synchronized(blockedFlushLock) {
            blockedFlushJob = null
        }
        if (snapshot.isNotEmpty()) {
            uiState.update { state ->
                var changed = false
                val mutableTabs = state.tabs.toMutableList()
                for (i in mutableTabs.indices) {
                    val tab = mutableTabs[i]
                    val delta = snapshot[tab.id] ?: continue
                    if (UrlUtils.isStartPage(tab.url)) continue
                    mutableTabs[i] = tab.copy(blockedTrackersCount = tab.blockedTrackersCount + delta)
                    changed = true
                }
                if (!changed) state else state.copy(tabs = mutableTabs)
            }
        }
        if (pendingBlockedByTab.isNotEmpty()) {
            scheduleBlockedFlush()
        }
    }

    override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) =
        updateTab(tabId) { tab ->
            if (UrlUtils.isStartPage(tab.url) || tab.directImage == imageInfo) tab
            else tab.copy(directImage = imageInfo)
        }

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
        val isPrivate = uiState.value.activeTab?.isIncognito == true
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
        cancelLoadingWatchdog(tabId)
        updateTab(tabId) { tab ->
            if (!tab.isLoading) tab else tab.copy(isLoading = false, progress = 100)
        }
    }

    override fun onDownloadStatusMessage(tabId: String, message: String) {
        if (message.isNotBlank()) {
            uiState.update { it.copy(statusBanner = message) }
        }
    }

    override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) {
        if (tabId == uiState.value.activeTabId) {
            val nextIndex = if (numberOfMatches > 0) activeMatchOrdinal + 1 else 0
            uiState.update { state ->
                if (state.findMatchIndex == nextIndex && state.findTotalMatches == numberOfMatches) {
                    state
                } else {
                    state.copy(
                        findMatchIndex = nextIndex,
                        findTotalMatches = numberOfMatches
                    )
                }
            }
        }
    }

    override fun onPageFaviconBitmap(tabId: String, pageUrl: String, bitmap: Bitmap) {
        if (UrlUtils.isStartPage(pageUrl)) return
        scope.launch {
            repository.onLiveFaviconBitmap(pageUrl, bitmap)
        }
    }

    override fun onPageFaviconUrls(tabId: String, pageUrl: String, iconUrls: List<String>) {
        if (UrlUtils.isStartPage(pageUrl) || iconUrls.isEmpty()) return
        scope.launch {
            repository.onLiveFaviconUrls(pageUrl, iconUrls)
        }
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
        val matchedTab = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(matchedTab.url)) return
        val nextTitle = pageTitle?.takeIf { it.isNotBlank() }
        var didUrlChange = false
        var isIncognitoTab = matchedTab.isIncognito
        uiState.update { state ->
            val idx = state.tabs.indexOfFirst { it.id == tabId }
            if (idx < 0) return@update state
            val tab = state.tabs[idx]
            if (UrlUtils.isStartPage(tab.url)) return@update state
            val tabUrlChanged = tab.url != url
            didUrlChange = tabUrlChanged
            isIncognitoTab = tab.isIncognito
            val nextOmnibox = if (state.activeTabId == tabId && !state.isOmniboxFocused) {
                url
            } else state.omniboxText
            val resolvedTitle = if (tabUrlChanged) {
                nextTitle ?: UrlUtils.extractHost(url)
            } else {
                nextTitle ?: tab.title
            }
            val resolvedForward = canGoForward || (tab.forwardToStartPage && tab.url == url)
            val resolvedDirectImage = if (tabUrlChanged) null else tab.directImage
            val resolvedBackToWebUrl = if (tabUrlChanged) null else tab.backToWebUrl
            val resolvedBackToWebTitle = if (tabUrlChanged) null else tab.backToWebTitle
            val resolvedForwardToWebUrl = if (tabUrlChanged) null else tab.forwardToWebUrl
            val resolvedForwardToStartPage = if (tabUrlChanged) false else tab.forwardToStartPage
            val tabChanged = tabUrlChanged ||
                tab.title != resolvedTitle ||
                tab.canGoBack != canGoBack ||
                tab.canGoForward != resolvedForward ||
                tab.directImage != resolvedDirectImage ||
                tab.backToWebUrl != resolvedBackToWebUrl ||
                tab.backToWebTitle != resolvedBackToWebTitle ||
                tab.forwardToWebUrl != resolvedForwardToWebUrl ||
                tab.forwardToStartPage != resolvedForwardToStartPage ||
                tab.isSleeping
            if (!tabChanged && nextOmnibox == state.omniboxText) {
                return@update state
            }
            val nextTabs = if (tabChanged) {
                state.tabs.toMutableList().apply {
                    this[idx] = tab.copy(
                        url = url,
                        title = resolvedTitle,
                        canGoBack = canGoBack,
                        canGoForward = resolvedForward,
                        directImage = resolvedDirectImage,
                        backToWebUrl = resolvedBackToWebUrl,
                        backToWebTitle = resolvedBackToWebTitle,
                        forwardToWebUrl = resolvedForwardToWebUrl,
                        forwardToStartPage = resolvedForwardToStartPage,
                        isSleeping = false,
                        lastActiveAt = System.currentTimeMillis()
                    )
                }
            } else state.tabs
            state.copy(omniboxText = nextOmnibox, tabs = nextTabs)
        }
        if (didUrlChange) {
            persistTabById(tabId)
            if (!isReload) {
                recordVisitIfNew(
                    tabId = tabId,
                    isIncognito = isIncognitoTab,
                    title = nextTitle ?: UrlUtils.extractHost(url),
                    url = url
                )
            }
        }
    }

    override fun onMainFrameNetworkError(
        tabId: String,
        url: String,
        errorCode: Int,
        description: String
    ) {
        val isHttpUrl = url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
        if (!isHttpUrl || UrlUtils.isStartPage(url)) return
        val matchedTab = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(matchedTab.url)) return

        val nextHint = BlockedSiteHint(
            tabId = tabId,
            url = url,
            errorCode = errorCode,
            description = description
        )
        uiState.update { state ->
            if (state.blockedSiteHint == nextHint) state else state.copy(blockedSiteHint = nextHint)
        }
    }

    private fun recordVisitIfNew(
        tabId: String,
        isIncognito: Boolean,
        title: String,
        url: String
    ) {
        if (UrlUtils.isStartPage(url)) return
        if (lastRecordedHistoryUrlByTab[tabId] == url) return
        lastRecordedHistoryUrlByTab[tabId] = url
        scope.launch {
            repository.recordHistoryIfAllowed(title, url, isIncognito)
        }
    }

    companion object {
        internal const val STALLED_LOAD_TIMEOUT_MS = 10_000L
        internal const val REPEATED_ZERO_PROGRESS_TIMEOUT_MS = 1_500L
        internal const val REPEATED_ZERO_PROGRESS_THRESHOLD = 2
        internal const val TRACKER_BLOCK_FLUSH_DELAY_MS = 250L
    }
}
