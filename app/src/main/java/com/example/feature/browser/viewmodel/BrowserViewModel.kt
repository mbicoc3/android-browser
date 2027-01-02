package com.example.feature.browser.viewmodel

import android.graphics.Bitmap
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.network.OrbitSiteUnblockManager
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.EngineSessionCallbacks
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.MiniBrowserHeightMode
import com.example.feature.browser.model.MiniWebCommand
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.sandbox.model.SandboxModel
import com.example.feature.sandbox.repository.SandboxRepository
import com.example.feature.snapshots.model.SessionSnapshotModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class BrowserViewModel(
    private val repository: BrowserRepository,
    private val sandboxRepository: SandboxRepository? = null,
    siteUnblockManager: OrbitSiteUnblockManager? = null
) : ViewModel(), EngineSessionCallbacks {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _hasPreferencesLoaded = MutableStateFlow(false)
    val hasPreferencesLoaded: StateFlow<Boolean> = _hasPreferencesLoaded.asStateFlow()

    private val _webCommands = MutableSharedFlow<WebCommand>(extraBufferCapacity = 32)
    val webCommands: SharedFlow<WebCommand> = _webCommands.asSharedFlow()

    private val pendingLoadUrls = ConcurrentHashMap<String, String>()
    private val discardSavedStateTabs = ConcurrentHashMap.newKeySet<String>()
    private val historyTracker = BrowserTabHistoryTracker()

    private val callbackHandler = BrowserWebCallbackHandler(
        scope = viewModelScope,
        uiState = _uiState,
        repository = repository,
        persistTabById = ::persistTabById,
        onEmitWebCommand = { _webCommands.tryEmit(it) }
    )
    private val tabGroupHandler = BrowserTabGroupHandler(
        scope = viewModelScope,
        uiState = _uiState,
        repository = repository
    )
    private val snapshotHandler = BrowserSessionSnapshotHandler(
        scope = viewModelScope,
        uiState = _uiState,
        repository = repository,
        pendingLoadUrls = pendingLoadUrls,
        onClearTabTracking = callbackHandler::clearTabTracking,
        onEmitWebCommand = { _webCommands.tryEmit(it) }
    )
    private val memoryHandler = BrowserMemoryHandler(
        scope = viewModelScope,
        uiState = _uiState,
        onEmitWebCommand = { _webCommands.tryEmit(it) }
    )
    private val startPageHandler = BrowserStartPageHandler(
        scope = viewModelScope,
        uiState = _uiState,
        repository = repository,
        isRobolectricRuntime = ::isRobolectricRuntime
    )
    private val navigationHandler = BrowserNavigationHandler(
        scope = viewModelScope,
        uiState = _uiState,
        repository = repository,
        siteUnblockManager = siteUnblockManager,
        pendingLoadUrls = pendingLoadUrls,
        discardSavedStateTabs = discardSavedStateTabs,
        callbackHandler = callbackHandler,
        persistTabById = ::persistTabById,
        onEmitWebCommand = { _webCommands.tryEmit(it) }
    )
    private val tabCloseHandler = BrowserTabCloseAndUndoHandler(
        scope = viewModelScope,
        uiState = _uiState,
        repository = repository,
        pendingLoadUrls = pendingLoadUrls,
        discardSavedStateTabs = discardSavedStateTabs,
        historyTracker = historyTracker,
        tabGroupHandler = tabGroupHandler,
        onClearTabTracking = callbackHandler::clearTabTracking,
        onCancelInitialRestore = { cancelInitialRestore() },
        onEmitWebCommand = { _webCommands.tryEmit(it) }
    )
    private val tabCreationHandler = BrowserTabCreationHandler(
        scope = viewModelScope,
        uiState = _uiState,
        hasPreferencesLoaded = _hasPreferencesLoaded,
        repository = repository,
        sandboxRepository = sandboxRepository,
        pendingLoadUrls = pendingLoadUrls,
        discardSavedStateTabs = discardSavedStateTabs,
        historyTracker = historyTracker,
        onClearTabTracking = callbackHandler::clearTabTracking,
        onEmitWebCommand = { _webCommands.tryEmit(it) },
        onSelectTab = tabCloseHandler::selectTab,
        onCloseTabs = tabCloseHandler::closeTabs
    )
    private val miniBrowserHandler = BrowserMiniBrowserHandler(
        scope = viewModelScope,
        uiState = _uiState,
        repository = repository,
        onLoadUrlInActiveMainTab = ::loadUrlInActiveTab,
        onOpenInNewMainTab = { url, isIncognito -> openUrlInNewTab(url, isIncognito = isIncognito) }
    )

    val miniCommands: SharedFlow<MiniWebCommand> = miniBrowserHandler.miniCommands
    val miniSessionCallbacks: EngineSessionCallbacks get() = miniBrowserHandler.sessionCallbacks

    init {
        observePreferences()
        startPageHandler.observeSpeedDial()
        observeSandboxes()
        observeActiveBookmarkState()
        tabCreationHandler.restoreInitialTabs()
        memoryHandler.startIdleSweepLoop()
    }

    private fun cancelInitialRestore() {
        tabCreationHandler.cancelInitialRestore()
    }

    private fun observePreferences() {
        viewModelScope.launch {
            repository.preferencesFlow.collectLatest { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
                _hasPreferencesLoaded.value = true
            }
        }
    }

    private fun isRobolectricRuntime(): Boolean =
        Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

    private fun observeSandboxes() {
        val repo = sandboxRepository ?: return
        viewModelScope.launch {
            repo.observeSandboxes().collectLatest { list ->
                val map = list.associateBy { it.id }
                _uiState.update { state ->
                    var tabsChanged = false
                    val nextTabs = state.tabs.map { tab ->
                        val sb = tab.sandboxId?.let { map[it] }
                        if (sb != null && (
                                tab.sandboxName != sb.name ||
                                    tab.sandboxProfileName != sb.profileName ||
                                    tab.sandboxColorHex != sb.colorHex
                                )
                        ) {
                            tabsChanged = true
                            tab.copy(
                                sandboxName = sb.name,
                                sandboxProfileName = sb.profileName,
                                sandboxColorHex = sb.colorHex
                            )
                        } else {
                            tab
                        }
                    }
                    state.copy(
                        sandboxes = list,
                        tabs = if (tabsChanged) nextTabs else state.tabs
                    )
                }
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeActiveBookmarkState() {
        viewModelScope.launch {
            _uiState
                .map { it.activeTab?.url.orEmpty() }
                .distinctUntilChanged()
                .flatMapLatest { url ->
                    if (UrlUtils.isStartPage(url)) flowOf(false)
                    else repository.observeIsBookmarked(url)
                }
                .collectLatest { isBookmarked ->
                    _uiState.update { it.copy(isCurrentUrlBookmarked = isBookmarked) }
                }
        }
    }

    // Start Page, Search Engine, Theme & Wallpapers
    fun addSpeedDialShortcut(title: String, rawUrl: String, collectionIndex: Int = 0) =
        startPageHandler.addSpeedDialShortcut(title, rawUrl, collectionIndex)

    fun editSpeedDialShortcut(id: Long, title: String, rawUrl: String, collectionIndex: Int) =
        startPageHandler.editSpeedDialShortcut(id, title, rawUrl, collectionIndex)

    fun moveSpeedDialToCollection(id: Long, collectionIndex: Int) =
        startPageHandler.moveSpeedDialToCollection(id, collectionIndex)

    fun refreshSpeedDialIcon(id: Long, url: String) =
        startPageHandler.refreshSpeedDialIcon(id, url)

    fun renameSpeedDialCollection(index: Int, name: String) =
        startPageHandler.renameSpeedDialCollection(index, name)

    fun deleteSpeedDialShortcut(id: Long) =
        startPageHandler.deleteSpeedDialShortcut(id)

    fun cycleSearchEngine() = startPageHandler.cycleSearchEngine()

    fun setSearchEngine(engine: SearchEngine) = startPageHandler.setSearchEngine(engine)

    fun toggleStartIncognito() = tabCreationHandler.toggleStartIncognito()

    fun setThemeMode(mode: AppThemeMode) = startPageHandler.setThemeMode(mode)

    fun setStartBackgroundMode(mode: StartBackgroundMode) = startPageHandler.setStartBackgroundMode(mode)

    fun updateStartWallpaperUri(uri: String) = startPageHandler.updateStartWallpaperUri(uri)

    fun removeRecentWallpaper(uri: String) = startPageHandler.removeRecentWallpaper(uri)

    fun clearRecentWallpapers() = startPageHandler.clearRecentWallpapers()

    // Omnibox & Navigation
    fun onOmniboxTextChanged(text: String) = navigationHandler.onOmniboxTextChanged(text)

    fun onOmniboxFocusChanged(focused: Boolean) = navigationHandler.onOmniboxFocusChanged(focused)

    fun editCurrentUrlInOmnibox() = navigationHandler.editCurrentUrlInOmnibox()

    fun fillOmniboxWithCursorAtEnd(text: String) = navigationHandler.fillOmniboxWithCursorAtEnd(text)

    fun submitOmnibox(rawInput: String = _uiState.value.omniboxText, engineOverride: SearchEngine? = null) =
        navigationHandler.submitOmnibox(rawInput, engineOverride)

    fun loadUrlInActiveTab(rawUrl: String) = navigationHandler.loadUrlInActiveTab(rawUrl)

    fun consumePendingLoad(tabId: String): String? = pendingLoadUrls.remove(tabId)

    fun consumeDiscardSavedState(tabId: String): Boolean = discardSavedStateTabs.remove(tabId)

    fun clearPendingLoad(tabId: String, expectedUrl: String? = null) {
        if (expectedUrl == null) pendingLoadUrls.remove(tabId) else pendingLoadUrls.remove(tabId, expectedUrl)
    }

    fun prepareExtensionTabNavigation(tabId: String, url: String): Boolean =
        navigationHandler.prepareExtensionTabNavigation(tabId, url)

    fun loadUrlInTab(tabId: String, url: String): Boolean =
        navigationHandler.loadUrlInTab(tabId, url)

    fun handleWebViewCannotGoBack(tabId: String) =
        callbackHandler.fallbackToStartPageWhenWebViewCannotGoBack(tabId)

    fun goBack(): Boolean = navigationHandler.goBack()

    fun goForward() = navigationHandler.goForward()

    fun reloadOrStop() = navigationHandler.reloadOrStop()

    fun hardReload() = navigationHandler.hardReload()

    fun goHome() = navigationHandler.goHome()

    fun toggleDesktopModeForActiveTab() = navigationHandler.toggleDesktopModeForActiveTab()

    fun toggleCurrentBookmark() = navigationHandler.toggleCurrentBookmark()

    fun toggleFindInPage(visible: Boolean) = navigationHandler.toggleFindInPage(visible)

    fun updateFindQuery(query: String) = navigationHandler.updateFindQuery(query)

    fun findNextMatch(forward: Boolean) = navigationHandler.findNextMatch(forward)

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun dismissBlockedSiteHint() {
        _uiState.update { it.copy(blockedSiteHint = null) }
    }

    fun toggleSiteUnblockQuick(enabled: Boolean) = navigationHandler.toggleSiteUnblockQuick(enabled)

    fun enableUnblockAndRetry() = navigationHandler.enableUnblockAndRetry()

    // Tab Creation & Sandboxes
    fun openUrlInNewTab(
        url: String,
        isIncognito: Boolean = false,
        groupId: String? = null,
        sandboxId: String? = null,
        sandboxName: String? = null,
        sandboxProfileName: String? = null,
        sandboxColorHex: Long? = null,
        isDesktopMode: Boolean? = null
    ) = tabCreationHandler.openUrlInNewTab(
        url = url,
        isIncognito = isIncognito,
        groupId = groupId,
        sandboxId = sandboxId,
        sandboxName = sandboxName,
        sandboxProfileName = sandboxProfileName,
        sandboxColorHex = sandboxColorHex,
        isDesktopMode = isDesktopMode
    )

    fun openExtensionCreatedTab(
        url: String,
        selectTab: Boolean = true,
        isIncognito: Boolean = false,
        sandboxId: String? = null,
        sandboxName: String? = null,
        sandboxProfileName: String? = null,
        sandboxColorHex: Long? = null,
        groupId: String? = null,
        isDesktopMode: Boolean? = null
    ): BrowserTabModel = tabCreationHandler.openExtensionCreatedTab(
        url = url,
        selectTab = selectTab,
        isIncognito = isIncognito,
        sandboxId = sandboxId,
        sandboxName = sandboxName,
        sandboxProfileName = sandboxProfileName,
        sandboxColorHex = sandboxColorHex,
        groupId = groupId,
        isDesktopMode = isDesktopMode
    )

    fun openUrlInSandbox(url: String, sandbox: SandboxModel) =
        tabCreationHandler.openUrlInSandbox(url, sandbox)

    fun createSandboxAndOpenUrl(
        name: String,
        targetUrl: String,
        colorHex: Long,
        iconKey: String,
        keepLongTerm: Boolean,
        openNow: Boolean = true
    ) = tabCreationHandler.createSandboxAndOpenUrl(
        name = name,
        targetUrl = targetUrl,
        colorHex = colorHex,
        iconKey = iconKey,
        keepLongTerm = keepLongTerm,
        openNow = openNow
    )

    fun closeTabsForSandbox(sandboxId: String) = tabCreationHandler.closeTabsForSandbox(sandboxId)

    fun onSandboxDataCleared(sandboxId: String) = tabCreationHandler.onSandboxDataCleared(sandboxId)

    fun bindSandboxPreferredCredential(sandboxId: String, credentialId: String) =
        tabCreationHandler.bindSandboxPreferredCredential(sandboxId, credentialId)

    // Tab Selection, Closing, Duplication & Undo
    fun selectTab(tabId: String) = tabCloseHandler.selectTab(tabId)

    fun switchTabByOffset(offset: Int) = tabCloseHandler.switchTabByOffset(offset)

    fun closeTab(tabId: String) = tabCloseHandler.closeTab(tabId)

    fun closeTabs(tabIds: Set<String>, recordUndo: Boolean = true) = tabCloseHandler.closeTabs(tabIds, recordUndo)

    fun closeAllTabs() = tabCloseHandler.closeAllTabs()

    fun duplicateTab(tabId: String, selectNewTab: Boolean = true): String? =
        tabCloseHandler.duplicateTab(tabId, selectNewTab)

    fun duplicateTabs(tabIds: Set<String>): Int = tabCloseHandler.duplicateTabs(tabIds)

    fun undoLastCloseTab(): String? = tabCloseHandler.undoLastCloseTab()

    fun restoreLastClosedTab(): String? = tabCloseHandler.restoreLastClosedTab()

    fun restoreClosedTab(recordId: String): String? = tabCloseHandler.restoreClosedTab(recordId)

    fun removeRecentlyClosedTab(recordId: String) = tabCloseHandler.removeRecentlyClosedTab(recordId)

    fun clearRecentlyClosedTabs() = tabCloseHandler.clearRecentlyClosedTabs()

    fun dismissClosedUndoEvent(eventId: Long) = tabCloseHandler.dismissClosedUndoEvent(eventId)

    // Tab Groups
    fun createGroupForTab(tabId: String, title: String, colorHex: Long) =
        tabGroupHandler.createGroupForTab(tabId, title, colorHex)

    fun createGroupForTabs(tabIds: Set<String>, title: String, colorHex: Long) =
        tabGroupHandler.createGroupForTabs(tabIds, title, colorHex)

    fun assignTabToGroup(tabId: String, groupId: String) =
        tabGroupHandler.assignTabToGroup(tabId, groupId)

    fun assignTabsToGroup(tabIds: Set<String>, groupId: String) =
        tabGroupHandler.assignTabsToGroup(tabIds, groupId)

    fun removeTabFromGroup(tabId: String) = tabGroupHandler.removeTabFromGroup(tabId)

    fun removeTabsFromGroups(tabIds: Set<String>) = tabGroupHandler.removeTabsFromGroups(tabIds)

    fun renameAndRecolorGroup(groupId: String, title: String, colorHex: Long) =
        tabGroupHandler.renameAndRecolorGroup(groupId, title, colorHex)

    fun toggleGroupCollapsed(groupId: String) = tabGroupHandler.toggleGroupCollapsed(groupId)

    fun ungroupAllInGroup(groupId: String) = tabGroupHandler.ungroupAllInGroup(groupId)

    fun closeGroupAndTabs(groupId: String) = tabCloseHandler.closeGroupAndTabs(groupId)

    fun autoGroupTabsByDomain(isIncognitoMode: Boolean = false) =
        tabGroupHandler.autoGroupTabsByDomain(isIncognitoMode)

    // Snapshots & Memory Saver
    fun restoreSessionSnapshot(snapshot: SessionSnapshotModel, replaceCurrent: Boolean) {
        tabCreationHandler.cancelInitialRestore()
        snapshotHandler.restoreSnapshot(snapshot, replaceCurrent)
        val state = _uiState.value
        historyTracker.seedHistory(state.tabs, state.activeTabId)
    }

    fun sleepTabs(tabIds: Set<String>) = memoryHandler.sleepTabs(tabIds)

    fun sleepAllInactiveTabs(isIncognitoMode: Boolean? = null) =
        memoryHandler.sleepAllInactiveTabs(isIncognitoMode)

    fun markTabsSleeping(tabIds: Set<String>) = memoryHandler.markTabsSleeping(tabIds)

    fun closeDuplicateTabs(isIncognitoMode: Boolean) =
        memoryHandler.closeDuplicateTabs(isIncognitoMode, ::closeTabs)

    // Mini Browser
    fun openMiniBrowser(initialUrl: String? = null, isIncognito: Boolean? = null) =
        miniBrowserHandler.openSheet(initialUrl, isIncognito)

    fun openNewMiniTab(initialUrl: String? = null, isIncognito: Boolean? = null) =
        miniBrowserHandler.openNewMiniTab(initialUrl, isIncognito)

    fun selectMiniTab(tabId: String) = miniBrowserHandler.selectMiniTab(tabId)

    fun closeMiniTab(tabId: String) = miniBrowserHandler.closeMiniTab(tabId)

    fun toggleMiniBrowserPinned() = miniBrowserHandler.togglePinned()

    fun setMiniBrowserPinned(pinned: Boolean) = miniBrowserHandler.setPinned(pinned)

    fun minimizeMiniBrowser() = miniBrowserHandler.minimizeSheet()

    fun closeMiniBrowser() = miniBrowserHandler.closeAndDestroy()

    fun resetMiniBrowserToStart() = miniBrowserHandler.resetToStartWorkspace()

    fun toggleMiniBrowserHeight() = miniBrowserHandler.toggleExpandedHeight()

    fun setMiniBrowserHeightMode(mode: MiniBrowserHeightMode) = miniBrowserHandler.setHeightMode(mode)

    fun setMiniBrowserIncognito(enabled: Boolean) = miniBrowserHandler.setIncognito(enabled)

    fun toggleMiniBrowserDesktopMode() = miniBrowserHandler.toggleDesktopMode()

    fun toggleMiniBrowserFind(visible: Boolean) = miniBrowserHandler.toggleFindInPage(visible)

    fun updateMiniBrowserFindQuery(query: String) = miniBrowserHandler.updateFindQuery(query)

    fun findNextMiniMatch(forward: Boolean) = miniBrowserHandler.findNextMatch(forward)

    fun toggleMiniBrowserBookmark() = miniBrowserHandler.toggleBookmarkCurrentPage()

    fun submitMiniBrowserOmnibox(rawInput: String) = miniBrowserHandler.submitOmnibox(rawInput)

    fun loadUrlInMiniBrowser(url: String) = miniBrowserHandler.loadUrl(url)

    fun reloadOrStopMiniBrowser() = miniBrowserHandler.reloadOrStop()

    fun goBackMiniBrowser() = miniBrowserHandler.goBack()

    fun goForwardMiniBrowser() = miniBrowserHandler.goForward()

    fun loadTabIntoMiniBrowser(tabId: String) = miniBrowserHandler.loadTabIntoMini(tabId)

    fun pullActiveMainTabToMiniBrowser() = miniBrowserHandler.pullActiveMainTabToMini()

    fun swapMainAndMiniBrowser() = miniBrowserHandler.swapWithActiveMainTab()

    fun promoteMiniBrowserToMainTab() = miniBrowserHandler.promoteMiniToMainTab()

    fun consumeMiniPendingLoad(): String? = miniBrowserHandler.consumePendingLoad()

    fun clearMiniPendingLoad(expectedUrl: String) = miniBrowserHandler.clearPendingLoad(expectedUrl)

    private fun persistTabById(tabId: String) {
        val tabs = _uiState.value.tabs
        val idx = tabs.indexOfFirst { it.id == tabId }
        val tab = tabs.getOrNull(idx) ?: return
        viewModelScope.launch {
            repository.saveStandardTab(
                tab = tab,
                isActive = tab.id == _uiState.value.activeTabId,
                position = idx
            )
        }
    }

    // EngineSessionCallbacks
    override fun onPageStarted(tabId: String, url: String) =
        callbackHandler.onPageStarted(tabId, url)

    override fun onPageFinished(
        tabId: String,
        url: String,
        title: String,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) = callbackHandler.onPageFinished(tabId, url, title, canGoBack, canGoForward)

    override fun onProgressChanged(tabId: String, progress: Int) =
        callbackHandler.onProgressChanged(tabId, progress)

    override fun onTitleReceived(tabId: String, title: String) =
        callbackHandler.onTitleReceived(tabId, title)

    override fun onTrackerBlocked(tabId: String) =
        callbackHandler.onTrackerBlocked(tabId)

    override fun onTrackerBlockedBatch(tabId: String, count: Int) =
        callbackHandler.onTrackerBlockedBatch(tabId, count)

    override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) =
        callbackHandler.onDirectImageDetected(tabId, imageInfo)

    override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) =
        callbackHandler.onDownloadRequested(url, contentDisposition, mimeType)

    override fun onDownloadRequested(request: EngineDownloadRequest) =
        callbackHandler.onDownloadRequested(request)

    override fun onDownloadStartedClearLoading(tabId: String) =
        callbackHandler.onDownloadStartedClearLoading(tabId)

    override fun onDownloadStatusMessage(tabId: String, message: String) =
        callbackHandler.onDownloadStatusMessage(tabId, message)

    override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) =
        callbackHandler.onFindMatchesUpdated(tabId, activeMatchOrdinal, numberOfMatches)

    override fun onPageFaviconBitmap(tabId: String, pageUrl: String, bitmap: Bitmap) =
        callbackHandler.onPageFaviconBitmap(tabId, pageUrl, bitmap)

    override fun onPageFaviconUrls(tabId: String, pageUrl: String, iconUrls: List<String>) =
        callbackHandler.onPageFaviconUrls(tabId, pageUrl, iconUrls)

    override fun onUrlHistoryUpdated(
        tabId: String,
        url: String,
        canGoBack: Boolean,
        canGoForward: Boolean,
        isReload: Boolean,
        pageTitle: String?
    ) = callbackHandler.onUrlHistoryUpdated(tabId, url, canGoBack, canGoForward, isReload, pageTitle)

    override fun onMainFrameNetworkError(
        tabId: String,
        url: String,
        errorCode: Int,
        description: String
    ) = callbackHandler.onMainFrameNetworkError(tabId, url, errorCode, description)
}
