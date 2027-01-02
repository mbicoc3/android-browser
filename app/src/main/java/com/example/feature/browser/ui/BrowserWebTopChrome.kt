package com.example.feature.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.Dp
import com.example.core.common.UrlUtils
import com.example.core.navigation.BrowserRoutes
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.extensions.model.InstalledExtensionUi

@Composable
internal fun BrowserWebTopChrome(
    activeTab: BrowserTabModel,
    state: BrowserUiState,
    omniboxPanelMaxHeight: Dp,
    isQuickPanelOpen: Boolean,
    omniboxFocusRequester: FocusRequester,
    focusManager: FocusManager,
    viewModel: BrowserViewModel,
    multiPurposeCallbacks: OmniboxMultiPurposeCallbacks,
    pageMenuCallbacks: BrowserPageMenuCallbacks,
    enabledExtensions: List<InstalledExtensionUi> = emptyList(),
    onCloseQuickPanel: () -> Unit,
    onToggleQuickPanel: () -> Unit,
    onBeforeTabLeave: () -> Unit,
    onOpenTabs: () -> Unit,
    onNavigateToRoute: (String) -> Unit,
    onSelectSearchEngine: ((com.example.core.common.SearchEngine) -> Unit)? = null,
    onDirectImageDownload: (url: String, mimeType: String?) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        BrowserOmniboxBar(
            activeTab = activeTab,
            omniboxText = state.omniboxText,
            isOmniboxFocused = state.isOmniboxFocused,
            cursorEndRequestId = state.omniboxCursorEndRequestId,
            omniboxPanelMaxHeight = omniboxPanelMaxHeight,
            isQuickPanelOpen = isQuickPanelOpen,
            isBookmarked = state.isCurrentUrlBookmarked,
            lastShareComponent = state.preferences.lastShareComponent,
            lastShareAppLabel = state.preferences.lastShareAppLabel,
            activeSearchEngine = state.preferences.searchEngine,
            suggestions = state.suggestions,
            localMatches = state.localMatches,
            focusRequester = omniboxFocusRequester,
            onTextChange = viewModel::onOmniboxTextChanged,
            onFocusChange = { focused ->
                if (focused) onCloseQuickPanel()
                viewModel.onOmniboxFocusChanged(focused)
            },
            onToggleQuickPanel = onToggleQuickPanel,
            onSubmit = {
                onCloseQuickPanel()
                viewModel.submitOmnibox()
                focusManager.clearFocus()
            },
            onSubmitInput = { submittedInput ->
                onCloseQuickPanel()
                viewModel.submitOmnibox(submittedInput)
                focusManager.clearFocus()
            },
            onReloadOrStop = viewModel::reloadOrStop,
            onHardReload = viewModel::hardReload,
            onOpenTabs = {
                onBeforeTabLeave()
                onOpenTabs()
            },
            onSwitchTab = { offset ->
                onBeforeTabLeave()
                viewModel.switchTabByOffset(offset)
            },
            tabsCount = state.tabs.size,
            onInspectSiteData = {
                onBeforeTabLeave()
                onCloseQuickPanel()
                val activeOrigin = UrlUtils.extractOrigin(activeTab.url)
                onNavigateToRoute(BrowserRoutes.siteDataRoute(activeOrigin))
            },
            onDirectImageDownload = {
                val img = activeTab.directImage
                val url = img?.url ?: activeTab.url
                if (url.isNotBlank()) {
                    onCloseQuickPanel()
                    focusManager.clearFocus()
                    onDirectImageDownload(url, img?.mimeType)
                }
            },
            multiPurposeCallbacks = multiPurposeCallbacks,
            pageMenuCallbacks = pageMenuCallbacks,
            enabledExtensions = enabledExtensions,
            miniResumeHost = state.miniBrowser.takeIf { it.hasActiveSession && !it.isSheetVisible }
                ?.url
                ?.let { UrlUtils.extractHost(it).ifBlank { "Mini" } },
            applyStatusBarPadding = false,
            showProgressBar = false,
            showSystemAutofillAction = state.preferences.systemAutofillEnabled &&
                (!activeTab.isIncognito || state.preferences.systemAutofillInPrivateTabs),
            recentlyClosedCount = state.recentlyClosedTabs.size,
            onSelectSearchEngine = onSelectSearchEngine
        )
        AnimatedVisibility(visible = state.findInPageVisible) {
            FindInPageBar(
                query = state.findInPageQuery,
                matchIndex = state.findMatchIndex,
                totalMatches = state.findTotalMatches,
                onQueryChange = viewModel::updateFindQuery,
                onPrevious = { viewModel.findNextMatch(forward = false) },
                onNext = { viewModel.findNextMatch(forward = true) },
                onClose = { viewModel.toggleFindInPage(false) }
            )
        }
    }
}
