package com.example

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.TabViewMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.ui.FindInPageBar
import com.example.feature.browser.ui.HomeCustomizeScreen
import com.example.feature.tabs.ui.TabsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UxAuditFlowsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `findInPageBar autoFocuses disablesArrowsWithoutMatches and triggersNextOnImeSearch`() {
        var query by mutableStateOf("")
        var totalMatches by mutableIntStateOf(0)
        var nextClicks = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                FindInPageBar(
                    query = query,
                    matchIndex = if (totalMatches > 0) 1 else 0,
                    totalMatches = totalMatches,
                    onQueryChange = { query = it },
                    onPrevious = {},
                    onNext = { nextClicks++ },
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("find_in_page_input").assertIsFocused()
        composeRule.onNodeWithTag("find_in_page_prev").assertIsNotEnabled()
        composeRule.onNodeWithTag("find_in_page_next").assertIsNotEnabled()

        composeRule.onNodeWithTag("find_in_page_input").performTextInput("orbit")
        assertEquals("orbit", query)
        composeRule.onNodeWithTag("find_in_page_clear").assertIsDisplayed()

        totalMatches = 3
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("find_in_page_prev").assertIsEnabled()
        composeRule.onNodeWithTag("find_in_page_next").assertIsEnabled()
        composeRule.onNodeWithTag("find_in_page_input").performImeAction()
        assertEquals(1, nextClicks)

        composeRule.onNodeWithTag("find_in_page_clear").performClick()
        assertEquals("", query)
    }

    @Test
    fun `tabsScreen showsClearActionForEmptySearchAndClosesSearchOnSystemBack`() {
        val sampleTabs = listOf(
            BrowserTabModel(
                id = "tab_1",
                title = "Wikipedia",
                url = "https://en.wikipedia.org"
            )
        )
        var backPressedOnScreen = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabsScreen(
                    tabs = sampleTabs,
                    activeTabId = "tab_1",
                    tabViewMode = TabViewMode.CARD,
                    tabPreviewEnabled = false,
                    themeMode = AppThemeMode.LIGHT,
                    startBackgroundMode = StartBackgroundMode.IMAGE,
                    startWallpaperUri = "",
                    previewProvider = { _, _ -> null },
                    onChangeViewMode = {},
                    onSelectTab = {},
                    onCloseTab = {},
                    onNewTab = {},
                    onCloseAll = {},
                    onBack = { backPressedOnScreen = true }
                )
            }
        }

        composeRule.onNodeWithTag("tabs_search_toggle").performClick()
        composeRule.onNodeWithTag("tabs_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("tabs_search_input").performTextInput("zzzzzz")

        composeRule.onNodeWithText("No matching tabs").assertIsDisplayed()
        composeRule.onNodeWithTag("empty_state_action_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Wikipedia").assertIsDisplayed()

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodes(hasTestTag("tabs_search_input")).fetchSemanticsNodes().size)
        assertTrue(!backPressedOnScreen)
    }

    @Test
    fun `customizeScreen hidesResetOnDefault and clearsLocalPathFromUrlDialog`() {
        var wallpaperUri by mutableStateOf("")
        var backgroundMode by mutableStateOf(StartBackgroundMode.IMAGE)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                HomeCustomizeScreen(
                    themeMode = AppThemeMode.LIGHT,
                    backgroundMode = backgroundMode,
                    wallpaperUri = wallpaperUri,
                    recentWallpapers = emptyList(),
                    onThemeModeSelected = {},
                    onBackgroundModeSelected = { backgroundMode = it },
                    onWallpaperUriSelected = { wallpaperUri = it },
                    onBack = {}
                )
            }
        }

        assertEquals(0, composeRule.onAllNodes(hasTestTag("customize_reset_wallpaper")).fetchSemanticsNodes().size)

        wallpaperUri = "/data/user/0/com.mirazkbr.orbitbrowser/files/wallpapers/wp_1.jpg"
        backgroundMode = StartBackgroundMode.SOLID
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("customize_reset_wallpaper").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("customize_image_url_button").performClick()
        composeRule.onNodeWithTag("customize_url_input").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
        )
        composeRule.onNodeWithTag("customize_url_apply_button").assertIsNotEnabled()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithTag("customize_reset_wallpaper").performClick()
        assertEquals("", wallpaperUri)
        assertEquals(StartBackgroundMode.IMAGE, backgroundMode)
    }
}
