package com.example.feature.browser.viewmodel

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.UrlUtils
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.DohProvider
import com.example.core.network.NetworkClientFactory
import com.example.core.network.OrbitSiteUnblockManager
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.MiniWebCommand
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.model.WebCommand
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.EngineSessionCallbacks
import com.example.core.webengine.HttpsFirstPolicy
import com.example.core.webengine.VisitedLinksStore
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.sandbox.model.SandboxModel
import com.example.feature.sandbox.repository.SandboxRepository
import com.example.feature.snapshots.model.SessionSnapshotModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class BrowserViewModel(
    private val repository: BrowserRepository,
    private val sandboxRepository: SandboxRepository? = null,
    private val siteUnblockManager: OrbitSiteUnblockManager? = null
) : ViewModel(), EngineSessionCallbacks {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _hasPreferencesLoaded = MutableStateFlow(false)
    val hasPreferencesLoaded: StateFlow<Boolean> = _hasPreferencesLoaded.asStateFlow()

    private val _webCommands = MutableSharedFlow<WebCommand>(extraBufferCapacity = 32)
    val webCommands: SharedFlow<WebCommand> = _webCommands.asSharedFlow()

    private val pendingLoadUrls = ConcurrentHashMap<String, String>()
    private val discardSavedStateTabs = ConcurrentHashMap.newKeySet<String>()
    private val historyLock = Any()
    private val tabActivationHistory = mutableListOf<String>()
    private val undoEventSeq = AtomicLong(1L)
    private var suggestionsJob: Job? = null
    private var initialRestoreJob: Job? = null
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
        repository = repository,
        persistTabById = ::persistTabById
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
        observeSpeedDial()
        observeSandboxes()
        observeActiveBookmarkState()
        restoreInitialTabs()
        memoryHandler.startIdleSweepLoop()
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

    private fun observeSpeedDial() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.ensureDefaultSpeedDial()
            }
            if (!isRobolectricRuntime()) {
                launch(Dispatchers.IO) {
                    delay(350)
                    repository.syncMissingShortcutIcons()
                }
            }
            repository.observeSpeedDial().collectLatest { shortcuts ->
                _uiState.update { it.copy(speedDialItems = shortcuts) }
            }
        }
    }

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

    fun addSpeedDialShortcut(title: String, rawUrl: String, collectionIndex: Int = 0) {
        if (rawUrl.isBlank()) return
        viewModelScope.launch {
            val added = repository.addSpeedDial(
                title = title,
                rawUrl = rawUrl,
                collectionIndex = collectionIndex
            )
            if (added == null) {
                _uiState.update { it.copy(statusBanner = "Enter a valid website URL") }
                return@launch
            }
            val (insertedId, resolvedUrl) = added
            _uiState.update { it.copy(statusBanner = "Added to Speed Dial") }
            if (!isRobolectricRuntime()) {
                repository.refreshSpeedDialIcon(insertedId, resolvedUrl, forceRefresh = false)
            }
        }
    }

    fun editSpeedDialShortcut(id: Long, title: String, rawUrl: String, collectionIndex: Int) {
        if (rawUrl.isBlank()) return
        viewModelScope.launch {
            val result = repository.editSpeedDial(
                id = id,
                title = title,
                rawUrl = rawUrl,
                collectionIndex = collectionIndex
            )
            if (result == null) {
                _uiState.update { it.copy(statusBanner = "Enter a valid website URL") }
                return@launch
            }
            val (resolvedUrl, needsIconRefresh) = result
            _uiState.update { it.copy(statusBanner = "Shortcut updated") }
            if (needsIconRefresh && !isRobolectricRuntime()) {
                repository.refreshSpeedDialIcon(id, resolvedUrl, forceRefresh = false)
            }
        }
    }

    fun moveSpeedDialToCollection(id: Long, collectionIndex: Int) {
        viewModelScope.launch {
            repository.moveSpeedDialToCollection(id, collectionIndex)
            val names = _uiState.value.preferences.speedDialCollectionNames
            val targetName = names.getOrNull(collectionIndex.coerceIn(0, 3)) ?: "Collection"
            _uiState.update { it.copy(statusBanner = "Moved to $targetName") }
        }
    }

    fun refreshSpeedDialIcon(id: Long, url: String) {
        viewModelScope.launch {
            val updated = repository.refreshSpeedDialIcon(id, url, forceRefresh = true)
            _uiState.update {
                it.copy(statusBanner = if (updated) "Shortcut icon updated" else "Using letter fallback icon")
            }
        }
    }

    fun renameSpeedDialCollection(index: Int, name: String) {
        viewModelScope.launch {
            repository.setSpeedDialCollectionName(index, name)
        }
    }

    fun deleteSpeedDialShortcut(id: Long) {
        viewModelScope.launch {
            repository.deleteSpeedDial(id)
            _uiState.update { it.copy(statusBanner = "Removed shortcut") }
        }
    }

    fun cycleSearchEngine() {
        val entries = com.example.core.common.SearchEngine.entries
        val currentIdx = entries.indexOf(_uiState.value.preferences.searchEngine)
        val next = entries[(currentIdx + 1) % entries.size]
        viewModelScope.launch {
            repository.setSearchEngine(next)
            _uiState.update { it.copy(statusBanner = "Search engine: ${next.displayName}") }
        }
    }

    fun setSearchEngine(engine: com.example.core.common.SearchEngine) {
        if (_uiState.value.preferences.searchEngine == engine) return
        viewModelScope.launch {
            repository.setSearchEngine(engine)
            _uiState.update { it.copy(statusBanner = "Search engine: ${engine.displayName}") }
        }
    }

    fun toggleStartIncognito() {
        val current = _uiState.value
        val activeIsIncognito = current.activeTab?.isIncognito == true
        if (activeIsIncognito) {
            val standardTab = current.tabs
                .filter { !it.isIncognito }
                .maxByOrNull { it.lastActiveAt }
            if (standardTab != null) {
                selectTab(standardTab.id)
            } else {
                openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = false)
            }
        } else {
            val existingIncognitoStart = current.tabs
                .filter { it.isIncognito && UrlUtils.isStartPage(it.url) }
                .maxByOrNull { it.lastActiveAt }
            if (existingIncognitoStart != null) {
                selectTab(existingIncognitoStart.id)
            } else {
                openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = true)
            }
        }
    }

    fun setThemeMode(mode: com.example.core.datastore.AppThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(mode)
            _uiState.update { it.copy(statusBanner = "Theme: ${mode.displayName}") }
        }
    }

    fun setStartBackgroundMode(mode: com.example.core.datastore.StartBackgroundMode) {
        viewModelScope.launch {
            repository.setStartBackgroundMode(mode)
            _uiState.update { it.copy(statusBanner = "Start background: ${mode.displayName}") }
        }
    }

    fun updateStartWallpaperUri(uri: String) {
        viewModelScope.launch {
            repository.setStartWallpaperUri(uri)
            if (uri.isNotBlank()) {
                repository.setStartBackgroundMode(com.example.core.datastore.StartBackgroundMode.IMAGE)
            }
            _uiState.update {
                it.copy(
                    statusBanner = if (uri.isBlank()) "Default wallpaper restored" else "Start wallpaper updated"
                )
            }
        }
    }

    fun removeRecentWallpaper(uri: String) {
        viewModelScope.launch {
            repository.removeRecentWallpaper(uri)
        }
    }

    fun clearRecentWallpapers() {
        viewModelScope.launch {
            repository.clearRecentWallpapers()
            _uiState.update { it.copy(statusBanner = "Recent backgrounds cleared") }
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

    private fun restoreInitialTabs() {
        initialRestoreJob = viewModelScope.launch {
            val (saved, savedGroups, sandboxMap, prefsSnapshot) = withContext(Dispatchers.IO) {
                val tabs = repository.loadSavedTabs()
                val groups = repository.loadTabGroups()
                val sandboxes = sandboxRepository?.getAllSnapshot()?.associateBy { it.id }.orEmpty()
                val prefs = if (tabs.isNotEmpty()) repository.preferencesFlow.first() else null
                InitialRestoreData(tabs, groups, sandboxes, prefs)
            }
            val savedGroupIds = savedGroups.map { it.id }.toSet()
            val earlyTabs = _uiState.value.tabs
            val earlyActiveId = _uiState.value.activeTabId
            if (saved.isEmpty()) {
                if (earlyTabs.isNotEmpty()) return@launch
                val firstTab = BrowserTabModel(
                    id = UUID.randomUUID().toString(),
                    isDesktopMode = _uiState.value.preferences.desktopModeDefault
                )
                _uiState.update {
                    it.copy(
                        tabs = listOf(firstTab),
                        tabGroups = emptyList(),
                        activeTabId = firstTab.id,
                        omniboxText = ""
                    )
                }
                synchronized(historyLock) {
                    BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, null, firstTab.id)
                }
                withContext(Dispatchers.IO) {
                    repository.clearAllTabGroups()
                    if (_uiState.value.tabs.any { it.id == firstTab.id }) {
                        repository.saveStandardTab(firstTab, isActive = true, position = 0)
                    }
                }
            } else {
                val resolvedPrefs = prefsSnapshot ?: _uiState.value.preferences
                val activeIdHint = saved.firstOrNull { it.isActive }?.id ?: saved.first().id
                val mapped = saved.map { entity ->
                    val sb = entity.sandboxId?.let { sandboxMap[it] }
                    val isStart = UrlUtils.isStartPage(entity.url)
                    val isColdSleeping = resolvedPrefs.ramSaverEnabled && !isStart && entity.id != activeIdHint
                    BrowserTabModel(
                        id = entity.id,
                        title = entity.title,
                        url = entity.url,
                        isIncognito = false,
                        isDesktopMode = entity.isDesktopMode,
                        sandboxId = sb?.id ?: entity.sandboxId,
                        sandboxName = sb?.name,
                        sandboxProfileName = sb?.profileName,
                        sandboxColorHex = sb?.colorHex,
                        groupId = entity.groupId?.takeIf { it in savedGroupIds },
                        isSleeping = isColdSleeping,
                        lastActiveAt = entity.updatedAt
                    )
                }
                val savedIds = mapped.map { it.id }.toSet()
                val preservedEarlyTabs = earlyTabs.filter { it.id !in savedIds }
                val mergedTabs = mapped + preservedEarlyTabs
                val activeTabGroupIds = mergedTabs.mapNotNull { it.groupId }.toSet()
                val mergedGroups = (savedGroups + _uiState.value.tabGroups)
                    .distinctBy { it.id }
                    .filter { it.id in activeTabGroupIds }
                val activeId = preservedEarlyTabs.firstOrNull { it.id == earlyActiveId }?.id
                    ?: preservedEarlyTabs.lastOrNull()?.id
                    ?: activeIdHint
                val activeUrl = mergedTabs.firstOrNull { it.id == activeId }?.url.orEmpty()
                val finalTabs = mergedTabs.map { tab ->
                    if (tab.id == activeId && tab.isSleeping) {
                        tab.copy(isSleeping = false, lastActiveAt = System.currentTimeMillis())
                    } else tab
                }
                val shouldApplyPrefsSnapshot = prefsSnapshot != null && !_hasPreferencesLoaded.value
                _uiState.update {
                    it.copy(
                        preferences = if (shouldApplyPrefsSnapshot) prefsSnapshot else it.preferences,
                        tabs = finalTabs,
                        tabGroups = mergedGroups,
                        activeTabId = activeId,
                        omniboxText = if (UrlUtils.isStartPage(activeUrl)) "" else activeUrl
                    )
                }
                if (shouldApplyPrefsSnapshot) {
                    _hasPreferencesLoaded.value = true
                }
                synchronized(historyLock) {
                    BrowserTabSelectionHelper.seedHistory(tabActivationHistory, finalTabs, activeId)
                }
                val orphanGroups = savedGroups.filter { it.id !in activeTabGroupIds }
                if (orphanGroups.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        orphanGroups.forEach { repository.deleteTabGroup(it.id) }
                    }
                }
            }
        }
    }

    private data class InitialRestoreData(
        val saved: List<com.example.core.database.entity.BrowserTabEntity>,
        val savedGroups: List<TabGroupModel>,
        val sandboxMap: Map<String, SandboxModel>,
        val prefsSnapshot: com.example.core.datastore.BrowserPreferences?
    )

    fun onOmniboxTextChanged(text: String) {
        _uiState.update { it.copy(omniboxText = text) }
        suggestionsJob?.cancel()
        val trimmed = text.trim()
        if (trimmed.length < 2 || trimmed.startsWith("/")) {
            _uiState.update { it.copy(suggestions = emptyList(), localMatches = emptyList()) }
            return
        }
        suggestionsJob = viewModelScope.launch {
            delay(75)
            val local = repository.searchLocalMatches(trimmed)
            _uiState.update { it.copy(localMatches = local) }
            delay(125)
            val results = repository.fetchSearchSuggestions(trimmed)
            _uiState.update { it.copy(suggestions = results) }
        }
    }

    fun onOmniboxFocusChanged(focused: Boolean) {
        val currentUrl = _uiState.value.activeTab?.url.orEmpty()
        val isStart = UrlUtils.isStartPage(currentUrl)
        _uiState.update { state ->
            if (focused) {
                if (state.isOmniboxFocused) {
                    state
                } else {
                    val updatedText = if (isStart) state.omniboxText else currentUrl
                    state.copy(
                        isOmniboxFocused = true,
                        omniboxText = updatedText
                    )
                }
            } else {
                if (!state.isOmniboxFocused) {
                    state
                } else {
                    val updatedText = if (isStart) state.omniboxText else currentUrl
                    state.copy(
                        isOmniboxFocused = false,
                        omniboxText = updatedText,
                        suggestions = emptyList(),
                        localMatches = emptyList()
                    )
                }
            }
        }
    }

    fun editCurrentUrlInOmnibox() {
        val currentUrl = _uiState.value.activeTab?.url.orEmpty()
        if (UrlUtils.isStartPage(currentUrl)) return
        _uiState.update { state ->
            state.copy(
                isOmniboxFocused = true,
                omniboxText = currentUrl,
                omniboxCursorEndRequestId = state.omniboxCursorEndRequestId + 1
            )
        }
    }

    fun fillOmniboxWithCursorAtEnd(text: String) {
        _uiState.update { state ->
            state.copy(
                omniboxText = text,
                omniboxCursorEndRequestId = state.omniboxCursorEndRequestId + 1
            )
        }
        onOmniboxTextChanged(text)
    }

    fun submitOmnibox(
        rawInput: String = _uiState.value.omniboxText,
        engineOverride: com.example.core.common.SearchEngine? = null
    ) {
        val engine = engineOverride ?: _uiState.value.preferences.searchEngine
        val resolvedUrl = UrlUtils.resolveInputToUrl(rawInput, engine)
        loadUrlInActiveTab(resolvedUrl)
    }

    fun loadUrlInActiveTab(rawUrl: String) {
        val activeTab = _uiState.value.activeTab ?: return
        val httpsFirstEnabled = _uiState.value.preferences.httpsFirstMode
        val upgradedUrl = HttpsFirstPolicy.resolveNavigationUpgrade(
            tabId = activeTab.id,
            rawUrl = rawUrl,
            httpsFirstEnabled = httpsFirstEnabled,
            isRedirect = false
        )
        val url = upgradedUrl ?: rawUrl
        val goingToStart = UrlUtils.isStartPage(url)
        _uiState.update { state ->
            state.copy(
                isOmniboxFocused = false,
                suggestions = emptyList(),
                localMatches = emptyList(),
                omniboxText = if (goingToStart) "" else url,
                findInPageVisible = if (goingToStart) false else state.findInPageVisible,
                findInPageQuery = if (goingToStart) "" else state.findInPageQuery,
                findMatchIndex = if (goingToStart) 0 else state.findMatchIndex,
                findTotalMatches = if (goingToStart) 0 else state.findTotalMatches,
                blockedSiteHint = if (state.blockedSiteHint?.tabId == activeTab.id) null else state.blockedSiteHint,
                tabs = state.tabs.map { tab ->
                    if (tab.id == activeTab.id) {
                        val hadPreviousWeb = UrlUtils.isStartPage(tab.url) && tab.backToWebUrl != null
                        tab.copy(
                            url = url,
                            title = if (goingToStart) "Start Page" else UrlUtils.extractHost(url),
                            isLoading = !goingToStart,
                            progress = if (goingToStart) 0 else 10,
                            canGoBack = if (goingToStart) false else (tab.canGoBack || hadPreviousWeb),
                            canGoForward = false,
                            blockedTrackersCount = if (goingToStart) 0 else tab.blockedTrackersCount,
                            directImage = null,
                            backToWebUrl = null,
                            backToWebTitle = null,
                            backToWebCanGoBack = false,
                            backToWebCanGoForward = false,
                            forwardToWebUrl = null,
                            forwardToWebTitle = null,
                            forwardToWebCanGoForward = false,
                            forwardToStartPage = false,
                            isSleeping = false,
                            lastActiveAt = System.currentTimeMillis()
                        )
                    } else tab
                }
            )
        }
        if (goingToStart) {
            pendingLoadUrls.remove(activeTab.id)
            discardSavedStateTabs.remove(activeTab.id)
            _webCommands.tryEmit(WebCommand.DestroyTab(activeTab.id))
        } else {
            val leavingStartWithoutBackHistory =
                UrlUtils.isStartPage(activeTab.url) && activeTab.backToWebUrl == null
            if (leavingStartWithoutBackHistory) {
                discardSavedStateTabs.add(activeTab.id)
            } else {
                discardSavedStateTabs.remove(activeTab.id)
            }
            pendingLoadUrls[activeTab.id] = url
            _webCommands.tryEmit(WebCommand.LoadUrl(activeTab.id, url))
        }
        persistTabById(activeTab.id)
    }

    fun consumePendingLoad(tabId: String): String? = pendingLoadUrls.remove(tabId)

    fun consumeDiscardSavedState(tabId: String): Boolean = discardSavedStateTabs.remove(tabId)

    fun clearPendingLoad(tabId: String, expectedUrl: String? = null) {
        if (expectedUrl == null) {
            pendingLoadUrls.remove(tabId)
        } else {
            pendingLoadUrls.remove(tabId, expectedUrl)
        }
    }

    fun openUrlInNewTab(
        url: String,
        isIncognito: Boolean = false,
        groupId: String? = null,
        sandboxId: String? = null,
        sandboxName: String? = null,
        sandboxProfileName: String? = null,
        sandboxColorHex: Long? = null,
        isDesktopMode: Boolean? = null
    ) {
        val now = System.currentTimeMillis()
        val effectiveSandboxId = if (isIncognito) null else sandboxId?.takeIf { it.isNotBlank() }
        val effectiveSandboxName = if (isIncognito) null else sandboxName?.takeIf { it.isNotBlank() }
        val effectiveSandboxProfile = if (isIncognito) null else sandboxProfileName?.takeIf { it.isNotBlank() }
        val effectiveSandboxColor = if (isIncognito || effectiveSandboxId == null && effectiveSandboxProfile == null) {
            null
        } else {
            sandboxColorHex
        }
        val validGroupId = groupId?.takeIf { gid ->
            _uiState.value.tabGroups.any { it.id == gid && it.isIncognito == isIncognito }
        }
        val newTab = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            title = if (UrlUtils.isStartPage(url)) "Start Page" else UrlUtils.extractHost(url),
            url = url,
            isIncognito = isIncognito,
            isDesktopMode = isDesktopMode ?: _uiState.value.preferences.desktopModeDefault,
            sandboxId = effectiveSandboxId,
            sandboxName = effectiveSandboxName,
            sandboxProfileName = effectiveSandboxProfile,
            sandboxColorHex = effectiveSandboxColor,
            isLoading = !UrlUtils.isStartPage(url),
            progress = if (UrlUtils.isStartPage(url)) 0 else 10,
            groupId = validGroupId,
            lastActiveAt = now
        )
        var previousTabId = ""
        _uiState.update { state ->
            val prevId = state.activeTabId
            previousTabId = prevId
            val updatedExisting = state.tabs.map { tab ->
                if (tab.id == prevId) tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L)) else tab
            }
            state.copy(
                tabs = updatedExisting + newTab,
                activeTabId = newTab.id,
                isOmniboxFocused = false,
                suggestions = emptyList(),
                omniboxText = if (UrlUtils.isStartPage(url)) "" else url
            )
        }
        synchronized(historyLock) {
            BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, previousTabId, newTab.id)
        }
        viewModelScope.launch {
            val idx = _uiState.value.tabs.indexOfFirst { it.id == newTab.id }.coerceAtLeast(0)
            repository.saveStandardTab(newTab, isActive = true, position = idx)
            if (!newTab.isIncognito) repository.setActiveStandardTab(newTab.id)
        }
        if (!UrlUtils.isStartPage(url)) {
            pendingLoadUrls[newTab.id] = url
            _webCommands.tryEmit(WebCommand.LoadUrl(newTab.id, url))
        }
    }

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
    ): BrowserTabModel {
        val now = System.currentTimeMillis()
        val effectiveUrl = url.trim().ifBlank { UrlUtils.START_PAGE_URL }
        val isStart = UrlUtils.isStartPage(effectiveUrl)
        val effectiveSandboxId = if (isIncognito) null else sandboxId?.takeIf { it.isNotBlank() }
        val effectiveSandboxName = if (isIncognito) null else sandboxName?.takeIf { it.isNotBlank() }
        val effectiveSandbox = if (isIncognito) null else sandboxProfileName?.takeIf { it.isNotBlank() }
        val effectiveSandboxColor = if (isIncognito || effectiveSandboxId == null && effectiveSandbox == null) {
            null
        } else {
            sandboxColorHex
        }
        val validGroupId = groupId?.takeIf { gid ->
            _uiState.value.tabGroups.any { it.id == gid && it.isIncognito == isIncognito }
        }
        val newTab = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            title = if (isStart) "Start Page" else UrlUtils.extractHost(effectiveUrl),
            url = effectiveUrl,
            isIncognito = isIncognito,
            isDesktopMode = isDesktopMode ?: _uiState.value.preferences.desktopModeDefault,
            sandboxId = effectiveSandboxId,
            sandboxName = effectiveSandboxName,
            sandboxProfileName = effectiveSandbox,
            sandboxColorHex = effectiveSandboxColor,
            isLoading = !isStart,
            progress = if (isStart) 0 else 15,
            groupId = validGroupId,
            lastActiveAt = now
        )
        var previousTabId = ""
        _uiState.update { state ->
            val prevId = state.activeTabId
            previousTabId = prevId
            val updatedExisting = state.tabs.map { tab ->
                if (tab.id == prevId && selectTab) tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L)) else tab
            }
            val nextActiveId = if (selectTab) newTab.id else state.activeTabId
            state.copy(
                tabs = updatedExisting + newTab,
                activeTabId = nextActiveId,
                isOmniboxFocused = if (selectTab) false else state.isOmniboxFocused,
                suggestions = if (selectTab) emptyList() else state.suggestions,
                omniboxText = if (selectTab) {
                    if (isStart) "" else effectiveUrl
                } else {
                    state.omniboxText
                }
            )
        }
        if (selectTab) {
            synchronized(historyLock) {
                BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, previousTabId, newTab.id)
            }
        }
        viewModelScope.launch {
            val idx = _uiState.value.tabs.indexOfFirst { it.id == newTab.id }.coerceAtLeast(0)
            repository.saveStandardTab(newTab, isActive = selectTab, position = idx)
            if (selectTab && !newTab.isIncognito) {
                repository.setActiveStandardTab(newTab.id)
            }
        }
        return newTab
    }

    fun prepareExtensionTabNavigation(tabId: String, url: String): Boolean {
        val targetUrl = url.trim().ifBlank { return false }
        val existing = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return false
        val goingToStart = UrlUtils.isStartPage(targetUrl)
        _uiState.update { state ->
            val isTargetActive = state.activeTabId == tabId
            state.copy(
                isOmniboxFocused = if (isTargetActive) false else state.isOmniboxFocused,
                suggestions = if (isTargetActive) emptyList() else state.suggestions,
                localMatches = if (isTargetActive) emptyList() else state.localMatches,
                omniboxText = if (isTargetActive) (if (goingToStart) "" else targetUrl) else state.omniboxText,
                blockedSiteHint = if (state.blockedSiteHint?.tabId == tabId) null else state.blockedSiteHint,
                tabs = state.tabs.map { tab ->
                    if (tab.id == tabId) {
                        tab.copy(
                            url = targetUrl,
                            title = if (goingToStart) "Start Page" else UrlUtils.extractHost(targetUrl),
                            isLoading = !goingToStart,
                            progress = if (goingToStart) 0 else 15,
                            directImage = null,
                            backToWebUrl = null,
                            backToWebTitle = null,
                            backToWebCanGoBack = false,
                            backToWebCanGoForward = false,
                            forwardToWebUrl = null,
                            forwardToWebTitle = null,
                            forwardToWebCanGoForward = false,
                            forwardToStartPage = false,
                            isSleeping = false,
                            lastActiveAt = System.currentTimeMillis()
                        )
                    } else tab
                }
            )
        }
        if (goingToStart) {
            pendingLoadUrls.remove(tabId)
            discardSavedStateTabs.remove(tabId)
        } else {
            if (UrlUtils.isStartPage(existing.url)) {
                discardSavedStateTabs.add(tabId)
            }
            pendingLoadUrls.remove(tabId)
        }
        persistTabById(tabId)
        return true
    }

    fun loadUrlInTab(tabId: String, url: String): Boolean {
        if (!prepareExtensionTabNavigation(tabId, url)) return false
        val targetUrl = url.trim()
        if (UrlUtils.isStartPage(targetUrl)) {
            _webCommands.tryEmit(WebCommand.DestroyTab(tabId))
        } else {
            pendingLoadUrls[tabId] = targetUrl
            _webCommands.tryEmit(WebCommand.LoadUrl(tabId, targetUrl))
        }
        return true
    }

    fun openUrlInSandbox(url: String, sandbox: SandboxModel) {
        val now = System.currentTimeMillis()
        val targetUrl = when {
            !UrlUtils.isStartPage(url) && url.isNotBlank() -> url
            sandbox.startUrl.isNotBlank() -> sandbox.startUrl
            else -> UrlUtils.START_PAGE_URL
        }
        val isStart = UrlUtils.isStartPage(targetUrl)
        val newTab = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            title = if (isStart) sandbox.name else UrlUtils.extractHost(targetUrl),
            url = targetUrl,
            isIncognito = false,
            isDesktopMode = _uiState.value.preferences.desktopModeDefault,
            isLoading = !isStart,
            progress = if (isStart) 0 else 10,
            sandboxId = sandbox.id,
            sandboxName = sandbox.name,
            sandboxProfileName = sandbox.profileName,
            sandboxColorHex = sandbox.colorHex,
            lastActiveAt = now
        )
        var previousTabId = ""
        _uiState.update { state ->
            val prevId = state.activeTabId
            previousTabId = prevId
            val updatedExisting = state.tabs.map { tab ->
                if (tab.id == prevId) tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L)) else tab
            }
            state.copy(
                tabs = updatedExisting + newTab,
                activeTabId = newTab.id,
                isOmniboxFocused = false,
                suggestions = emptyList(),
                omniboxText = if (isStart) "" else targetUrl,
                statusBanner = "Opened in ${sandbox.name} sandbox"
            )
        }
        synchronized(historyLock) {
            BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, previousTabId, newTab.id)
        }
        viewModelScope.launch {
            val idx = _uiState.value.tabs.indexOfFirst { it.id == newTab.id }.coerceAtLeast(0)
            repository.saveStandardTab(newTab, isActive = true, position = idx)
            repository.setActiveStandardTab(newTab.id)
            sandboxRepository?.touchLastUsed(sandbox.id)
        }
        if (!isStart) {
            pendingLoadUrls[newTab.id] = targetUrl
            _webCommands.tryEmit(WebCommand.LoadUrl(newTab.id, targetUrl))
        }
    }

    fun createSandboxAndOpenUrl(
        name: String,
        targetUrl: String,
        colorHex: Long,
        iconKey: String,
        keepLongTerm: Boolean,
        openNow: Boolean = true
    ) {
        val repo = sandboxRepository ?: return
        viewModelScope.launch {
            val created = repo.createSandbox(
                name = name,
                rawSiteUrl = targetUrl,
                colorHex = colorHex,
                iconKey = iconKey,
                keepLongTerm = keepLongTerm,
                searchEngine = _uiState.value.preferences.searchEngine
            )
            if (openNow) {
                openUrlInSandbox(targetUrl, created)
            } else {
                _uiState.update { it.copy(statusBanner = "Created sandbox \"${created.name}\"") }
            }
        }
    }

    fun closeTabsForSandbox(sandboxId: String) {
        val matchingIds = _uiState.value.tabs
            .filter { it.sandboxId == sandboxId }
            .map { it.id }
            .toSet()
        if (matchingIds.isNotEmpty()) {
            closeTabs(matchingIds, recordUndo = false)
        }
        _uiState.update { state ->
            val purgedRecent = state.recentlyClosedTabs.filterNot { it.tab.sandboxId == sandboxId }
            if (purgedRecent.size == state.recentlyClosedTabs.size) {
                state
            } else {
                val removedIds = state.recentlyClosedTabs
                    .filter { it.tab.sandboxId == sandboxId }
                    .map { it.id }
                    .toSet()
                val nextUndoEvent = state.lastClosedUndoEvent?.takeIf { ev ->
                    ev.recordIds.none { it in removedIds }
                }
                state.copy(
                    recentlyClosedTabs = purgedRecent,
                    lastClosedUndoEvent = nextUndoEvent
                )
            }
        }
    }

    fun onSandboxDataCleared(sandboxId: String) {
        val snapshot = _uiState.value
        val matchingTabs = snapshot.tabs.filter { it.sandboxId == sandboxId }
        if (matchingTabs.isEmpty()) return
        val activeTabId = snapshot.activeTabId
        matchingTabs.forEach { tab ->
            pendingLoadUrls.remove(tab.id)
            discardSavedStateTabs.add(tab.id)
            callbackHandler.clearTabTracking(tab.id)
            _webCommands.tryEmit(WebCommand.DestroyTab(tab.id))
            if (tab.id == activeTabId && !UrlUtils.isStartPage(tab.url)) {
                pendingLoadUrls[tab.id] = tab.url
                _webCommands.tryEmit(WebCommand.LoadUrl(tab.id, tab.url))
            }
        }
    }

    fun bindSandboxPreferredCredential(sandboxId: String, credentialId: String) {
        viewModelScope.launch {
            sandboxRepository?.bindPreferredCredential(sandboxId, credentialId)
        }
    }

    fun selectTab(tabId: String) {
        val currentState = _uiState.value
        val target = currentState.tabs.firstOrNull { it.id == tabId } ?: return
        val now = System.currentTimeMillis()
        val previousActiveId = currentState.activeTabId
        if (currentState.findInPageVisible && previousActiveId.isNotBlank() && previousActiveId != target.id) {
            _webCommands.tryEmit(WebCommand.ClearMatches(previousActiveId))
        }
        _uiState.update { state ->
            state.copy(
                activeTabId = target.id,
                omniboxText = if (UrlUtils.isStartPage(target.url)) "" else target.url,
                isOmniboxFocused = false,
                suggestions = emptyList(),
                localMatches = emptyList(),
                findInPageVisible = false,
                blockedSiteHint = state.blockedSiteHint?.takeIf { it.tabId == target.id },
                tabs = state.tabs.map { tab ->
                    when (tab.id) {
                        target.id -> tab.copy(isSleeping = false, lastActiveAt = now)
                        previousActiveId -> tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L))
                        else -> tab
                    }
                }
            )
        }
        synchronized(historyLock) {
            BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, previousActiveId, target.id)
        }
        viewModelScope.launch {
            if (!target.isIncognito) repository.setActiveStandardTab(target.id)
        }
    }

    fun switchTabByOffset(offset: Int) {
        val tabs = _uiState.value.tabs
        if (tabs.size <= 1 || offset == 0) return
        val currentIdx = tabs.indexOfFirst { it.id == _uiState.value.activeTabId }.takeIf { it >= 0 } ?: 0
        val nextIdx = ((currentIdx + offset) % tabs.size + tabs.size) % tabs.size
        selectTab(tabs[nextIdx].id)
    }

    fun closeTab(tabId: String) {
        pendingLoadUrls.remove(tabId)
        discardSavedStateTabs.remove(tabId)
        callbackHandler.clearTabTracking(tabId)
        val snapshot = _uiState.value
        val currentTabs = snapshot.tabs
        val closedIndex = currentTabs.indexOfFirst { it.id == tabId }
        val closedTab = currentTabs.getOrNull(closedIndex)
        val remaining = currentTabs.filterNot { it.id == tabId }
        val undoRecord = if (closedTab != null && closedIndex >= 0) {
            BrowserTabCloseUndoHelper.recordClosedTabs(
                existingHistory = snapshot.recentlyClosedTabs,
                closedTabsWithIndex = listOf(closedIndex to closedTab),
                eventId = undoEventSeq.getAndIncrement()
            )
        } else null
        _webCommands.tryEmit(WebCommand.DestroyTab(tabId))
        if (remaining.none { it.isIncognito }) {
            VisitedLinksStore.clearPrivate()
        }

        viewModelScope.launch { repository.deleteStandardTab(tabId) }

        if (remaining.isEmpty()) {
            val replacement = BrowserTabModel(
                id = UUID.randomUUID().toString(),
                isDesktopMode = snapshot.preferences.desktopModeDefault
            )
            _uiState.update {
                it.copy(
                    tabs = listOf(replacement),
                    tabGroups = emptyList(),
                    activeTabId = replacement.id,
                    omniboxText = "",
                    blockedSiteHint = null,
                    recentlyClosedTabs = undoRecord?.updatedHistory ?: it.recentlyClosedTabs,
                    lastClosedUndoEvent = undoRecord?.undoEvent ?: it.lastClosedUndoEvent
                )
            }
            synchronized(historyLock) {
                tabActivationHistory.clear()
                BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, null, replacement.id)
            }
            viewModelScope.launch {
                repository.clearAllTabGroups()
                repository.saveStandardTab(replacement, isActive = true, position = 0)
            }
        } else {
            val historySnapshot = synchronized(historyLock) { tabActivationHistory.toList() }
            val pickedNext = BrowserTabSelectionHelper.selectNextActiveAfterClose(
                originalTabs = currentTabs,
                closedIds = setOf(tabId),
                previousActiveTabId = snapshot.activeTabId,
                activationHistory = historySnapshot
            ) ?: remaining.last()
            val activeChanged = snapshot.activeTabId == tabId
            val now = System.currentTimeMillis()
            val updatedRemaining = if (activeChanged) {
                remaining.map { tab ->
                    if (tab.id == pickedNext.id) tab.copy(isSleeping = false, lastActiveAt = now) else tab
                }
            } else {
                remaining
            }
            val newActive = updatedRemaining.firstOrNull { it.id == pickedNext.id } ?: pickedNext
            _uiState.update {
                it.copy(
                    tabs = updatedRemaining,
                    activeTabId = newActive.id,
                    omniboxText = if (activeChanged) {
                        if (UrlUtils.isStartPage(newActive.url)) "" else newActive.url
                    } else {
                        it.omniboxText
                    },
                    blockedSiteHint = it.blockedSiteHint?.takeIf { hint -> hint.tabId == newActive.id },
                    recentlyClosedTabs = undoRecord?.updatedHistory ?: it.recentlyClosedTabs,
                    lastClosedUndoEvent = undoRecord?.undoEvent ?: it.lastClosedUndoEvent
                )
            }
            synchronized(historyLock) {
                BrowserTabSelectionHelper.removeTabsFromHistory(tabActivationHistory, setOf(tabId))
                BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, null, newActive.id)
            }
            tabGroupHandler.pruneEmptyGroupsAfterTabRemoval()
            viewModelScope.launch {
                if (!newActive.isIncognito) repository.setActiveStandardTab(newActive.id)
            }
        }
    }

    fun closeTabs(tabIds: Set<String>, recordUndo: Boolean = true) {
        if (tabIds.isEmpty()) return
        val snapshot = _uiState.value
        val currentTabs = snapshot.tabs
        val toCloseWithIndex = currentTabs.mapIndexedNotNull { idx, tab ->
            if (tab.id in tabIds) idx to tab else null
        }
        val toClose = toCloseWithIndex.map { it.second }
        if (toClose.isEmpty()) return
        val closedIds = toClose.map { it.id }.toSet()
        val undoRecord = if (recordUndo) {
            BrowserTabCloseUndoHelper.recordClosedTabs(
                existingHistory = snapshot.recentlyClosedTabs,
                closedTabsWithIndex = toCloseWithIndex,
                eventId = undoEventSeq.getAndIncrement()
            )
        } else null
        closedIds.forEach { closedId ->
            pendingLoadUrls.remove(closedId)
            discardSavedStateTabs.remove(closedId)
            callbackHandler.clearTabTracking(closedId)
            _webCommands.tryEmit(WebCommand.DestroyTab(closedId))
        }
        viewModelScope.launch {
            toClose.filter { !it.isIncognito }.forEach { repository.deleteStandardTab(it.id) }
        }

        val remaining = currentTabs.filterNot { it.id in closedIds }
        if (remaining.none { it.isIncognito }) {
            VisitedLinksStore.clearPrivate()
        }
        if (remaining.isEmpty()) {
            val replacement = BrowserTabModel(
                id = UUID.randomUUID().toString(),
                isDesktopMode = snapshot.preferences.desktopModeDefault
            )
            _uiState.update {
                it.copy(
                    tabs = listOf(replacement),
                    tabGroups = emptyList(),
                    activeTabId = replacement.id,
                    omniboxText = "",
                    blockedSiteHint = null,
                    recentlyClosedTabs = undoRecord?.updatedHistory ?: it.recentlyClosedTabs,
                    lastClosedUndoEvent = undoRecord?.undoEvent ?: it.lastClosedUndoEvent
                )
            }
            synchronized(historyLock) {
                tabActivationHistory.clear()
                BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, null, replacement.id)
            }
            viewModelScope.launch {
                repository.clearAllTabGroups()
                repository.saveStandardTab(replacement, isActive = true, position = 0)
            }
        } else {
            val historySnapshot = synchronized(historyLock) { tabActivationHistory.toList() }
            val pickedNext = BrowserTabSelectionHelper.selectNextActiveAfterClose(
                originalTabs = currentTabs,
                closedIds = closedIds,
                previousActiveTabId = snapshot.activeTabId,
                activationHistory = historySnapshot
            ) ?: remaining.last()
            val activeChanged = snapshot.activeTabId in closedIds
            val now = System.currentTimeMillis()
            val updatedRemaining = if (activeChanged) {
                remaining.map { tab ->
                    if (tab.id == pickedNext.id) tab.copy(isSleeping = false, lastActiveAt = now) else tab
                }
            } else {
                remaining
            }
            val newActive = updatedRemaining.firstOrNull { it.id == pickedNext.id } ?: pickedNext
            _uiState.update {
                it.copy(
                    tabs = updatedRemaining,
                    activeTabId = newActive.id,
                    omniboxText = if (activeChanged) {
                        if (UrlUtils.isStartPage(newActive.url)) "" else newActive.url
                    } else {
                        it.omniboxText
                    },
                    blockedSiteHint = it.blockedSiteHint?.takeIf { hint -> hint.tabId == newActive.id },
                    recentlyClosedTabs = undoRecord?.updatedHistory ?: it.recentlyClosedTabs,
                    lastClosedUndoEvent = undoRecord?.undoEvent ?: it.lastClosedUndoEvent
                )
            }
            synchronized(historyLock) {
                BrowserTabSelectionHelper.removeTabsFromHistory(tabActivationHistory, closedIds)
                BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, null, newActive.id)
            }
            tabGroupHandler.pruneEmptyGroupsAfterTabRemoval()
            viewModelScope.launch {
                if (!newActive.isIncognito) repository.setActiveStandardTab(newActive.id)
            }
        }
    }

    fun closeAllTabs() {
        initialRestoreJob?.cancel()
        pendingLoadUrls.clear()
        discardSavedStateTabs.clear()
        val snapshot = _uiState.value
        val undoRecord = BrowserTabCloseUndoHelper.recordClosedTabs(
            existingHistory = snapshot.recentlyClosedTabs,
            closedTabsWithIndex = snapshot.tabs.mapIndexed { idx, tab -> idx to tab },
            eventId = undoEventSeq.getAndIncrement()
        )
        snapshot.tabs.forEach {
            callbackHandler.clearTabTracking(it.id)
            _webCommands.tryEmit(WebCommand.DestroyTab(it.id))
        }
        VisitedLinksStore.clearPrivate()
        val freshTab = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            isDesktopMode = snapshot.preferences.desktopModeDefault
        )
        _uiState.update {
            it.copy(
                tabs = listOf(freshTab),
                tabGroups = emptyList(),
                activeTabId = freshTab.id,
                omniboxText = "",
                findInPageVisible = false,
                blockedSiteHint = null,
                recentlyClosedTabs = undoRecord.updatedHistory,
                lastClosedUndoEvent = undoRecord.undoEvent ?: it.lastClosedUndoEvent
            )
        }
        synchronized(historyLock) {
            tabActivationHistory.clear()
            BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, null, freshTab.id)
        }
        viewModelScope.launch {
            repository.clearAllStandardTabs()
            repository.clearAllTabGroups()
            repository.saveStandardTab(freshTab, isActive = true, position = 0)
        }
    }

    fun undoLastCloseTab(): String? {
        val snapshot = _uiState.value
        val event = snapshot.lastClosedUndoEvent ?: return null
        val targetIds = event.recordIds.toSet()
        val records = snapshot.recentlyClosedTabs.filter { it.id in targetIds }
        if (records.isEmpty()) {
            _uiState.update { it.copy(lastClosedUndoEvent = null) }
            return null
        }
        val ordered = records.sortedBy { it.closedIndex }
        val replaceSoleBlank = BrowserTabCloseUndoHelper.shouldReplaceSoleBlankTab(
            currentTabs = snapshot.tabs,
            activeTabId = snapshot.activeTabId
        )
        val blankToRemove = if (replaceSoleBlank) snapshot.tabs.firstOrNull() else null
        var updatedTabs = if (replaceSoleBlank) emptyList() else snapshot.tabs
        val restoredList = mutableListOf<BrowserTabModel>()
        val now = System.currentTimeMillis()
        ordered.forEach { rec ->
            val restored = BrowserTabCloseUndoHelper.prepareRestoredTab(
                record = rec,
                existingGroups = snapshot.tabGroups,
                nowMs = now,
                existingSandboxes = snapshot.sandboxes
            )
            updatedTabs = BrowserTabCloseUndoHelper.insertRestoredTab(updatedTabs, restored, rec.closedIndex)
            restoredList.add(restored)
        }
        val newActive = restoredList.last()
        blankToRemove?.let {
            _webCommands.tryEmit(WebCommand.DestroyTab(it.id))
            viewModelScope.launch { repository.deleteStandardTab(it.id) }
        }
        _uiState.update {
            it.copy(
                tabs = updatedTabs,
                activeTabId = newActive.id,
                omniboxText = if (UrlUtils.isStartPage(newActive.url)) "" else newActive.url,
                blockedSiteHint = null,
                recentlyClosedTabs = it.recentlyClosedTabs.filterNot { rec -> rec.id in targetIds },
                lastClosedUndoEvent = null
            )
        }
        synchronized(historyLock) {
            BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, snapshot.activeTabId, newActive.id)
        }
        viewModelScope.launch {
            restoredList.forEach { restored ->
                val idx = updatedTabs.indexOfFirst { it.id == restored.id }.coerceAtLeast(0)
                repository.saveStandardTab(restored, isActive = restored.id == newActive.id, position = idx)
            }
            repository.setActiveStandardTab(newActive.id)
        }
        if (!UrlUtils.isStartPage(newActive.url)) {
            pendingLoadUrls[newActive.id] = newActive.url
            _webCommands.tryEmit(WebCommand.LoadUrl(newActive.id, newActive.url))
        }
        return newActive.id
    }

    fun restoreClosedTab(recordId: String): String? {
        val snapshot = _uiState.value
        val record = snapshot.recentlyClosedTabs.firstOrNull { it.id == recordId } ?: return null
        val replaceSoleBlank = BrowserTabCloseUndoHelper.shouldReplaceSoleBlankTab(
            currentTabs = snapshot.tabs,
            activeTabId = snapshot.activeTabId
        )
        val blankToRemove = if (replaceSoleBlank) snapshot.tabs.firstOrNull() else null
        val baseTabs = if (replaceSoleBlank) emptyList() else snapshot.tabs
        val restored = BrowserTabCloseUndoHelper.prepareRestoredTab(
            record = record,
            existingGroups = snapshot.tabGroups,
            existingSandboxes = snapshot.sandboxes
        )
        val updatedTabs = BrowserTabCloseUndoHelper.insertRestoredTab(baseTabs, restored, record.closedIndex)
        blankToRemove?.let {
            _webCommands.tryEmit(WebCommand.DestroyTab(it.id))
            viewModelScope.launch { repository.deleteStandardTab(it.id) }
        }
        _uiState.update {
            it.copy(
                tabs = updatedTabs,
                activeTabId = restored.id,
                omniboxText = if (UrlUtils.isStartPage(restored.url)) "" else restored.url,
                blockedSiteHint = null,
                recentlyClosedTabs = it.recentlyClosedTabs.filterNot { rec -> rec.id == recordId },
                lastClosedUndoEvent = it.lastClosedUndoEvent?.takeIf { ev -> recordId !in ev.recordIds }
            )
        }
        synchronized(historyLock) {
            BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, snapshot.activeTabId, restored.id)
        }
        viewModelScope.launch {
            val idx = updatedTabs.indexOfFirst { it.id == restored.id }.coerceAtLeast(0)
            repository.saveStandardTab(restored, isActive = true, position = idx)
            repository.setActiveStandardTab(restored.id)
        }
        if (!UrlUtils.isStartPage(restored.url)) {
            pendingLoadUrls[restored.id] = restored.url
            _webCommands.tryEmit(WebCommand.LoadUrl(restored.id, restored.url))
        }
        return restored.id
    }

    fun removeRecentlyClosedTab(recordId: String) {
        _uiState.update {
            it.copy(
                recentlyClosedTabs = it.recentlyClosedTabs.filterNot { rec -> rec.id == recordId },
                lastClosedUndoEvent = it.lastClosedUndoEvent?.takeIf { ev -> recordId !in ev.recordIds }
            )
        }
    }

    fun clearRecentlyClosedTabs() {
        _uiState.update {
            it.copy(
                recentlyClosedTabs = emptyList(),
                lastClosedUndoEvent = null
            )
        }
    }

    fun dismissClosedUndoEvent(eventId: Long) {
        _uiState.update {
            if (it.lastClosedUndoEvent?.eventId == eventId) {
                it.copy(lastClosedUndoEvent = null)
            } else it
        }
    }

    fun createGroupForTab(tabId: String, title: String, colorHex: Long) =
        tabGroupHandler.createGroupForTab(tabId, title, colorHex)

    fun createGroupForTabs(tabIds: Set<String>, title: String, colorHex: Long) =
        tabGroupHandler.createGroupForTabs(tabIds, title, colorHex)

    fun assignTabToGroup(tabId: String, groupId: String) =
        tabGroupHandler.assignTabToGroup(tabId, groupId)

    fun assignTabsToGroup(tabIds: Set<String>, groupId: String) =
        tabGroupHandler.assignTabsToGroup(tabIds, groupId)

    fun removeTabFromGroup(tabId: String) =
        tabGroupHandler.removeTabFromGroup(tabId)

    fun removeTabsFromGroups(tabIds: Set<String>) =
        tabGroupHandler.removeTabsFromGroups(tabIds)

    fun renameAndRecolorGroup(groupId: String, title: String, colorHex: Long) =
        tabGroupHandler.renameAndRecolorGroup(groupId, title, colorHex)

    fun toggleGroupCollapsed(groupId: String) =
        tabGroupHandler.toggleGroupCollapsed(groupId)

    fun ungroupAllInGroup(groupId: String) =
        tabGroupHandler.ungroupAllInGroup(groupId)

    fun closeGroupAndTabs(groupId: String) {
        val beforeSnapshot = _uiState.value
        val closingWithIndex = beforeSnapshot.tabs.mapIndexedNotNull { idx, tab ->
            if (tab.groupId == groupId) idx to tab else null
        }
        val undoRecord = BrowserTabCloseUndoHelper.recordClosedTabs(
            existingHistory = beforeSnapshot.recentlyClosedTabs,
            closedTabsWithIndex = closingWithIndex,
            eventId = undoEventSeq.getAndIncrement()
        )
        val historySnapshot = synchronized(historyLock) { tabActivationHistory.toList() }
        val closedIds = tabGroupHandler.closeGroupAndTabs(
            groupId = groupId,
            activationHistory = historySnapshot
        ) { destroyedId ->
            pendingLoadUrls.remove(destroyedId)
            discardSavedStateTabs.remove(destroyedId)
            callbackHandler.clearTabTracking(destroyedId)
            _webCommands.tryEmit(WebCommand.DestroyTab(destroyedId))
        }
        if (_uiState.value.tabs.none { it.isIncognito }) {
            VisitedLinksStore.clearPrivate()
        }
        if (undoRecord.undoEvent != null) {
            _uiState.update {
                it.copy(
                    recentlyClosedTabs = undoRecord.updatedHistory,
                    lastClosedUndoEvent = undoRecord.undoEvent
                )
            }
        }
        synchronized(historyLock) {
            BrowserTabSelectionHelper.removeTabsFromHistory(tabActivationHistory, closedIds)
            val newActiveId = _uiState.value.activeTabId
            if (newActiveId.isNotBlank()) {
                BrowserTabSelectionHelper.recordActiveTab(tabActivationHistory, null, newActiveId)
            }
        }
    }

    fun autoGroupTabsByDomain(isIncognitoMode: Boolean = false) =
        tabGroupHandler.autoGroupTabsByDomain(isIncognitoMode)

    fun restoreSessionSnapshot(snapshot: SessionSnapshotModel, replaceCurrent: Boolean) {
        initialRestoreJob?.cancel()
        snapshotHandler.restoreSnapshot(snapshot, replaceCurrent)
        synchronized(historyLock) {
            val state = _uiState.value
            BrowserTabSelectionHelper.seedHistory(tabActivationHistory, state.tabs, state.activeTabId)
        }
    }

    fun sleepTabs(tabIds: Set<String>) = memoryHandler.sleepTabs(tabIds)

    fun sleepAllInactiveTabs(isIncognitoMode: Boolean? = null) =
        memoryHandler.sleepAllInactiveTabs(isIncognitoMode)

    fun markTabsSleeping(tabIds: Set<String>) = memoryHandler.markTabsSleeping(tabIds)

    fun closeDuplicateTabs(isIncognitoMode: Boolean) =
        memoryHandler.closeDuplicateTabs(isIncognitoMode, ::closeTabs)

    fun handleWebViewCannotGoBack(tabId: String) {
        callbackHandler.fallbackToStartPageWhenWebViewCannotGoBack(tabId)
    }

    fun goBack(): Boolean {
        val active = _uiState.value.activeTab ?: return false
        return if (!UrlUtils.isStartPage(active.url) && active.canGoBack) {
            _webCommands.tryEmit(WebCommand.GoBack(active.id))
            true
        } else if (!UrlUtils.isStartPage(active.url)) {
            discardSavedStateTabs.remove(active.id)
            _uiState.update { state ->
                state.copy(
                    isOmniboxFocused = false,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    omniboxText = "",
                    findInPageVisible = false,
                    blockedSiteHint = if (state.blockedSiteHint?.tabId == active.id) null else state.blockedSiteHint,
                    tabs = state.tabs.map { tab ->
                        if (tab.id == active.id) {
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
                                forwardToStartPage = false
                            )
                        } else tab
                    }
                )
            }
            _webCommands.tryEmit(WebCommand.HibernateTab(active.id))
            persistTabById(active.id)
            true
        } else if (active.backToWebUrl != null) {
            discardSavedStateTabs.remove(active.id)
            val restoreUrl = active.backToWebUrl
            val restoreTitle = active.backToWebTitle?.takeIf { it.isNotBlank() }
                ?: UrlUtils.extractHost(restoreUrl)
            _uiState.update { state ->
                state.copy(
                    isOmniboxFocused = false,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    omniboxText = restoreUrl,
                    tabs = state.tabs.map { tab ->
                        if (tab.id == active.id) {
                            tab.copy(
                                url = restoreUrl,
                                title = restoreTitle,
                                isLoading = false,
                                progress = 100,
                                canGoBack = active.backToWebCanGoBack,
                                canGoForward = true,
                                backToWebUrl = null,
                                backToWebTitle = null,
                                backToWebCanGoBack = false,
                                backToWebCanGoForward = false,
                                forwardToWebUrl = null,
                                forwardToWebTitle = null,
                                forwardToWebCanGoForward = false,
                                forwardToStartPage = true
                            )
                        } else tab
                    }
                )
            }
            persistTabById(active.id)
            true
        } else {
            false
        }
    }

    fun goForward() {
        val active = _uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url) && active.forwardToWebUrl != null) {
            discardSavedStateTabs.remove(active.id)
            val restoreUrl = active.forwardToWebUrl
            val restoreTitle = active.forwardToWebTitle?.takeIf { it.isNotBlank() }
                ?: UrlUtils.extractHost(restoreUrl)
            _uiState.update { state ->
                state.copy(
                    isOmniboxFocused = false,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    omniboxText = restoreUrl,
                    tabs = state.tabs.map { tab ->
                        if (tab.id == active.id) {
                            tab.copy(
                                url = restoreUrl,
                                title = restoreTitle,
                                isLoading = false,
                                progress = 100,
                                canGoBack = true,
                                canGoForward = active.forwardToWebCanGoForward,
                                forwardToWebUrl = null,
                                forwardToWebTitle = null,
                                forwardToWebCanGoForward = false,
                                forwardToStartPage = false
                            )
                        } else tab
                    }
                )
            }
            persistTabById(active.id)
        } else if (!UrlUtils.isStartPage(active.url) && active.forwardToStartPage) {
            goHome()
        } else if (!UrlUtils.isStartPage(active.url) && active.canGoForward) {
            _webCommands.tryEmit(WebCommand.GoForward(active.id))
        }
    }

    fun reloadOrStop() {
        val active = _uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url)) return
        if (active.isLoading) {
            _uiState.update { state ->
                state.copy(
                    tabs = state.tabs.map { tab ->
                        if (tab.id == active.id) tab.copy(isLoading = false, progress = 100) else tab
                    }
                )
            }
            callbackHandler.cancelLoadingWatchdog(active.id)
            _webCommands.tryEmit(WebCommand.StopLoading(active.id))
        } else {
            _uiState.update { state ->
                state.copy(
                    blockedSiteHint = if (state.blockedSiteHint?.tabId == active.id) null else state.blockedSiteHint,
                    tabs = state.tabs.map { tab ->
                        if (tab.id == active.id) tab.copy(isLoading = true, progress = 8) else tab
                    }
                )
            }
            callbackHandler.armLoadingWatchdog(active.id)
            _webCommands.tryEmit(WebCommand.Reload(active.id))
        }
    }

    fun hardReload() {
        val active = _uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url)) return
        _uiState.update { state ->
            state.copy(
                blockedSiteHint = if (state.blockedSiteHint?.tabId == active.id) null else state.blockedSiteHint,
                tabs = state.tabs.map { tab ->
                    if (tab.id == active.id) tab.copy(isLoading = true, progress = 8) else tab
                }
            )
        }
        callbackHandler.armLoadingWatchdog(active.id)
        _webCommands.tryEmit(WebCommand.Reload(active.id, bypassCache = true))
    }

    fun goHome() {
        val active = _uiState.value.activeTab ?: return
        val homeUrl = _uiState.value.preferences.homepageUrl
        if (!UrlUtils.isStartPage(homeUrl)) {
            loadUrlInActiveTab(homeUrl)
            return
        }
        if (UrlUtils.isStartPage(active.url)) return

        discardSavedStateTabs.remove(active.id)
        _uiState.update { state ->
            state.copy(
                isOmniboxFocused = false,
                suggestions = emptyList(),
                localMatches = emptyList(),
                omniboxText = "",
                findInPageVisible = false,
                findInPageQuery = "",
                findMatchIndex = 0,
                findTotalMatches = 0,
                blockedSiteHint = if (state.blockedSiteHint?.tabId == active.id) null else state.blockedSiteHint,
                tabs = state.tabs.map { tab ->
                    if (tab.id == active.id) {
                        tab.copy(
                            url = UrlUtils.START_PAGE_URL,
                            title = "Start Page",
                            isLoading = false,
                            progress = 0,
                            canGoBack = true,
                            canGoForward = false,
                            directImage = null,
                            backToWebUrl = active.url,
                            backToWebTitle = active.title,
                            backToWebCanGoBack = active.canGoBack,
                            backToWebCanGoForward = active.canGoForward,
                            forwardToWebUrl = null,
                            forwardToWebTitle = null,
                            forwardToWebCanGoForward = false,
                            forwardToStartPage = false
                        )
                    } else tab
                }
            )
        }
        _webCommands.tryEmit(WebCommand.HibernateTab(active.id))
        persistTabById(active.id)
    }

    fun toggleDesktopModeForActiveTab() {
        val active = _uiState.value.activeTab ?: return
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.id == active.id) tab.copy(isDesktopMode = !tab.isDesktopMode) else tab
                }
            )
        }
        persistTabById(active.id)
    }

    fun toggleCurrentBookmark() {
        val active = _uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url)) return
        viewModelScope.launch {
            val saved = repository.toggleBookmark(active.title, active.url)
            _uiState.update {
                it.copy(statusBanner = if (saved) "Saved to Bookmarks" else "Removed from Bookmarks")
            }
        }
    }

    fun toggleFindInPage(visible: Boolean) {
        val activeId = _uiState.value.activeTabId
        _uiState.update {
            it.copy(
                findInPageVisible = visible,
                findInPageQuery = if (visible) it.findInPageQuery else "",
                findMatchIndex = 0,
                findTotalMatches = 0
            )
        }
        if (!visible && activeId.isNotBlank()) {
            _webCommands.tryEmit(WebCommand.ClearMatches(activeId))
        }
    }

    fun updateFindQuery(query: String) {
        val activeId = _uiState.value.activeTabId
        _uiState.update { it.copy(findInPageQuery = query) }
        if (activeId.isNotBlank()) {
            _webCommands.tryEmit(WebCommand.FindAll(activeId, query))
        }
    }

    fun findNextMatch(forward: Boolean) {
        val activeId = _uiState.value.activeTabId
        if (activeId.isNotBlank()) {
            _webCommands.tryEmit(WebCommand.FindNext(activeId, forward))
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun dismissBlockedSiteHint() {
        _uiState.update { it.copy(blockedSiteHint = null) }
    }

    fun toggleSiteUnblockQuick(enabled: Boolean) {
        val targetMode = if (enabled) SiteUnblockMode.DOH_AND_DPI else SiteUnblockMode.OFF
        siteUnblockManager?.applyMode(targetMode)
        viewModelScope.launch {
            repository.setSiteUnblockMode(targetMode)
        }
        _uiState.update {
            it.copy(
                statusBanner = if (enabled) {
                    "Site Unblock active (DoH + Anti-DPI)"
                } else {
                    "Site Unblock turned off"
                }
            )
        }
    }

    fun enableUnblockAndRetry() {
        val hint = _uiState.value.blockedSiteHint ?: return
        val currentMode = _uiState.value.preferences.siteUnblockMode
        val currentDoh = _uiState.value.preferences.dohProvider
        val bannerMsg = if (currentMode != SiteUnblockMode.DOH_AND_DPI) {
            siteUnblockManager?.applyMode(SiteUnblockMode.DOH_AND_DPI)
            viewModelScope.launch {
                repository.setSiteUnblockMode(SiteUnblockMode.DOH_AND_DPI)
            }
            "Site Unblock enabled · Retrying"
        } else {
            val rotation = listOf(DohProvider.CLOUDFLARE, DohProvider.GOOGLE, DohProvider.QUAD9, DohProvider.ADGUARD)
            val nextIdx = (rotation.indexOf(currentDoh) + 1) % rotation.size
            val nextProvider = rotation[nextIdx]
            NetworkClientFactory.setDohProvider(nextProvider)
            viewModelScope.launch {
                repository.setDohProvider(nextProvider)
            }
            "Switched to ${nextProvider.displayName} · Retrying"
        }

        _uiState.update { state ->
            state.copy(
                blockedSiteHint = null,
                statusBanner = bannerMsg,
                tabs = state.tabs.map { tab ->
                    if (tab.id == hint.tabId) tab.copy(isLoading = true, progress = 10) else tab
                }
            )
        }
        callbackHandler.armLoadingWatchdog(hint.tabId)
        pendingLoadUrls[hint.tabId] = hint.url
        _webCommands.tryEmit(WebCommand.LoadUrl(hint.tabId, hint.url))
    }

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

    fun setMiniBrowserHeightMode(mode: com.example.feature.browser.model.MiniBrowserHeightMode) =
        miniBrowserHandler.setHeightMode(mode)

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

    override fun onDirectImageDetected(
        tabId: String,
        imageInfo: com.example.feature.browser.model.DirectImageInfo?
    ) = callbackHandler.onDirectImageDetected(tabId, imageInfo)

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

    override fun onPageFaviconBitmap(tabId: String, pageUrl: String, bitmap: android.graphics.Bitmap) =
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
    ) = callbackHandler.onUrlHistoryUpdated(
        tabId = tabId,
        url = url,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        isReload = isReload,
        pageTitle = pageTitle
    )

    override fun onMainFrameNetworkError(
        tabId: String,
        url: String,
        errorCode: Int,
        description: String
    ) = callbackHandler.onMainFrameNetworkError(
        tabId = tabId,
        url = url,
        errorCode = errorCode,
        description = description
    )
}
