package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.example.core.datastore.AppThemeMode
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.theme.OrbitBrowserTheme
import androidx.compose.ui.graphics.Color
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.ContextTargetKind
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.SpeedDialShortcut
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import com.example.feature.browser.ui.MiniBrowserSheetContent
import com.example.feature.browser.ui.WebContextMenuSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MiniBrowserMultitaskTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun registry_includesMiniBrowserTool_whilePreservingExtensionsInTopEight() {
        val quickTools = BrowserToolRegistry.getQuickSheetTools()
        assertTrue(quickTools.any { it.id == BrowserToolRegistry.ACTION_OPEN_MINI_BROWSER })
        assertTrue(quickTools.take(8).any { it.id == "extensions" })
    }

    @Test
    fun miniBrowserStartWorkspace_andRunningTabsStrip_supportQuickMultitasking() {
        val tabs = listOf(
            BrowserTabModel(id = "tab-1", url = "https://developer.android.com/compose", title = "Compose Docs"),
            BrowserTabModel(id = "tab-2", url = "https://kotlinlang.org", title = "Kotlin")
        )
        val speedDial = listOf(
            SpeedDialShortcut(
                id = 1L,
                title = "Wiki",
                url = "https://en.wikipedia.org",
                shortBadge = "W",
                accentColor = Color(0xFF475569)
            )
        )
        var selectedMainTab: String? = null
        var longPressedMiniTab: String? = null
        var createdNewTab = false
        var pulledActive = false
        var toggledIncognito: Boolean? = null
        var loadedUrl: String? = null
        var submittedInput: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(isSheetVisible = true),
                    tabs = tabs,
                    activeTabId = "tab-1",
                    speedDialItems = speedDial,
                    onSubmitOmnibox = { submittedInput = it },
                    onReloadOrStop = {},
                    onToggleHeight = {},
                    onToggleIncognito = { toggledIncognito = it },
                    onSelectMainTab = { selectedMainTab = it },
                    onNewMainTab = { createdNewTab = true },
                    onLoadTabInMini = { longPressedMiniTab = it },
                    onPullActiveTabToMini = { pulledActive = true },
                    onLoadUrlInMini = { loadedUrl = it },
                    onBack = {},
                    onForward = {},
                    onSwapWithMain = {},
                    onPromoteToTab = {},
                    onMinimize = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("mini_browser_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_running_tabs_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_browser_start_workspace").assertIsDisplayed()

        composeRule.onNodeWithTag("mini_running_tab_tab-2").performClick()
        assertEquals("tab-2", selectedMainTab)

        composeRule.onNodeWithTag("mini_running_tab_tab-2").performTouchInput { longClick() }
        assertEquals("tab-2", longPressedMiniTab)

        composeRule.onNodeWithTag("mini_browser_new_tab_button").performClick()
        assertTrue(createdNewTab)

        composeRule.onNodeWithTag("mini_start_incognito_toggle").performClick()
        assertEquals(true, toggledIncognito)

        composeRule.onNodeWithTag("mini_start_load_current").performClick()
        assertTrue(pulledActive)

        composeRule.onNodeWithTag("mini_speed_dial_1").performScrollTo().performClick()
        assertEquals("https://en.wikipedia.org", loadedUrl)

        composeRule.onNodeWithTag("mini_browser_omnibox_input").performClick()
        composeRule.onNodeWithTag("mini_browser_omnibox_input").performTextInput("https://mozilla.org")
        composeRule.onNodeWithTag("mini_browser_omnibox_input").performImeAction()
        assertEquals("https://mozilla.org", submittedInput)
    }

    @Test
    fun miniBrowserActiveWebControls_triggerNavigationSwapPromoteAndMinimize() {
        val tabs = listOf(
            BrowserTabModel(id = "tab-1", url = "https://news.ycombinator.com", title = "HN")
        )
        var heightToggled = false
        var reloaded = false
        var wentBack = false
        var wentForward = false
        var swapped = false
        var promoted = false
        var minimized = false
        var closed = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        url = "https://en.wikipedia.org/wiki/Mozilla",
                        title = "Mozilla",
                        canGoBack = true,
                        canGoForward = true
                    ),
                    tabs = tabs,
                    activeTabId = "tab-1",
                    speedDialItems = emptyList(),
                    onSubmitOmnibox = {},
                    onReloadOrStop = { reloaded = true },
                    onToggleHeight = { heightToggled = true },
                    onToggleIncognito = {},
                    onSelectMainTab = {},
                    onNewMainTab = {},
                    onLoadTabInMini = {},
                    onPullActiveTabToMini = {},
                    onLoadUrlInMini = {},
                    onBack = { wentBack = true },
                    onForward = { wentForward = true },
                    onSwapWithMain = { swapped = true },
                    onPromoteToTab = { promoted = true },
                    onMinimize = { minimized = true },
                    onClose = { closed = true }
                )
            }
        }

        composeRule.onNodeWithTag("mini_browser_web_placeholder").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_browser_reload_button").performClick()
        assertTrue(reloaded)

        composeRule.onNodeWithTag("mini_browser_height_toggle").performClick()
        assertTrue(heightToggled)

        composeRule.onNodeWithTag("mini_browser_back_button").performClick()
        assertTrue(wentBack)

        composeRule.onNodeWithTag("mini_browser_forward_button").performClick()
        assertTrue(wentForward)

        composeRule.onNodeWithTag("mini_browser_swap_button").performClick()
        assertTrue(swapped)

        composeRule.onNodeWithTag("mini_browser_promote_tab_button").performClick()
        assertTrue(promoted)

        composeRule.onNodeWithTag("mini_browser_minimize_button").performClick()
        assertTrue(minimized)

        composeRule.onNodeWithTag("mini_browser_close_button").performClick()
        assertTrue(closed)
    }

    @Test
    fun pageMoreMenu_andWebContextMenu_exposeMiniBrowserEntryPoints() {
        var openedFromPageMenu = false
        var openedUrlFromContext: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.org",
                    isBookmarked = false,
                    isDesktopMode = false,
                    isDirectImage = false,
                    activeSandboxName = null,
                    miniResumeHost = "wikipedia.org",
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onCollectImage = {},
                        onScrapeImages = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {},
                        onOpenSandboxPicker = {},
                        onOpenMiniBrowser = { openedFromPageMenu = true },
                        onOpenExtensions = {}
                    )
                )
                WebContextMenuSheet(
                    target = WebContextMenuTarget(
                        tabId = "tab-1",
                        kind = ContextTargetKind.LINK,
                        linkUrl = "https://example.org/docs",
                        linkText = "Docs"
                    ),
                    onOpenInCurrentTab = {},
                    onOpenInNewTab = { _, _ -> },
                    onOpenInMiniBrowser = { openedUrlFromContext = it },
                    onSelectText = {},
                    onSearchText = {},
                    onDownloadUrl = {},
                    onSetAsBackgroundImage = {},
                    onSaveBookmark = { _, _ -> },
                    onPinToHome = { _, _ -> },
                    onShowMessage = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("more_menu_mini_browser").performClick()
        assertTrue(openedFromPageMenu)

        composeRule.onNodeWithTag("ctx_open_mini_browser").performClick()
        assertEquals("https://example.org/docs", openedUrlFromContext)
    }
}
