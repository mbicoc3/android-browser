package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.core.common.SearchEngine
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.DEFAULT_SPEED_DIAL_COLLECTIONS
import com.example.core.datastore.StartBackgroundMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.ui.BrowserOmniboxBar
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.OmniboxMultiPurposeCallbacks
import com.example.feature.browser.ui.StartPageContent
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w390dp-h844dp-mdpi")
class UrlBarSmoothnessTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val noopOmniboxCallbacks = OmniboxMultiPurposeCallbacks(
        onPasteAndGo = {},
        onCopyCurrentUrl = {},
        onDownloadCurrentUrl = {},
        onShareCurrentUrl = {},
        onInspectSiteData = {},
        onFindInPage = {},
        onToggleDesktopMode = {},
        onPinToHome = {},
        onOpenInPrivateTab = {},
        onSearchWithEngine = { _, _ -> },
        onLocalMatchClick = {},
        onSuggestionClick = {},
        onFillOmniboxText = {},
        onCopyText = {},
        onExecuteSlashCommand = {}
    )

    @Test
    fun startPage_focusAndBlur_glidesSearchPillSmoothlyAndReturns() {
        var focusedState by mutableStateOf(false)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                Box(modifier = Modifier.size(width = 390.dp, height = 844.dp)) {
                    StartPageContent(
                        isIncognito = false,
                        themeMode = AppThemeMode.LIGHT,
                        backgroundMode = StartBackgroundMode.SOLID,
                        wallpaperUri = "",
                        searchEngine = SearchEngine.DUCKDUCKGO,
                        blockTrackers = true,
                        omniboxText = "",
                        isOmniboxFocused = focusedState,
                        cursorEndRequestId = 0,
                        suggestions = emptyList(),
                        localMatches = emptyList(),
                        speedDialItems = emptyList(),
                        collectionNames = DEFAULT_SPEED_DIAL_COLLECTIONS,
                        focusRequester = remember { FocusRequester() },
                        bottomBarPadding = 56.dp,
                        onOmniboxTextChange = {},
                        onOmniboxFocusChange = { focusedState = it },
                        onSubmitSearch = {},
                        onCycleSearchEngine = {},
                        onShortcutClick = {},
                        onAddShortcut = { _, _, _ -> },
                        onEditShortcut = { _, _, _, _ -> },
                        onMoveShortcut = { _, _ -> },
                        onRefreshShortcutIcon = { _, _ -> },
                        onDeleteShortcut = {},
                        onRenameCollection = { _, _ -> },
                        onNavigateToRoute = {},
                        multiPurposeCallbacks = noopOmniboxCallbacks
                    )
                }
            }
        }

        val initialTop = composeRule.onNodeWithTag("start_page_search_input").fetchSemanticsNode().boundsInRoot.top
        composeRule.onNodeWithTag("speed_dial_collections_pager").assertIsDisplayed()

        // Focus search bar: smoothly glides upward and fades out Speed Dial pager
        composeRule.runOnIdle { focusedState = true }
        composeRule.waitForIdle()
        val focusedTop = composeRule.onNodeWithTag("start_page_search_input").fetchSemanticsNode().boundsInRoot.top
        assertTrue(
            "Expected search pill to glide up on focus (initial=$initialTop, focused=$focusedTop)",
            focusedTop < initialTop - 100f
        )
        assertTrue(
            "Expected Speed Dial pager to be unmounted once focus transition finishes",
            composeRule.onAllNodesWithTag("speed_dial_collections_pager").fetchSemanticsNodes().isEmpty()
        )

        // Blur search bar: smoothly returns to exact resting position and restores pager
        composeRule.runOnIdle { focusedState = false }
        composeRule.waitForIdle()
        val returnedTop = composeRule.onNodeWithTag("start_page_search_input").fetchSemanticsNode().boundsInRoot.top
        assertTrue(
            "Expected search pill to return to initial Y (initial=$initialTop, returned=$returnedTop)",
            kotlin.math.abs(returnedTop - initialTop) <= 1f
        )
        composeRule.onNodeWithTag("speed_dial_collections_pager").assertIsDisplayed()
    }

    @Test
    fun browserOmnibox_expandsSuggestionPanelSmoothlyOnFocus() {
        var focused by mutableStateOf(false)
        val tab = BrowserTabModel(
            id = "tab_1",
            title = "Example",
            url = "https://example.com/article"
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserOmniboxBar(
                    activeTab = tab,
                    omniboxText = tab.url,
                    isOmniboxFocused = focused,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = SearchEngine.DUCKDUCKGO,
                    suggestions = if (focused) listOf("example news", "example docs") else emptyList(),
                    localMatches = emptyList(),
                    focusRequester = remember { FocusRequester() },
                    onTextChange = {},
                    onFocusChange = { focused = it },
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onReloadOrStop = {},
                    multiPurposeCallbacks = noopOmniboxCallbacks,
                    pageMenuCallbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {}
                    )
                )
            }
        }

        assertTrue(composeRule.onAllNodesWithTag("omnibox_quick_action_strip").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("omnibox_input").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("omnibox_quick_action_strip").assertIsDisplayed()
    }
}
