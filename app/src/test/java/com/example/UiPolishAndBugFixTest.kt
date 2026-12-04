package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.ClipboardManager as ComposeClipboardManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import com.example.core.common.OrbitClipboardHelper
import com.example.core.common.SearchEngine
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.bookmarks.ui.AddBookmarkDialog
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.ui.BrowserOmniboxBar
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.OmniboxMultiPurposeCallbacks
import com.example.feature.browser.ui.StartPageContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UiPolishAndBugFixTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `clipboardHelper checks availability via metadata without reading compose getText`() {
        val context = composeRule.activity
        val androidClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        androidClipboard.setPrimaryClip(ClipData.newPlainText("url", "https://example.org"))

        var getTextInvocations = 0
        val spyComposeClipboard = object : ComposeClipboardManager {
            override fun setText(annotatedString: AnnotatedString) = Unit
            override fun getText(): AnnotatedString? {
                getTextInvocations++
                return AnnotatedString("https://example.org")
            }

            override fun hasText(): Boolean = true
        }

        assertTrue(OrbitClipboardHelper.hasClipboardText(context, spyComposeClipboard))
        assertEquals(
            "Checking clipboard availability must not invoke getText() during composition",
            0,
            getTextInvocations
        )

        val clip = OrbitClipboardHelper.readClipboardText(context, spyComposeClipboard)
        assertEquals("https://example.org", clip)
        assertEquals(1, getTextInvocations)

        androidClipboard.clearPrimaryClip()
        val emptySpy = object : ComposeClipboardManager {
            override fun setText(annotatedString: AnnotatedString) = Unit
            override fun getText(): AnnotatedString? = null
            override fun hasText(): Boolean = false
        }
        assertFalse(OrbitClipboardHelper.hasClipboardText(context, emptySpy))
    }

    @Test
    fun `omniboxBar shows stop semantics while loading and supports showProgressBar toggle`() {
        var tab by mutableStateOf(
            BrowserTabModel(
                id = "tab-1",
                title = "Orbit",
                url = "https://example.com",
                isLoading = true,
                progress = 45
            )
        )
        var showBar by mutableStateOf(false)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val focusRequester = remember { FocusRequester() }
                BrowserOmniboxBar(
                    activeTab = tab,
                    omniboxText = tab.url,
                    isOmniboxFocused = false,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = SearchEngine.DUCKDUCKGO,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    focusRequester = focusRequester,
                    onTextChange = {},
                    onFocusChange = {},
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onReloadOrStop = {},
                    multiPurposeCallbacks = emptyMultiPurposeCallbacks(),
                    pageMenuCallbacks = emptyPageMenuCallbacks(),
                    applyStatusBarPadding = false,
                    showProgressBar = showBar
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stop loading").assertIsDisplayed()
        composeRule.onAllNodesWithTag("browser_page_progress_bar").assertCountEquals(0)

        composeRule.runOnUiThread {
            showBar = true
            tab = tab.copy(isLoading = false, progress = 100)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Reload").assertIsDisplayed()
    }

    @Test
    fun `addBookmarkDialog validates url and normalizes scheme on save`() {
        var savedTitle = ""
        var savedUrl = ""
        var savedFolder = ""

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                AddBookmarkDialog(
                    onDismiss = {},
                    onConfirm = { title, url, folder ->
                        savedTitle = title
                        savedUrl = url
                        savedFolder = folder
                    }
                )
            }
        }

        composeRule.onNodeWithTag("bookmark_save_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("bookmark_title_input").performTextInput("GitHub")
        composeRule.onNodeWithTag("bookmark_url_input").performTextInput("not a valid url")
        composeRule.onNodeWithTag("bookmark_url_error").assertIsDisplayed()
        composeRule.onNodeWithTag("bookmark_save_button").assertIsNotEnabled()

        composeRule.onNodeWithTag("bookmark_url_input").performTextReplacement("github.com")
        composeRule.onNodeWithTag("bookmark_save_button").assertIsEnabled().performClick()

        assertEquals("GitHub", savedTitle)
        assertEquals("https://github.com", savedUrl)
        assertEquals("General", savedFolder)
    }

    @Test
    fun `startPageContent renders stealth incognito controls over light solid background`() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                val focusRequester = remember { FocusRequester() }
                StartPageContent(
                    isIncognito = true,
                    themeMode = AppThemeMode.LIGHT,
                    backgroundMode = StartBackgroundMode.SOLID,
                    wallpaperUri = "",
                    searchEngine = SearchEngine.DUCKDUCKGO,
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
                    onCycleSearchEngine = {},
                    onShortcutClick = {},
                    onAddShortcut = { _, _, _ -> },
                    onEditShortcut = { _, _, _, _ -> },
                    onMoveShortcut = { _, _ -> },
                    onRefreshShortcutIcon = { _, _ -> },
                    onDeleteShortcut = {},
                    onRenameCollection = { _, _ -> },
                    onNavigateToRoute = {},
                    multiPurposeCallbacks = emptyMultiPurposeCallbacks()
                )
            }
        }

        composeRule.onNodeWithTag("start_status_pill").assertIsDisplayed()
        composeRule.onNodeWithText("Private").assertIsDisplayed()
        composeRule.onNodeWithTag("start_page_search_input").assertIsDisplayed()
    }

    private fun emptyMultiPurposeCallbacks() = OmniboxMultiPurposeCallbacks(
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

    private fun emptyPageMenuCallbacks() = BrowserPageMenuCallbacks(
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
