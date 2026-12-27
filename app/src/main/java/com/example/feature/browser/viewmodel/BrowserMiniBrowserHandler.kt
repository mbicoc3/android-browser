package com.example.feature.browser.viewmodel

import com.example.core.common.UrlUtils
import com.example.core.webengine.EngineSessionCallbacks
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.MINI_BROWSER_MAX_TABS
import com.example.feature.browser.model.MiniBrowserHeightMode
import com.example.feature.browser.model.MiniBrowserTabItem
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.MiniWebCommand
import com.example.feature.browser.repository.BrowserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Modular state & engine-callback coordinator for the multitasking Mini Browser.
 * Supports non-modal Pin mode and lightweight multi-tabbing (up to [MINI_BROWSER_MAX_TABS])
 * multiplexed onto a single GeckoView session so RAM stays flat.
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
    @Volatile
    private var lastLoadedSessionUrl: String? = null
    @Volatile
    private var lastLoadedSessionIncognito: Boolean = false
    @Volatile
    private var stalledLoadWatchdog: Job? = null

    private fun newTabId(): String = "mini-${UUID.randomUUID().toString().take(8)}"

    private fun displayTitleFor(url: String, preferredTitle: String? = null): String {
        val cleanUrl = url.trim()
        val candidate = preferredTitle?.trim()?.takeIf {
            it.isNotBlank() && it != "Mini Browser" && !UrlUtils.isStartPage(it)
        }
        if (candidate != null) return candidate
        if (cleanUrl.isBlank() || UrlUtils.isStartPage(cleanUrl)) return "New Tab"
        return UrlUtils.extractHost(cleanUrl).ifBlank { "New Tab" }
    }

    private fun ensureMiniTabsInitialized(state: MiniBrowserUiState): Pair<List<MiniBrowserTabItem>, String> {
        if (state.miniTabs.isNotEmpty()) {
            val activeId = state.activeMiniTabId.takeIf { id -> state.miniTabs.any { it.id == id } }
                ?: state.miniTabs.first().id
            return state.miniTabs to activeId
        }
        val initialId = newTabId()
        val initialTab = MiniBrowserTabItem(
            id = initialId,
            url = if (UrlUtils.isStartPage(state.url)) "" else state.url,
            title = displayTitleFor(state.url, state.title),
            isIncognito = state.isIncognito,
            isDesktopMode = state.isDesktopMode
        )
        return listOf(initialTab) to initialId
    }

    private fun syncActiveTabSnapshot() {
        uiState.update { state ->
            val cur = state.miniBrowser
            val (tabs, activeId) = ensureMiniTabsInitialized(cur)
            val updated = tabs.map { tab ->
                if (tab.id != activeId) tab
                else tab.copy(
                    url = if (UrlUtils.isStartPage(cur.url)) "" else cur.url,
                    title = displayTitleFor(cur.url, cur.title),
                    isIncognito = cur.isIncognito,
                    isDesktopMode = cur.isDesktopMode
                )
            }
            if (updated == cur.miniTabs && activeId == cur.activeMiniTabId) state
            else state.copy(miniBrowser = cur.copy(miniTabs = updated, activeMiniTabId = activeId))
        }
    }

    private fun armWatchdog(timeoutMs: Long = 10_000L) {
        stalledLoadWatchdog?.cancel()
        stalledLoadWatchdog = scope.launch {
            delay(timeoutMs)
            uiState.update { state ->
                val cur = state.miniBrowser
                if (!cur.isLoading) state else state.copy(miniBrowser = cur.copy(isLoading = false, progress = 100))
            }
        }
    }

    private fun cancelWatchdog() {
        stalledLoadWatchdog?.cancel()
        stalledLoadWatchdog = null
    }

    private fun refreshBookmarkState(url: String) {
        if (UrlUtils.isStartPage(url) || url.isBlank()) {
            uiState.update { it.copy(miniBrowser = it.miniBrowser.copy(isBookmarked = false)) }
            return
        }
        scope.launch {
            val bookmarked = repository.observeIsBookmarked(url).first()
            uiState.update { state ->
                if (state.miniBrowser.url != url) state
                else state.copy(miniBrowser = state.miniBrowser.copy(isBookmarked = bookmarked))
            }
        }
    }

    val sessionCallbacks: EngineSessionCallbacks = createMiniBrowserSessionCallbacks(
        scope = scope,
        uiState = uiState,
        repository = repository,
        armWatchdog = ::armWatchdog,
        cancelWatchdog = ::cancelWatchdog,
        refreshBookmarkState = ::refreshBookmarkState,
        recordVisitIfNew = ::recordVisitIfNew,
        syncActiveTabSnapshot = ::syncActiveTabSnapshot
    )

    fun openSheet(initialUrl: String? = null, isIncognitoOverride: Boolean? = null) {
        val cleanUrl = initialUrl?.trim()?.takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }
        if (cleanUrl != null) {
            val current = uiState.value.miniBrowser
            val resolvedIncognito = isIncognitoOverride
                ?: current.takeIf { it.hasActiveSession }?.isIncognito
                ?: (uiState.value.activeTab?.isIncognito == true)
            if (current.miniTabs.isEmpty() || !current.hasActiveSession) {
                loadUrl(cleanUrl, resolvedIncognito)
            } else {
                openNewMiniTab(cleanUrl, resolvedIncognito)
            }
        } else {
            val current = uiState.value.miniBrowser
            val (tabs, activeId) = ensureMiniTabsInitialized(current)
            if (current.hasActiveSession && !UrlUtils.isStartPage(current.url)) {
                uiState.update { state ->
                    state.copy(
                        miniBrowser = state.miniBrowser.copy(
                            isSheetVisible = true,
                            miniTabs = tabs,
                            activeMiniTabId = activeId
                        )
                    )
                }
            } else {
                val defaultIncognito = isIncognitoOverride ?: (uiState.value.activeTab?.isIncognito == true)
                val freshTabs = if (current.miniTabs.isNotEmpty()) tabs else listOf(
                    MiniBrowserTabItem(
                        id = activeId,
                        url = "",
                        title = "New Tab",
                        isIncognito = defaultIncognito,
                        isDesktopMode = current.isDesktopMode
                    )
                )
                uiState.update { state ->
                    state.copy(
                        miniBrowser = MiniBrowserUiState(
                            isSheetVisible = true,
                            hasActiveSession = false,
                            isIncognito = defaultIncognito,
                            isDesktopMode = state.miniBrowser.isDesktopMode,
                            isPinned = state.miniBrowser.isPinned,
                            isExpandedHeight = state.miniBrowser.isExpandedHeight,
                            heightMode = state.miniBrowser.heightMode,
                            miniTabs = freshTabs,
                            activeMiniTabId = activeId
                        )
                    )
                }
            }
        }
    }

    fun openNewMiniTab(initialUrl: String? = null, isIncognitoOverride: Boolean? = null) {
        val current = uiState.value.miniBrowser
        val (existingTabs, activeId) = ensureMiniTabsInitialized(current)
        val synced = existingTabs.map { tab ->
            if (tab.id != activeId) tab
            else tab.copy(
                url = if (UrlUtils.isStartPage(current.url)) "" else current.url,
                title = displayTitleFor(current.url, current.title),
                isIncognito = current.isIncognito,
                isDesktopMode = current.isDesktopMode
            )
        }
        if (synced.size >= MINI_BROWSER_MAX_TABS) {
            uiState.update { state ->
                state.copy(statusBanner = "Lightweight limit reached ($MINI_BROWSER_MAX_TABS mini tabs)")
            }
            val clean = initialUrl?.trim()?.takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }
            if (clean != null) loadUrl(clean, isIncognitoOverride ?: current.isIncognito)
            return
        }

        val cleanUrl = initialUrl?.trim()?.takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }.orEmpty()
        val incognito = isIncognitoOverride ?: current.isIncognito
        val createdId = newTabId()
        val newTab = MiniBrowserTabItem(
            id = createdId,
            url = cleanUrl,
            title = displayTitleFor(cleanUrl),
            isIncognito = incognito,
            isDesktopMode = current.isDesktopMode
        )
        val updatedTabs = synced + newTab

        cancelWatchdog()
        if (cleanUrl.isNotEmpty()) {
            val needSessionReset = lastLoadedSessionUrl != null && lastLoadedSessionIncognito != incognito
            if (needSessionReset) {
                _miniCommands.tryEmit(MiniWebCommand.Destroy)
            }
            pendingLoadUrl.set(cleanUrl)
            lastLoadedSessionUrl = cleanUrl
            lastLoadedSessionIncognito = incognito
            uiState.update { state ->
                state.copy(
                    miniBrowser = state.miniBrowser.copy(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        url = cleanUrl,
                        title = displayTitleFor(cleanUrl),
                        isIncognito = incognito,
                        isLoading = true,
                        progress = 12,
                        canGoBack = false,
                        canGoForward = false,
                        findVisible = false,
                        findQuery = "",
                        findMatchIndex = 0,
                        findTotalMatches = 0,
                        miniTabs = updatedTabs,
                        activeMiniTabId = createdId
                    )
                )
            }
            armWatchdog()
            _miniCommands.tryEmit(MiniWebCommand.LoadUrl(cleanUrl))
        } else {
            pendingLoadUrl.set(null)
            uiState.update { state ->
                state.copy(
                    miniBrowser = state.miniBrowser.copy(
                        isSheetVisible = true,
                        hasActiveSession = false,
                        url = "",
                        title = "Mini Browser",
                        isIncognito = incognito,
                        isLoading = false,
                        progress = 0,
                        canGoBack = false,
                        canGoForward = false,
                        findVisible = false,
                        findQuery = "",
                        findMatchIndex = 0,
                        findTotalMatches = 0,
                        isBookmarked = false,
                        miniTabs = updatedTabs,
                        activeMiniTabId = createdId
                    )
                )
            }
        }
    }

    fun selectMiniTab(tabId: String) {
        val current = uiState.value.miniBrowser
        val (existingTabs, activeId) = ensureMiniTabsInitialized(current)
        if (tabId == activeId && current.miniTabs.isNotEmpty()) return
        val target = existingTabs.firstOrNull { it.id == tabId } ?: return
        val synced = existingTabs.map { tab ->
            if (tab.id != activeId) tab
            else tab.copy(
                url = if (UrlUtils.isStartPage(current.url)) "" else current.url,
                title = displayTitleFor(current.url, current.title),
                isIncognito = current.isIncognito,
                isDesktopMode = current.isDesktopMode
            )
        }
        activateMiniTab(target, synced)
    }

    fun closeMiniTab(tabId: String) {
        val current = uiState.value.miniBrowser
        val (existingTabs, activeId) = ensureMiniTabsInitialized(current)
        val index = existingTabs.indexOfFirst { it.id == tabId }
        if (index < 0) return
        val remaining = existingTabs.filterNot { it.id == tabId }
        if (remaining.isEmpty()) {
            resetToStartWorkspace()
            return
        }
        if (tabId != activeId) {
            uiState.update { state ->
                state.copy(miniBrowser = state.miniBrowser.copy(miniTabs = remaining))
            }
            return
        }
        val fallback = remaining.getOrNull(index.coerceAtMost(remaining.lastIndex)) ?: remaining.last()
        activateMiniTab(fallback, remaining)
    }

    private fun activateMiniTab(target: MiniBrowserTabItem, updatedTabs: List<MiniBrowserTabItem>) {
        cancelWatchdog()
        val hasWeb = target.url.isNotBlank() && !UrlUtils.isStartPage(target.url)
        if (!hasWeb) {
            pendingLoadUrl.set(null)
            uiState.update { state ->
                state.copy(
                    miniBrowser = state.miniBrowser.copy(
                        isSheetVisible = true,
                        hasActiveSession = false,
                        url = "",
                        title = "Mini Browser",
                        isIncognito = target.isIncognito,
                        isDesktopMode = target.isDesktopMode,
                        isLoading = false,
                        progress = 0,
                        canGoBack = false,
                        canGoForward = false,
                        findVisible = false,
                        findQuery = "",
                        findMatchIndex = 0,
                        findTotalMatches = 0,
                        isBookmarked = false,
                        miniTabs = updatedTabs,
                        activeMiniTabId = target.id
                    )
                )
            }
            return
        }

        val incognitoChanged = lastLoadedSessionUrl != null && lastLoadedSessionIncognito != target.isIncognito
        val urlMatchesSession = !incognitoChanged && lastLoadedSessionUrl == target.url
        if (incognitoChanged) {
            _miniCommands.tryEmit(MiniWebCommand.Destroy)
        }
        lastLoadedSessionUrl = target.url
        lastLoadedSessionIncognito = target.isIncognito
        if (!urlMatchesSession) {
            pendingLoadUrl.set(target.url)
        }
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isSheetVisible = true,
                    hasActiveSession = true,
                    url = target.url,
                    title = target.title,
                    isIncognito = target.isIncognito,
                    isDesktopMode = target.isDesktopMode,
                    isLoading = !urlMatchesSession,
                    progress = if (urlMatchesSession) 100 else 12,
                    canGoBack = urlMatchesSession && state.miniBrowser.canGoBack,
                    canGoForward = urlMatchesSession && state.miniBrowser.canGoForward,
                    findVisible = false,
                    findQuery = "",
                    findMatchIndex = 0,
                    findTotalMatches = 0,
                    miniTabs = updatedTabs,
                    activeMiniTabId = target.id
                )
            )
        }
        refreshBookmarkState(target.url)
        if (!urlMatchesSession) {
            armWatchdog()
            _miniCommands.tryEmit(MiniWebCommand.LoadUrl(target.url))
        }
    }

    fun togglePinned() = setPinned(!uiState.value.miniBrowser.isPinned)

    fun setPinned(pinned: Boolean) {
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isPinned = pinned,
                    isSheetVisible = if (pinned) true else state.miniBrowser.isSheetVisible
                )
            )
        }
    }

    fun minimizeSheet() {
        uiState.update { state ->
            if (!state.miniBrowser.isSheetVisible) state
            else state.copy(miniBrowser = state.miniBrowser.copy(isSheetVisible = false, isPinned = false))
        }
    }

    fun closeAndDestroy() {
        cancelWatchdog()
        pendingLoadUrl.set(null)
        lastRecordedMiniHistoryUrl = null
        lastLoadedSessionUrl = null
        uiState.update { state ->
            state.copy(miniBrowser = MiniBrowserUiState())
        }
        _miniCommands.tryEmit(MiniWebCommand.Destroy)
    }

    fun resetToStartWorkspace() {
        cancelWatchdog()
        pendingLoadUrl.set(null)
        lastRecordedMiniHistoryUrl = null
        val cur = uiState.value.miniBrowser
        val freshId = newTabId()
        val freshTab = MiniBrowserTabItem(
            id = freshId,
            url = "",
            title = "New Tab",
            isIncognito = cur.isIncognito,
            isDesktopMode = cur.isDesktopMode
        )
        uiState.update { state ->
            state.copy(
                miniBrowser = MiniBrowserUiState(
                    isSheetVisible = true,
                    hasActiveSession = false,
                    isIncognito = state.miniBrowser.isIncognito,
                    isDesktopMode = state.miniBrowser.isDesktopMode,
                    isPinned = state.miniBrowser.isPinned,
                    isExpandedHeight = state.miniBrowser.isExpandedHeight,
                    heightMode = state.miniBrowser.heightMode,
                    miniTabs = listOf(freshTab),
                    activeMiniTabId = freshId
                )
            )
        }
    }

    fun toggleExpandedHeight() = setHeightMode(uiState.value.miniBrowser.heightMode.next())

    fun setHeightMode(mode: MiniBrowserHeightMode) {
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    heightMode = mode,
                    isExpandedHeight = mode != MiniBrowserHeightMode.COMPACT
                )
            )
        }
    }

    fun toggleDesktopMode() {
        val next = !uiState.value.miniBrowser.isDesktopMode
        val active = uiState.value.miniBrowser.hasActiveSession
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isDesktopMode = next,
                    isLoading = active,
                    progress = if (active) 12 else 0
                )
            )
        }
        syncActiveTabSnapshot()
        if (active) armWatchdog()
        _miniCommands.tryEmit(MiniWebCommand.SetDesktopMode(next))
    }

    fun toggleFindInPage(visible: Boolean) {
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    findVisible = visible,
                    findQuery = if (visible) state.miniBrowser.findQuery else "",
                    findMatchIndex = if (visible) state.miniBrowser.findMatchIndex else 0,
                    findTotalMatches = if (visible) state.miniBrowser.findTotalMatches else 0
                )
            )
        }
        if (!visible) _miniCommands.tryEmit(MiniWebCommand.ClearFind)
    }

    fun updateFindQuery(query: String) {
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    findQuery = query,
                    findMatchIndex = if (query.isBlank()) 0 else state.miniBrowser.findMatchIndex,
                    findTotalMatches = if (query.isBlank()) 0 else state.miniBrowser.findTotalMatches
                )
            )
        }
        if (query.isBlank()) _miniCommands.tryEmit(MiniWebCommand.ClearFind)
        else _miniCommands.tryEmit(MiniWebCommand.FindAll(query))
    }

    fun findNextMatch(forward: Boolean) {
        if (uiState.value.miniBrowser.findQuery.isNotBlank()) {
            _miniCommands.tryEmit(MiniWebCommand.FindNext(forward))
        }
    }

    fun toggleBookmarkCurrentPage() {
        val mini = uiState.value.miniBrowser
        val url = mini.url.takeIf { mini.hasActiveSession && !UrlUtils.isStartPage(it) } ?: return
        val title = displayTitleFor(url, mini.title)
        scope.launch {
            val saved = repository.toggleBookmark(title, url)
            uiState.update { state ->
                state.copy(
                    miniBrowser = state.miniBrowser.copy(isBookmarked = saved),
                    statusBanner = if (saved) "Saved to Bookmarks" else "Removed from Bookmarks"
                )
            }
        }
    }

    fun setIncognito(enabled: Boolean) {
        val current = uiState.value.miniBrowser
        if (current.isIncognito == enabled) return
        if (current.hasActiveSession) {
            _miniCommands.tryEmit(MiniWebCommand.Destroy)
            pendingLoadUrl.set(current.url.takeIf { !UrlUtils.isStartPage(it) })
        }
        lastLoadedSessionIncognito = enabled
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isIncognito = enabled,
                    canGoBack = false,
                    canGoForward = false
                )
            )
        }
        syncActiveTabSnapshot()
        val targetUrl = current.url.takeIf { current.hasActiveSession && !UrlUtils.isStartPage(it) }
        if (targetUrl != null) {
            lastLoadedSessionUrl = targetUrl
            armWatchdog()
            _miniCommands.tryEmit(MiniWebCommand.LoadUrl(targetUrl))
        }
    }

    fun submitOmnibox(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return
        val resolved = UrlUtils.resolveInputToUrl(trimmed, uiState.value.preferences.searchEngine)
        if (UrlUtils.isStartPage(resolved)) resetToStartWorkspace() else loadUrl(resolved)
    }

    fun loadUrl(url: String, isIncognitoOverride: Boolean? = null) {
        val clean = url.trim()
        if (clean.isBlank() || UrlUtils.isStartPage(clean)) return
        val current = uiState.value.miniBrowser
        val resolvedIncognito = isIncognitoOverride ?: current.isIncognito
        val (tabs, activeId) = ensureMiniTabsInitialized(current)
        val incognitoChanged = lastLoadedSessionUrl != null && lastLoadedSessionIncognito != resolvedIncognito
        if (incognitoChanged) {
            _miniCommands.tryEmit(MiniWebCommand.Destroy)
        }
        pendingLoadUrl.set(clean)
        lastLoadedSessionUrl = clean
        lastLoadedSessionIncognito = resolvedIncognito
        val updatedTabs = tabs.map { tab ->
            if (tab.id != activeId) tab
            else tab.copy(url = clean, title = displayTitleFor(clean), isIncognito = resolvedIncognito)
        }
        uiState.update { state ->
            state.copy(
                miniBrowser = state.miniBrowser.copy(
                    isSheetVisible = true,
                    hasActiveSession = true,
                    url = clean,
                    title = displayTitleFor(clean),
                    isIncognito = resolvedIncognito,
                    isLoading = true,
                    progress = 12,
                    miniTabs = updatedTabs,
                    activeMiniTabId = activeId
                )
            )
        }
        refreshBookmarkState(clean)
        armWatchdog()
        _miniCommands.tryEmit(MiniWebCommand.LoadUrl(clean))
    }

    fun reloadOrStop() {
        val cur = uiState.value.miniBrowser
        if (!cur.hasActiveSession) return
        if (cur.isLoading) {
            cancelWatchdog()
            uiState.update { it.copy(miniBrowser = it.miniBrowser.copy(isLoading = false, progress = 100)) }
            _miniCommands.tryEmit(MiniWebCommand.StopLoading)
        } else {
            uiState.update { it.copy(miniBrowser = it.miniBrowser.copy(isLoading = true, progress = 10)) }
            armWatchdog()
            _miniCommands.tryEmit(MiniWebCommand.Reload)
        }
    }

    fun goBack() {
        val cur = uiState.value.miniBrowser
        if (!cur.hasActiveSession) return
        if (cur.canGoBack) _miniCommands.tryEmit(MiniWebCommand.GoBack)
        else closeMiniTab(cur.activeMiniTabId)
    }

    fun goForward() {
        if (uiState.value.miniBrowser.canGoForward) _miniCommands.tryEmit(MiniWebCommand.GoForward)
    }

    fun loadTabIntoMini(tabId: String) {
        val tab = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (UrlUtils.isStartPage(tab.url)) return
        loadUrl(tab.url, tab.isIncognito)
    }

    fun pullActiveMainTabToMini() {
        val active = uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url)) return
        loadUrl(active.url, active.isIncognito)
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
                closeMiniTab(mini.activeMiniTabId)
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
        onOpenInNewMainTab(miniUrl, isPrivate)
        if (mini.miniTabs.size > 1) closeMiniTab(mini.activeMiniTabId) else closeAndDestroy()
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
