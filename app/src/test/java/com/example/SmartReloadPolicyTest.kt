package com.example

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.core.common.SearchEngine
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.ui.BrowserOmniboxBar
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import com.example.feature.browser.ui.OmniboxMultiPurposeCallbacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartReloadPolicyTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun reloadFlags_preserveCacheForHealthyNormalReload_andBypassOnErrorOrHardReload() {
        assertFalse(
            GeckoSessionRuntimeSupport.shouldBypassCacheOnReload(
                forceBypassCache = false,
                lastLoadFailed = false
            )
        )
        assertEquals(
            GeckoSession.LOAD_FLAGS_NONE,
            GeckoSessionRuntimeSupport.resolveReloadFlags(
                forceBypassCache = false,
                lastLoadFailed = false
            )
        )

        assertTrue(
            GeckoSessionRuntimeSupport.shouldBypassCacheOnReload(
                forceBypassCache = false,
                lastLoadFailed = true
            )
        )
        assertEquals(
            GeckoSession.LOAD_FLAGS_BYPASS_CACHE,
            GeckoSessionRuntimeSupport.resolveReloadFlags(
                forceBypassCache = false,
                lastLoadFailed = true
            )
        )

        assertTrue(
            GeckoSessionRuntimeSupport.shouldBypassCacheOnReload(
                forceBypassCache = true,
                lastLoadFailed = false
            )
        )
        assertEquals(
            GeckoSession.LOAD_FLAGS_BYPASS_CACHE,
            GeckoSessionRuntimeSupport.resolveReloadFlags(
                forceBypassCache = true,
                lastLoadFailed = false
            )
        )

        assertEquals(
            GeckoSession.LOAD_FLAGS_BYPASS_CACHE,
            GeckoSessionRuntimeSupport.resolveReloadFlags(
                forceBypassCache = true,
                lastLoadFailed = true
            )
        )
    }

    @Test
    fun webCommandReload_defaultsToCachePreservingReload() {
        assertFalse(WebCommand.Reload(tabId = "tab-1").bypassCache)
        assertTrue(WebCommand.Reload(tabId = "tab-1", bypassCache = true).bypassCache)
    }

    @Test
    fun omniboxReloadButton_tapCallsSmartReload_longPressCallsHardReloadWhenIdle() {
        var normalReloads = 0
        var hardReloads = 0
        val tab = BrowserTabModel(
            id = "tab-1",
            url = "https://example.org",
            title = "Example",
            isLoading = false
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserOmniboxBar(
                    activeTab = tab,
                    omniboxText = tab.url,
                    isOmniboxFocused = false,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = SearchEngine.GOOGLE,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    focusRequester = remember { FocusRequester() },
                    onTextChange = {},
                    onFocusChange = {},
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onReloadOrStop = { normalReloads++ },
                    onHardReload = { hardReloads++ },
                    multiPurposeCallbacks = emptyMultiPurposeCallbacks(),
                    pageMenuCallbacks = emptyPageMenuCallbacks()
                )
            }
        }

        composeRule.onNodeWithTag("omnibox_reload_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, normalReloads)
        assertEquals(0, hardReloads)

        composeRule.onNodeWithTag("omnibox_reload_button").performTouchInput {
            longClick()
        }
        composeRule.waitForIdle()
        assertEquals(1, normalReloads)
        assertEquals(1, hardReloads)
    }

    @Test
    fun omniboxReloadButton_whenLoading_longPressDoesNotTriggerHardReload() {
        var hardReloads = 0
        val tab = BrowserTabModel(
            id = "tab-2",
            url = "https://example.org",
            title = "Example",
            isLoading = true
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserOmniboxBar(
                    activeTab = tab,
                    omniboxText = tab.url,
                    isOmniboxFocused = false,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = SearchEngine.GOOGLE,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    focusRequester = remember { FocusRequester() },
                    onTextChange = {},
                    onFocusChange = {},
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onReloadOrStop = {},
                    onHardReload = { hardReloads++ },
                    multiPurposeCallbacks = emptyMultiPurposeCallbacks(),
                    pageMenuCallbacks = emptyPageMenuCallbacks()
                )
            }
        }

        composeRule.onNodeWithTag("omnibox_reload_button").performTouchInput {
            longClick()
        }
        composeRule.waitForIdle()
        assertEquals(0, hardReloads)
    }

    @Test
    fun pageMoreMenu_showsHardReloadOnWebPage_andHidesOnOfflineArchive() {
        var hardReloads = 0
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.org/article",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    callbacks = emptyPageMenuCallbacks(onHardReload = { hardReloads++ })
                )
            }
        }

        composeRule.onNodeWithTag("more_menu_hard_reload").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, hardReloads)
    }

    @Test
    fun pageMoreMenu_hidesHardReloadOnOfflineArchive() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "file:///data/user/0/com.mirazkbr.orbitbrowser/files/orbit_offline_pages/page.pdf",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    callbacks = emptyPageMenuCallbacks()
                )
            }
        }

        assertEquals(
            0,
            composeRule.onAllNodes(hasTestTag("more_menu_hard_reload")).fetchSemanticsNodes().size
        )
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

    private fun emptyPageMenuCallbacks(
        onHardReload: () -> Unit = {}
    ) = BrowserPageMenuCallbacks(
        onToggleBookmark = {},
        onShare = {},
        onQuickShare = {},
        onToggleDesktopMode = {},
        onAddToSpeedDial = {},
        onFindInPage = {},
        onSaveOffline = {},
        onOpenSiteData = {},
        onHardReload = onHardReload
    )
}
