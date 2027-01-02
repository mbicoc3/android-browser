package com.example

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.components.OrbitBrowserNavigationRail
import com.example.core.ui.components.OrbitCategoryRailItem
import com.example.core.ui.theme.LocalOrbitWindowInfo
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.ui.theme.OrbitHeightSizeClass
import com.example.core.ui.theme.OrbitWidthSizeClass
import com.example.core.ui.theme.computeOrbitWindowInfo
import com.example.feature.tools.ui.ToolsHubScreen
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
class AdaptiveLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun computeOrbitWindowInfo_classifiesDevicesAndOrientations() {
        val phonePortrait = computeOrbitWindowInfo(390.dp, 844.dp)
        assertEquals(OrbitWidthSizeClass.COMPACT, phonePortrait.widthSizeClass)
        assertEquals(OrbitHeightSizeClass.MEDIUM, phonePortrait.heightSizeClass)
        assertFalse(phonePortrait.isLandscape)
        assertFalse(phonePortrait.isCompactHeight)
        assertFalse(phonePortrait.useNavigationRail)
        assertFalse(phonePortrait.useTwoPaneLayout)
        assertEquals(5, phonePortrait.speedDialColumns)

        val phoneLandscape = computeOrbitWindowInfo(844.dp, 390.dp)
        assertEquals(OrbitWidthSizeClass.EXPANDED, phoneLandscape.widthSizeClass)
        assertEquals(OrbitHeightSizeClass.COMPACT, phoneLandscape.heightSizeClass)
        assertTrue(phoneLandscape.isLandscape)
        assertTrue(phoneLandscape.isCompactHeight)
        assertTrue(phoneLandscape.useNavigationRail)
        assertTrue(phoneLandscape.useTwoPaneLayout)
        assertEquals(6, phoneLandscape.speedDialColumns)

        val unfoldedFoldable = computeOrbitWindowInfo(700.dp, 840.dp)
        assertEquals(OrbitWidthSizeClass.MEDIUM, unfoldedFoldable.widthSizeClass)
        assertEquals(OrbitHeightSizeClass.MEDIUM, unfoldedFoldable.heightSizeClass)
        assertFalse(unfoldedFoldable.isLandscape)
        assertTrue(unfoldedFoldable.useNavigationRail)
        assertTrue(unfoldedFoldable.useTwoPaneLayout)
        assertEquals(6, unfoldedFoldable.speedDialColumns)

        val tabletPortrait = computeOrbitWindowInfo(800.dp, 1280.dp)
        assertEquals(OrbitWidthSizeClass.MEDIUM, tabletPortrait.widthSizeClass)
        assertEquals(OrbitHeightSizeClass.EXPANDED, tabletPortrait.heightSizeClass)
        assertTrue(tabletPortrait.useNavigationRail)
        assertTrue(tabletPortrait.useTwoPaneLayout)
        assertEquals(6, tabletPortrait.speedDialColumns)

        val tabletLandscape = computeOrbitWindowInfo(1280.dp, 800.dp)
        assertEquals(OrbitWidthSizeClass.EXPANDED, tabletLandscape.widthSizeClass)
        assertEquals(OrbitHeightSizeClass.MEDIUM, tabletLandscape.heightSizeClass)
        assertTrue(tabletLandscape.isLandscape)
        assertTrue(tabletLandscape.useNavigationRail)
        assertTrue(tabletLandscape.useTwoPaneLayout)
        assertEquals(7, tabletLandscape.speedDialColumns)

        val splitScreenNarrow = computeOrbitWindowInfo(420.dp, 700.dp)
        assertEquals(OrbitWidthSizeClass.COMPACT, splitScreenNarrow.widthSizeClass)
        assertFalse(splitScreenNarrow.useNavigationRail)
        assertFalse(splitScreenNarrow.useTwoPaneLayout)
        assertEquals(5, splitScreenNarrow.speedDialColumns)
    }

    @Test
    fun navigationRail_rendersBadgeCapAndTriggersActions() {
        var backClicks = 0
        var newTabClicks = 0
        var homeClicks = 0
        var tabsClicks = 0
        var toolsClicks = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                OrbitBrowserNavigationRail(
                    canGoBack = true,
                    canGoForward = false,
                    tabsCount = 128,
                    isIncognito = false,
                    isStartPage = false,
                    isLightSolidStart = true,
                    onBack = { backClicks++ },
                    onForward = {},
                    onNewTab = { newTabClicks++ },
                    onGoHome = { homeClicks++ },
                    onOpenTabs = { tabsClicks++ },
                    onOpenTools = { toolsClicks++ }
                )
            }
        }

        composeRule.onNodeWithTag("orbit_navigation_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("rail_back_button").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("rail_forward_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("rail_home_new_tab_button").performClick()
        composeRule.onNodeWithText("99+").assertIsDisplayed()
        composeRule.onNodeWithTag("rail_tabs_button").performClick()
        composeRule.onNodeWithTag("rail_tools_button").performClick()

        assertEquals(1, backClicks)
        assertEquals(1, homeClicks)
        assertEquals(0, newTabClicks)
        assertEquals(1, tabsClicks)
        assertEquals(1, toolsClicks)
    }

    @Test
    fun categoryRailItem_invokesClickCallback() {
        var clicks = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                OrbitCategoryRailItem(
                    title = "Appearance",
                    icon = Icons.Outlined.Tune,
                    selected = true,
                    onClick = { clicks++ }
                )
            }
        }

        composeRule.onNodeWithText("Appearance").assertIsDisplayed().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun toolsHubScreen_switchesBetweenCompactListAndAdaptiveGrid() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                CompositionLocalProvider(
                    LocalOrbitWindowInfo provides computeOrbitWindowInfo(840.dp, 1280.dp)
                ) {
                    ToolsHubScreen(
                        onOpenRoute = {},
                        onTriggerInPageTool = {},
                        onBack = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tools_hub_adaptive_grid").assertIsDisplayed()
    }

    @Test
    fun toolsHubScreen_usesCompactListOnPhoneWidth() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                CompositionLocalProvider(
                    LocalOrbitWindowInfo provides computeOrbitWindowInfo(390.dp, 844.dp)
                ) {
                    ToolsHubScreen(
                        onOpenRoute = {},
                        onTriggerInPageTool = {},
                        onBack = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tools_hub_compact_list").assertIsDisplayed()
    }
}
