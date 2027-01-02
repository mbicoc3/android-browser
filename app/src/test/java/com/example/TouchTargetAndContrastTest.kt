package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitFilterField
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.ui.theme.OrbitLightOnSurface
import com.example.core.ui.theme.OrbitTabGroupColors
import com.example.core.ui.theme.orbitContrastInkFor
import com.example.core.webengine.EngineWebPromptRequest
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MiniBrowserTabItem
import com.example.feature.browser.ui.ColorPromptDialog
import com.example.feature.browser.ui.CurrentPageQuickRow
import com.example.feature.browser.ui.FindInPageBar
import com.example.feature.browser.ui.MiniRunningTabsStrip
import com.example.feature.sandbox.model.SandboxPresets
import com.example.feature.sandbox.ui.CreateEditSandboxDialog
import com.example.feature.tabs.ui.TabCloseButton
import com.example.feature.tabs.ui.TabGroupColorPickerRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TouchTargetAndContrastTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun orbitContrastInkFor_picksHigherContrastForEveryTabGroupSwatch() {
        val whiteLum = Color.White.luminance()
        val darkLum = OrbitLightOnSurface.luminance()

        OrbitTabGroupColors.forEach { (label, hex) ->
            val bg = Color(hex)
            val chosen = orbitContrastInkFor(bg)
            val chosenContrast = contrastRatio(bg.luminance(), chosen.luminance())
            val whiteContrast = contrastRatio(bg.luminance(), whiteLum)
            val darkContrast = contrastRatio(bg.luminance(), darkLum)
            assertTrue(
                "Expected $label contrast ($chosenContrast) to meet max($whiteContrast, $darkContrast)",
                chosenContrast >= maxOf(whiteContrast, darkContrast) - 0.001f
            )
            assertTrue(
                "Expected $label contrast ($chosenContrast) to be >= 3.0",
                chosenContrast >= 3.0f
            )
        }

        // Amber is bright enough that dark ink must win over white ink
        val amberHex = OrbitTabGroupColors.first { it.first == "Amber" }.second
        assertEquals(OrbitLightOnSurface, orbitContrastInkFor(Color(amberHex)))
    }

    @Test
    fun keyInteractiveControls_meetMinimum48dpTouchTargets() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabGroupColorPickerRow(
                    selectedColorHex = OrbitTabGroupColors.first().second,
                    onSelectColor = {}
                )
            }
        }
        OrbitTabGroupColors.indices.forEach { idx ->
            composeRule.onNodeWithTag("tab_group_color_$idx")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun findInPageAndCurrentPageActions_meetMinimum48dpTouchTargets() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                androidx.compose.foundation.layout.Column {
                    FindInPageBar(
                        query = "orbit",
                        matchIndex = 1,
                        totalMatches = 3,
                        onQueryChange = {},
                        onPrevious = {},
                        onNext = {},
                        onClose = {}
                    )
                    CurrentPageQuickRow(
                        currentUrl = "https://example.com/article",
                        onEditUrl = {},
                        onCopyUrl = {},
                        onShareUrl = {}
                    )
                    TabCloseButton(
                        tabId = "t1",
                        onClose = {},
                        borderless = true
                    )
                    MiniRunningTabsStrip(
                        miniTabs = listOf(
                            MiniBrowserTabItem(id = "m1", url = "https://example.com", title = "Example"),
                            MiniBrowserTabItem(id = "m2", url = "https://orbit.dev", title = "Orbit")
                        ),
                        activeMiniTabId = "m1",
                        tabs = listOf(
                            BrowserTabModel(id = "t1", title = "Main", url = "https://news.example.com")
                        ),
                        activeTabId = "t1",
                        miniUrl = "https://example.com",
                        onSelectMiniTab = {},
                        onNewMiniTab = {},
                        onCloseMiniTab = {},
                        onSelectMainTab = {},
                        onNewMainTab = {},
                        onLoadTabInMini = {},
                        onPullActiveTabToMini = {}
                    )
                }
            }
        }

        with(composeRule.density) {
            val minTouchPx = 48.dp.toPx() - 0.5f
            listOf(
                "find_in_page_clear",
                "omnibox_current_page_edit",
                "omnibox_current_page_copy",
                "omnibox_current_page_share",
                "close_tab_t1",
                "mini_strip_mode_toggle",
                "mini_browser_new_mini_tab_button",
                "mini_tab_close_m1"
            ).forEach { tag ->
                val touchBounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .touchBoundsInRoot
                assertTrue(
                    "Expected $tag touch width (${touchBounds.width.toDp()}) >= 48.dp",
                    touchBounds.width >= minTouchPx
                )
                assertTrue(
                    "Expected $tag touch height (${touchBounds.height.toDp()}) >= 48.dp",
                    touchBounds.height >= minTouchPx
                )
            }
        }
    }

    @Test
    fun orbitSharedControlsAndFilterClear_meetMinimum48dpTouchTargets() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OrbitPrimaryButton(
                        text = "OK",
                        onClick = {},
                        modifier = Modifier.testTag("touch_primary_btn")
                    )
                    OrbitSecondaryButton(
                        text = "No",
                        onClick = {},
                        modifier = Modifier.testTag("touch_secondary_btn")
                    )
                    OrbitGhostButton(
                        text = "Skip",
                        onClick = {},
                        modifier = Modifier.testTag("touch_ghost_btn")
                    )
                    OrbitSegmentPill(
                        label = "All",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("touch_segment_pill")
                    )
                    OrbitBadgeChip(
                        text = "Tag",
                        onClick = {},
                        modifier = Modifier.testTag("touch_badge_chip")
                    )
                    OrbitFilterField(
                        query = "orbit",
                        onQueryChange = {},
                        placeholder = "Search",
                        testTag = "touch_filter"
                    )
                }
            }
        }

        with(composeRule.density) {
            val minTouchPx = 48.dp.toPx() - 0.5f
            listOf(
                "touch_primary_btn",
                "touch_secondary_btn",
                "touch_ghost_btn",
                "touch_segment_pill",
                "touch_badge_chip",
                "touch_filter_clear"
            ).forEach { tag ->
                val touchBounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .touchBoundsInRoot
                assertTrue(
                    "Expected $tag touch width (${touchBounds.width.toDp()}) >= 48.dp",
                    touchBounds.width >= minTouchPx
                )
                assertTrue(
                    "Expected $tag touch height (${touchBounds.height.toDp()}) >= 48.dp",
                    touchBounds.height >= minTouchPx
                )
            }
        }
    }

    @Test
    fun sandboxColorSwatches_meetMinimum48dpTouchTargets() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                CreateEditSandboxDialog(
                    onConfirm = { _, _, _, _, _ -> },
                    onDismiss = {}
                )
            }
        }

        SandboxPresets.colors.forEach { preset ->
            composeRule.onNodeWithTag("sandbox_color_${preset.id}")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun orbitContrastInkFor_picksHigherContrastForEverySandboxPreset() {
        val whiteLum = Color.White.luminance()
        val darkLum = OrbitLightOnSurface.luminance()

        SandboxPresets.colors.forEach { preset ->
            val bg = preset.color
            val chosen = orbitContrastInkFor(bg)
            val chosenContrast = contrastRatio(bg.luminance(), chosen.luminance())
            val whiteContrast = contrastRatio(bg.luminance(), whiteLum)
            val darkContrast = contrastRatio(bg.luminance(), darkLum)
            assertTrue(
                "Expected ${preset.label} contrast ($chosenContrast) to meet max($whiteContrast, $darkContrast)",
                chosenContrast >= maxOf(whiteContrast, darkContrast) - 0.001f
            )
            assertTrue(
                "Expected ${preset.label} contrast ($chosenContrast) to be >= 3.0",
                chosenContrast >= 3.0f
            )
        }
    }

    @Test
    fun colorPromptSwatches_exposeTalkBackDescriptionAndRadioSelection() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ColorPromptDialog(
                    request = EngineWebPromptRequest.Color(
                        tabId = "t1",
                        url = "https://example.com",
                        title = "Accent Color",
                        defaultValue = "#2563EB",
                        predefinedValues = listOf("#2563EB", "#F59E0B"),
                        onConfirm = {},
                        onCancel = {}
                    ),
                    onConfirm = {},
                    onCancel = {}
                )
            }
        }

        val blueSwatch = composeRule.onNodeWithTag("web_prompt_color_2563eb")
        blueSwatch
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Color #2563EB")))
            .assertIsSelected()

        val amberSwatch = composeRule.onNodeWithTag("web_prompt_color_f59e0b")
        amberSwatch
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Color #F59E0B")))
            .performClick()
            .assertIsSelected()
    }

    private fun contrastRatio(l1: Float, l2: Float): Float {
        return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
    }
}
