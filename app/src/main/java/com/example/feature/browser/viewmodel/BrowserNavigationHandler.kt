package com.example.feature.browser.viewmodel

import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.DohProvider
import com.example.core.network.NetworkClientFactory
import com.example.core.network.OrbitSiteUnblockManager
import com.example.core.webengine.HttpsFirstPolicy
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.repository.BrowserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles active-tab omnibox input/suggestions, navigation commands,
 * back/forward/home/reload flows, find-in-page, bookmarks, desktop mode,
 * and quick Site Unblock retry controls.
 */
internal class BrowserNavigationHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val repository: BrowserRepository,
    private val siteUnblockManager: OrbitSiteUnblockManager?,
    private val pendingLoadUrls: ConcurrentHashMap<String, String>,
    private val discardSavedStateTabs: MutableSet<String>,
    private val callbackHandler: BrowserWebCallbackHandler,
    private val persistTabById: (String) -> Unit,
    private val onEmitWebCommand: (WebCommand) -> Unit
) {

    private var suggestionsJob: Job? = null

    fun onOmniboxTextChanged(text: String) {
        uiState.update { it.copy(omniboxText = text) }
        suggestionsJob?.cancel()
        val trimmed = text.trim()
        if (trimmed.length < 2 || trimmed.startsWith("/")) {
            uiState.update { it.copy(suggestions = emptyList(), localMatches = emptyList()) }
            return
        }
        suggestionsJob = scope.launch {
            delay(75)
            val local = repository.searchLocalMatches(trimmed)
            uiState.update { it.copy(localMatches = local) }
            delay(125)
            val results = repository.fetchSearchSuggestions(trimmed)
            uiState.update { it.copy(suggestions = results) }
        }
    }

    fun onOmniboxFocusChanged(focused: Boolean) {
        val currentUrl = uiState.value.activeTab?.url.orEmpty()
        val isStart = UrlUtils.isStartPage(currentUrl)
        uiState.update { state ->
            if (focused) {
                if (state.isOmniboxFocused) {
                    state
                } else {
                    state.copy(
                        isOmniboxFocused = true,
                        omniboxText = if (isStart) state.omniboxText else currentUrl
                    )
                }
            } else {
                if (!state.isOmniboxFocused) {
                    state
                } else {
                    state.copy(
                        isOmniboxFocused = false,
                        omniboxText = if (isStart) state.omniboxText else currentUrl,
                        suggestions = emptyList(),
                        localMatches = emptyList()
                    )
                }
            }
        }
    }

    fun editCurrentUrlInOmnibox() {
        val currentUrl = uiState.value.activeTab?.url.orEmpty()
        if (UrlUtils.isStartPage(currentUrl)) return
        uiState.update { state ->
            state.copy(
                isOmniboxFocused = true,
                omniboxText = currentUrl,
                omniboxCursorEndRequestId = state.omniboxCursorEndRequestId + 1
            )
        }
    }

    fun fillOmniboxWithCursorAtEnd(text: String) {
        uiState.update { state ->
            state.copy(
                omniboxText = text,
                omniboxCursorEndRequestId = state.omniboxCursorEndRequestId + 1
            )
        }
        onOmniboxTextChanged(text)
    }

    fun submitOmnibox(
        rawInput: String = uiState.value.omniboxText,
        engineOverride: SearchEngine? = null
    ) {
        val engine = engineOverride ?: uiState.value.preferences.searchEngine
        val resolvedUrl = UrlUtils.resolveInputToUrl(rawInput, engine)
        loadUrlInActiveTab(resolvedUrl)
    }

    fun loadUrlInActiveTab(rawUrl: String) {
        val activeTab = uiState.value.activeTab ?: return
        val httpsFirstEnabled = uiState.value.preferences.httpsFirstMode
        val upgradedUrl = HttpsFirstPolicy.resolveNavigationUpgrade(
            tabId = activeTab.id,
            rawUrl = rawUrl,
            httpsFirstEnabled = httpsFirstEnabled,
            isRedirect = false
        )
        val url = upgradedUrl ?: rawUrl
        val goingToStart = UrlUtils.isStartPage(url)
        uiState.update { state ->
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
            onEmitWebCommand(WebCommand.DestroyTab(activeTab.id))
        } else {
            val leavingStartWithoutBackHistory =
                UrlUtils.isStartPage(activeTab.url) && activeTab.backToWebUrl == null
            if (leavingStartWithoutBackHistory) {
                discardSavedStateTabs.add(activeTab.id)
            } else {
                discardSavedStateTabs.remove(activeTab.id)
            }
            pendingLoadUrls[activeTab.id] = url
            onEmitWebCommand(WebCommand.LoadUrl(activeTab.id, url))
        }
        persistTabById(activeTab.id)
    }

    fun prepareExtensionTabNavigation(tabId: String, url: String): Boolean {
        val targetUrl = url.trim().ifBlank { return false }
        val existing = uiState.value.tabs.firstOrNull { it.id == tabId } ?: return false
        val goingToStart = UrlUtils.isStartPage(targetUrl)
        uiState.update { state ->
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
            onEmitWebCommand(WebCommand.DestroyTab(tabId))
        } else {
            pendingLoadUrls[tabId] = targetUrl
            onEmitWebCommand(WebCommand.LoadUrl(tabId, targetUrl))
        }
        return true
    }

    fun goBack(): Boolean {
        val active = uiState.value.activeTab ?: return false
        return if (!UrlUtils.isStartPage(active.url) && active.canGoBack) {
            onEmitWebCommand(WebCommand.GoBack(active.id))
            true
        } else if (!UrlUtils.isStartPage(active.url)) {
            discardSavedStateTabs.remove(active.id)
            uiState.update { state ->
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
            onEmitWebCommand(WebCommand.HibernateTab(active.id))
            persistTabById(active.id)
            true
        } else if (active.backToWebUrl != null) {
            discardSavedStateTabs.remove(active.id)
            val restoreUrl = active.backToWebUrl
            val restoreTitle = active.backToWebTitle?.takeIf { it.isNotBlank() }
                ?: UrlUtils.extractHost(restoreUrl)
            uiState.update { state ->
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
        val active = uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url) && active.forwardToWebUrl != null) {
            discardSavedStateTabs.remove(active.id)
            val restoreUrl = active.forwardToWebUrl
            val restoreTitle = active.forwardToWebTitle?.takeIf { it.isNotBlank() }
                ?: UrlUtils.extractHost(restoreUrl)
            uiState.update { state ->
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
            onEmitWebCommand(WebCommand.GoForward(active.id))
        }
    }

    fun reloadOrStop() {
        val active = uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url)) return
        if (active.isLoading) {
            uiState.update { state ->
                state.copy(
                    tabs = state.tabs.map { tab ->
                        if (tab.id == active.id) tab.copy(isLoading = false, progress = 100) else tab
                    }
                )
            }
            callbackHandler.cancelLoadingWatchdog(active.id)
            onEmitWebCommand(WebCommand.StopLoading(active.id))
        } else {
            uiState.update { state ->
                state.copy(
                    blockedSiteHint = if (state.blockedSiteHint?.tabId == active.id) null else state.blockedSiteHint,
                    tabs = state.tabs.map { tab ->
                        if (tab.id == active.id) tab.copy(isLoading = true, progress = 8) else tab
                    }
                )
            }
            callbackHandler.armLoadingWatchdog(active.id)
            onEmitWebCommand(WebCommand.Reload(active.id))
        }
    }

    fun hardReload() {
        val active = uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url)) return
        uiState.update { state ->
            state.copy(
                blockedSiteHint = if (state.blockedSiteHint?.tabId == active.id) null else state.blockedSiteHint,
                tabs = state.tabs.map { tab ->
                    if (tab.id == active.id) tab.copy(isLoading = true, progress = 8) else tab
                }
            )
        }
        callbackHandler.armLoadingWatchdog(active.id)
        onEmitWebCommand(WebCommand.Reload(active.id, bypassCache = true))
    }

    fun goHome() {
        val active = uiState.value.activeTab ?: return
        val homeUrl = uiState.value.preferences.homepageUrl
        if (!UrlUtils.isStartPage(homeUrl)) {
            loadUrlInActiveTab(homeUrl)
            return
        }
        if (UrlUtils.isStartPage(active.url)) return

        discardSavedStateTabs.remove(active.id)
        uiState.update { state ->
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
        onEmitWebCommand(WebCommand.HibernateTab(active.id))
        persistTabById(active.id)
    }

    fun toggleDesktopModeForActiveTab() {
        val active = uiState.value.activeTab ?: return
        uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.id == active.id) tab.copy(isDesktopMode = !tab.isDesktopMode) else tab
                }
            )
        }
        persistTabById(active.id)
    }

    fun toggleCurrentBookmark() {
        val active = uiState.value.activeTab ?: return
        if (UrlUtils.isStartPage(active.url)) return
        scope.launch {
            val saved = repository.toggleBookmark(active.title, active.url)
            uiState.update {
                it.copy(statusBanner = if (saved) "Saved to Bookmarks" else "Removed from Bookmarks")
            }
        }
    }

    fun toggleFindInPage(visible: Boolean) {
        val activeId = uiState.value.activeTabId
        uiState.update {
            it.copy(
                findInPageVisible = visible,
                findInPageQuery = if (visible) it.findInPageQuery else "",
                findMatchIndex = 0,
                findTotalMatches = 0
            )
        }
        if (!visible && activeId.isNotBlank()) {
            onEmitWebCommand(WebCommand.ClearMatches(activeId))
        }
    }

    fun updateFindQuery(query: String) {
        val activeId = uiState.value.activeTabId
        uiState.update { it.copy(findInPageQuery = query) }
        if (activeId.isNotBlank()) {
            onEmitWebCommand(WebCommand.FindAll(activeId, query))
        }
    }

    fun findNextMatch(forward: Boolean) {
        val activeId = uiState.value.activeTabId
        if (activeId.isNotBlank()) {
            onEmitWebCommand(WebCommand.FindNext(activeId, forward))
        }
    }

    fun toggleSiteUnblockQuick(enabled: Boolean) {
        val targetMode = if (enabled) SiteUnblockMode.DOH_AND_DPI else SiteUnblockMode.OFF
        siteUnblockManager?.applyMode(targetMode)
        scope.launch {
            repository.setSiteUnblockMode(targetMode)
        }
        uiState.update {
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
        val hint = uiState.value.blockedSiteHint ?: return
        val currentMode = uiState.value.preferences.siteUnblockMode
        val currentDoh = uiState.value.preferences.dohProvider
        val bannerMsg = if (currentMode != SiteUnblockMode.DOH_AND_DPI) {
            siteUnblockManager?.applyMode(SiteUnblockMode.DOH_AND_DPI)
            scope.launch {
                repository.setSiteUnblockMode(SiteUnblockMode.DOH_AND_DPI)
            }
            "Site Unblock enabled · Retrying"
        } else {
            val rotation = listOf(DohProvider.CLOUDFLARE, DohProvider.GOOGLE, DohProvider.QUAD9, DohProvider.ADGUARD)
            val nextIdx = (rotation.indexOf(currentDoh) + 1) % rotation.size
            val nextProvider = rotation[nextIdx]
            NetworkClientFactory.setDohProvider(nextProvider)
            scope.launch {
                repository.setDohProvider(nextProvider)
            }
            "Switched to ${nextProvider.displayName} · Retrying"
        }

        uiState.update { state ->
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
        onEmitWebCommand(WebCommand.LoadUrl(hint.tabId, hint.url))
    }
}
