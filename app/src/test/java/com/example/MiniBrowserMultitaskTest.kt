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
import com.example.feature.browser.model.MINI_BROWSER_MAX_TABS
import com.example.feature.browser.model.MiniBrowserHeightMode
import com.example.feature.browser.model.MiniBrowserTabItem
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.SpeedDialShortcut
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import com.example.feature.browser.ui.MiniBrowserResumePill
import com.example.feature.browser.ui.MiniBrowserSheetContent
import com.example.feature.browser.ui.WebContextMenuSheet
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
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

        // Flip single-row strip to Main Running Tabs
        composeRule.onNodeWithTag("mini_strip_mode_toggle").performClick()
        composeRule.waitForIdle()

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

        composeRule.onNodeWithTag("more_menu_mini_browser")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(openedFromPageMenu)

        composeRule.onNodeWithTag("ctx_open_mini_browser").performClick()
        assertEquals("https://example.org/docs", openedUrlFromContext)
    }

    @Test
    fun heightMode_cyclesThroughCompactTallAndFull() {
        assertEquals(MiniBrowserHeightMode.TALL, MiniBrowserHeightMode.COMPACT.next())
        assertEquals(MiniBrowserHeightMode.FULL, MiniBrowserHeightMode.TALL.next())
        assertEquals(MiniBrowserHeightMode.COMPACT, MiniBrowserHeightMode.FULL.next())
    }

    @Test
    fun miniBrowserMoreMenu_homeAndPasteActions_invokeCallbacks() {
        var foundOpened = false
        var desktopToggled = false
        var bookmarkToggled = false
        var linkCopied = false
        var pageShared = false
        var selectedHeight: MiniBrowserHeightMode? = null
        var wentHome = false
        var pastedUrl: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        url = "https://kotlinlang.org/docs",
                        title = "Kotlin Docs"
                    ),
                    tabs = listOf(BrowserTabModel(id = "tab-1", url = "https://example.org", title = "Example")),
                    activeTabId = "tab-1",
                    speedDialItems = emptyList(),
                    clipboardPreview = "https://developer.android.com",
                    onPasteAndGo = { pastedUrl = it },
                    onSubmitOmnibox = {},
                    onReloadOrStop = {},
                    onToggleHeight = {},
                    onSelectHeightMode = { selectedHeight = it },
                    onToggleIncognito = {},
                    onToggleDesktopMode = { desktopToggled = true },
                    onToggleFind = { if (it) foundOpened = true },
                    onToggleBookmark = { bookmarkToggled = true },
                    onCopyLink = { linkCopied = true },
                    onSharePage = { pageShared = true },
                    onGoHome = { wentHome = true },
                    onSelectMainTab = {},
                    onNewMainTab = {},
                    onLoadTabInMini = {},
                    onPullActiveTabToMini = {},
                    onLoadUrlInMini = {},
                    onBack = {},
                    onForward = {},
                    onSwapWithMain = {},
                    onPromoteToTab = {},
                    onMinimize = {},
                    onClose = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_browser_home_button").performClick()
        assertTrue(wentHome)

        composeRule.onNodeWithTag("mini_browser_more_button").performClick()
        composeRule.onNodeWithTag("mini_menu_find").performClick()
        assertTrue(foundOpened)

        composeRule.onNodeWithTag("mini_browser_more_button").performClick()
        composeRule.onNodeWithTag("mini_menu_desktop").performClick()
        assertTrue(desktopToggled)

        composeRule.onNodeWithTag("mini_browser_more_button").performClick()
        composeRule.onNodeWithTag("mini_menu_bookmark").performClick()
        assertTrue(bookmarkToggled)

        composeRule.onNodeWithTag("mini_browser_more_button").performClick()
        composeRule.onNodeWithTag("mini_menu_copy").performClick()
        assertTrue(linkCopied)

        composeRule.onNodeWithTag("mini_browser_more_button").performClick()
        composeRule.onNodeWithTag("mini_menu_share").performClick()
        assertTrue(pageShared)

        composeRule.onNodeWithTag("mini_browser_more_button").performClick()
        composeRule.onNodeWithTag("mini_menu_height_full").performScrollTo().performClick()
        assertEquals(MiniBrowserHeightMode.FULL, selectedHeight)

        composeRule.onNodeWithTag("mini_browser_omnibox_input").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_browser_paste_go").performClick()
        assertEquals("https://developer.android.com", pastedUrl)
    }

    @Test
    fun miniBrowserFindBar_andStartPasteChip_supportTypingAndNavigation() {
        var findQuery: String? = null
        var lastForward: Boolean? = null
        var closedFind = false
        var pastedStart: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        url = "https://en.wikipedia.org/wiki/Kotlin",
                        title = "Kotlin",
                        findVisible = true,
                        findQuery = "jet",
                        findMatchIndex = 1,
                        findTotalMatches = 4
                    ),
                    tabs = emptyList(),
                    activeTabId = "",
                    speedDialItems = emptyList(),
                    clipboardPreview = "https://orbit.dev",
                    onPasteAndGo = { pastedStart = it },
                    onSubmitOmnibox = {},
                    onReloadOrStop = {},
                    onToggleHeight = {},
                    onToggleIncognito = {},
                    onToggleFind = { if (!it) closedFind = true },
                    onFindQueryChange = { findQuery = it },
                    onFindNext = { lastForward = it },
                    onSelectMainTab = {},
                    onNewMainTab = {},
                    onLoadTabInMini = {},
                    onPullActiveTabToMini = {},
                    onLoadUrlInMini = {},
                    onBack = {},
                    onForward = {},
                    onSwapWithMain = {},
                    onPromoteToTab = {},
                    onMinimize = {},
                    onClose = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_browser_find_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_browser_find_next").performClick()
        assertEquals(true, lastForward)

        composeRule.onNodeWithTag("mini_browser_find_prev").performClick()
        assertEquals(false, lastForward)

        composeRule.onNodeWithTag("mini_browser_find_input").performTextInput("brains")
        composeRule.waitForIdle()
        assertTrue(findQuery?.contains("brains") == true)

        composeRule.onNodeWithTag("mini_browser_find_close").performClick()
        assertTrue(closedFind)
        assertEquals(null, pastedStart)
    }

    @Test
    fun miniBrowserStartWorkspace_showsPasteAndGoCard() {
        var pastedUrl: String? = null
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(isSheetVisible = true),
                    tabs = emptyList(),
                    activeTabId = "",
                    speedDialItems = emptyList(),
                    clipboardPreview = "https://example.org/article",
                    onPasteAndGo = { pastedUrl = it },
                    onSubmitOmnibox = {},
                    onReloadOrStop = {},
                    onToggleHeight = {},
                    onToggleIncognito = {},
                    onSelectMainTab = {},
                    onNewMainTab = {},
                    onLoadTabInMini = {},
                    onPullActiveTabToMini = {},
                    onLoadUrlInMini = {},
                    onBack = {},
                    onForward = {},
                    onSwapWithMain = {},
                    onPromoteToTab = {},
                    onMinimize = {},
                    onClose = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_start_paste_go").performScrollTo().performClick()
        assertEquals("https://example.org/article", pastedUrl)
    }

    @Test
    fun miniBrowserResumePill_visibleOnlyWhenMinimizedWithPage_andInvokesCallbacks() {
        var resumed = false
        var closed = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MiniBrowserResumePill(
                    miniState = MiniBrowserUiState(
                        isSheetVisible = false,
                        hasActiveSession = true,
                        url = "https://mozilla.org",
                        title = "Mozilla"
                    ),
                    onResume = { resumed = true },
                    onClose = { closed = true }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_browser_resume_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_browser_resume_pill_open").performClick()
        assertTrue(resumed)
        composeRule.onNodeWithTag("mini_browser_resume_pill_close").performClick()
        assertTrue(closed)
    }

    @Test
    fun miniBrowserResumePill_hiddenWhenSheetVisible() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MiniBrowserResumePill(
                    miniState = MiniBrowserUiState(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        url = "https://mozilla.org",
                        title = "Mozilla"
                    ),
                    onResume = {},
                    onClose = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("mini_browser_resume_pill").assertCountEquals(0)
    }

    @Test
    fun miniBrowserPinMode_andLightweightMiniTabs_renderDockedAndHandleActions() {
        val miniTabs = listOf(
            MiniBrowserTabItem(id = "m1", url = "https://kotlinlang.org", title = "Kotlin"),
            MiniBrowserTabItem(id = "m2", url = "https://mozilla.org", title = "Mozilla")
        )
        var pinToggled = 0
        var createdMiniTab = false
        var selectedMiniTab: String? = null
        var closedMiniTab: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        isPinned = true,
                        url = "https://kotlinlang.org",
                        title = "Kotlin",
                        miniTabs = miniTabs,
                        activeMiniTabId = "m1"
                    ),
                    tabs = emptyList(),
                    activeTabId = "",
                    speedDialItems = emptyList(),
                    renderAsPinnedDock = true,
                    onTogglePin = { pinToggled++ },
                    onNewMiniTab = { createdMiniTab = true },
                    onSelectMiniTab = { selectedMiniTab = it },
                    onCloseMiniTab = { closedMiniTab = it },
                    onSubmitOmnibox = {},
                    onReloadOrStop = {},
                    onToggleHeight = {},
                    onToggleIncognito = {},
                    onSelectMainTab = {},
                    onNewMainTab = {},
                    onLoadTabInMini = {},
                    onPullActiveTabToMini = {},
                    onLoadUrlInMini = {},
                    onBack = {},
                    onForward = {},
                    onSwapWithMain = {},
                    onPromoteToTab = {},
                    onMinimize = {},
                    onClose = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_browser_pinned_dock").assertIsDisplayed()
        composeRule.onAllNodesWithTag("mini_browser_sheet").assertCountEquals(0)

        composeRule.onNodeWithTag("mini_browser_pin_button").performClick()
        assertEquals(1, pinToggled)

        composeRule.onNodeWithTag("mini_browser_new_mini_tab_button").performClick()
        assertTrue(createdMiniTab)

        composeRule.onNodeWithTag("mini_tab_m2").performClick()
        assertEquals("m2", selectedMiniTab)

        composeRule.onNodeWithTag("mini_tab_close_m2").performClick()
        assertEquals("m2", closedMiniTab)
    }

    @Test
    fun miniBrowserMaxTabsLimit_disablesNewMiniTabButton() {
        val fullTabs = (1..MINI_BROWSER_MAX_TABS).map { i ->
            MiniBrowserTabItem(id = "m$i", url = "https://site$i.example", title = "Site $i")
        }
        var created = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(
                        isSheetVisible = true,
                        hasActiveSession = true,
                        url = "https://site1.example",
                        title = "Site 1",
                        miniTabs = fullTabs,
                        activeMiniTabId = "m1"
                    ),
                    tabs = emptyList(),
                    activeTabId = "",
                    speedDialItems = emptyList(),
                    onNewMiniTab = { created = true },
                    onSubmitOmnibox = {},
                    onReloadOrStop = {},
                    onToggleHeight = {},
                    onToggleIncognito = {},
                    onSelectMainTab = {},
                    onNewMainTab = {},
                    onLoadTabInMini = {},
                    onPullActiveTabToMini = {},
                    onLoadUrlInMini = {},
                    onBack = {},
                    onForward = {},
                    onSwapWithMain = {},
                    onPromoteToTab = {},
                    onMinimize = {},
                    onClose = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_browser_new_mini_tab_button").performClick()
        assertEquals(false, created)
    }

    @Test
    fun miniBrowserResizeHandle_tapsToCycle_andReleaseMathHandlesSnapCustomAndMinimize() {
        var heightToggled = false
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MiniBrowserSheetContent(
                    miniState = MiniBrowserUiState(isSheetVisible = true),
                    tabs = emptyList(),
                    activeTabId = "",
                    speedDialItems = emptyList(),
                    onSubmitOmnibox = {},
                    onReloadOrStop = {},
                    onToggleHeight = { heightToggled = true },
                    onToggleIncognito = {},
                    onSelectMainTab = {},
                    onNewMainTab = {},
                    onLoadTabInMini = {},
                    onPullActiveTabToMini = {},
                    onLoadUrlInMini = {},
                    onBack = {},
                    onForward = {},
                    onSwapWithMain = {},
                    onPromoteToTab = {},
                    onMinimize = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("mini_browser_resize_handle").assertIsDisplayed().performClick()
        assertTrue(heightToggled)

        assertEquals(
            com.example.feature.browser.ui.MiniResizeReleaseResult.SnapPreset(MiniBrowserHeightMode.TALL),
            com.example.feature.browser.ui.resolveMiniBrowserHeightRelease(0.50f, -1500f, canMinimize = true)
        )
        assertEquals(
            com.example.feature.browser.ui.MiniResizeReleaseResult.Minimize,
            com.example.feature.browser.ui.resolveMiniBrowserHeightRelease(0.45f, 1600f, canMinimize = true)
        )
        assertEquals(
            com.example.feature.browser.ui.MiniResizeReleaseResult.SnapPreset(MiniBrowserHeightMode.COMPACT),
            com.example.feature.browser.ui.resolveMiniBrowserHeightRelease(0.45f, 1600f, canMinimize = false)
        )
        val kept = com.example.feature.browser.ui.resolveMiniBrowserHeightRelease(0.57f, 0f, canMinimize = true)
        assertTrue(kept is com.example.feature.browser.ui.MiniResizeReleaseResult.KeepCustom)
        assertEquals(
            0.57f,
            (kept as com.example.feature.browser.ui.MiniResizeReleaseResult.KeepCustom).fraction,
            0.001f
        )

        // Inner viewport height stability math during drag and preset transitions
        assertEquals(
            520f,
            com.example.feature.browser.ui.resolveMiniViewportLayoutHeightDp(
                targetHeightDp = 360f,
                displayHeightDp = 360f,
                anchorHeightDp = 520f,
                maxCapDp = 700f,
                isDragging = true
            ),
            0.01f
        )
        assertEquals(
            568f,
            com.example.feature.browser.ui.resolveMiniViewportLayoutHeightDp(
                targetHeightDp = 540f,
                displayHeightDp = 540f,
                anchorHeightDp = 520f,
                maxCapDp = 700f,
                isDragging = true
            ),
            0.01f
        )
        assertEquals(
            680f,
            com.example.feature.browser.ui.resolveMiniViewportLayoutHeightDp(
                targetHeightDp = 680f,
                displayHeightDp = 420f,
                anchorHeightDp = 420f,
                maxCapDp = 700f,
                isDragging = false
            ),
            0.01f
        )
        assertEquals(
            420f,
            com.example.feature.browser.ui.resolveMiniViewportLayoutHeightDp(
                targetHeightDp = 420f,
                displayHeightDp = 420f,
                anchorHeightDp = 420f,
                maxCapDp = 700f,
                isDragging = false
            ),
            0.01f
        )
    }
}
