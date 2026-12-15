package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.core.common.SearchEngine
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.ui.BrowserOmniboxBar
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.FloatingStartSearchPill
import com.example.feature.browser.ui.OmniboxMultiPurposeCallbacks
import com.example.feature.browser.ui.StartPageContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StartHeaderAndEngineIconTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun startPageHeader_togglesIncognitoMode_andNotSearchEngine() {
        var isIncognito by mutableStateOf(false)
        var cycledEngine = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                val focusRequester = remember { FocusRequester() }
                StartPageContent(
                    isIncognito = isIncognito,
                    themeMode = AppThemeMode.LIGHT,
                    backgroundMode = StartBackgroundMode.SOLID,
                    wallpaperUri = "",
                    searchEngine = SearchEngine.GOOGLE,
                    blockTrackers = true,
                    omniboxText = "",
                    isOmniboxFocused = false,
                    cursorEndRequestId = 0,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    speedDialItems = emptyList(),
                    collectionNames = listOf("Quick Access", "Work & Dev", "Media & Social", "Saved"),
                    focusRequester = focusRequester,
                    onOmniboxTextChange = {},
                    onOmniboxFocusChange = {},
                    onSubmitSearch = {},
                    onCycleSearchEngine = { cycledEngine = true },
                    onToggleIncognito = { isIncognito = !isIncognito },
                    onSelectSearchEngine = {},
                    onShortcutClick = {},
                    onAddShortcut = { _, _, _ -> },
                    onEditShortcut = { _, _, _, _ -> },
                    onMoveShortcut = { _, _ -> },
                    onRefreshShortcutIcon = { _, _ -> },
                    onDeleteShortcut = {},
                    onRenameCollection = { _, _ -> },
                    onNavigateToRoute = {},
                    multiPurposeCallbacks = emptyMultiCallbacks()
                )
            }
        }

        // Standard mode shows quick "Incognito" toggle pill next to top user button
        composeRule.onNodeWithTag("start_avatar_button").assertIsDisplayed()
        composeRule.onNodeWithTag("start_status_pill").assertIsDisplayed()
        composeRule.onNodeWithText("Incognito").assertIsDisplayed()

        // Tapping toggle switches to Incognito ("Private") without cycling search engine
        composeRule.onNodeWithTag("start_status_pill").performClick()
        composeRule.waitForIdle()
        assertTrue(isIncognito)
        assertEquals(false, cycledEngine)
        composeRule.onNodeWithText("Private").assertIsDisplayed()

        // Active search engine icon remains clearly shown inside the search bar even in Private mode
        composeRule.onNodeWithContentDescription("Search engine: Google").assertIsDisplayed()
    }

    @Test
    fun startSearchPill_showsActiveSearchEngineIcon_andAllowsOneTapSelection() {
        var activeEngine by mutableStateOf(SearchEngine.DUCKDUCKGO)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val focusRequester = remember { FocusRequester() }
                FloatingStartSearchPill(
                    query = "",
                    isFocused = false,
                    cursorEndRequestId = 0,
                    isIncognito = false,
                    isDarkTheme = true,
                    searchEngine = activeEngine,
                    focusRequester = focusRequester,
                    onTextChange = {},
                    onFocusChange = {},
                    onSubmit = {},
                    onEngineIconClick = {},
                    onSelectSearchEngine = { activeEngine = it },
                    onPasteAndGo = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Search engine: DuckDuckGo").assertIsDisplayed()
        composeRule.onNodeWithTag("start_search_engine_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("start_search_engine_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("start_search_engine_option_brave").performClick()
        composeRule.waitForIdle()

        assertEquals(SearchEngine.BRAVE, activeEngine)
        composeRule.onNodeWithContentDescription("Search engine: Brave Search").assertIsDisplayed()
    }

    @Test
    fun webOmniboxBar_showsSearchEngineIconWhenFocused_andSiteDataWhenViewingPage() {
        var isFocused by mutableStateOf(false)
        var selectedEngine by mutableStateOf(SearchEngine.STARTPAGE)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                val focusRequester = remember { FocusRequester() }
                BrowserOmniboxBar(
                    activeTab = BrowserTabModel(
                        id = "tab-1",
                        url = "https://kotlinlang.org/docs",
                        title = "Kotlin Docs"
                    ),
                    omniboxText = "",
                    isOmniboxFocused = isFocused,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = selectedEngine,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    focusRequester = focusRequester,
                    onTextChange = {},
                    onFocusChange = { isFocused = it },
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onReloadOrStop = {},
                    multiPurposeCallbacks = emptyMultiCallbacks(),
                    pageMenuCallbacks = emptyPageCallbacks(),
                    onInspectSiteData = {},
                    onSelectSearchEngine = { selectedEngine = it }
                )
            }
        }

        // Viewing page unfocused preserves site-data inspect button
        composeRule.onNodeWithTag("omnibox_site_data_button").assertIsDisplayed()

        // Focusing search bar displays active Search Engine icon & selector
        composeRule.runOnIdle { isFocused = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("omnibox_search_engine_icon", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Search engine: Startpage").assertIsDisplayed()
        composeRule.onNodeWithTag("omnibox_search_engine_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("omnibox_search_engine_option_bing").performClick()
        composeRule.waitForIdle()

        assertEquals(SearchEngine.BING, selectedEngine)
    }

    private fun emptyMultiCallbacks() = OmniboxMultiPurposeCallbacks(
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

    private fun emptyPageCallbacks() = BrowserPageMenuCallbacks(
        onToggleBookmark = {},
        onShare = {},
        onQuickShare = {},
        onToggleDesktopMode = {},
        onAddToSpeedDial = {},
        onFindInPage = {},
        onSaveOffline = {},
        onOpenSiteData = {}
    )
}
