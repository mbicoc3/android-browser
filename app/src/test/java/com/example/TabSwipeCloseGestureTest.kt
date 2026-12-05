package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.TabViewMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.tabs.ui.TabGridCard
import com.example.feature.tabs.ui.TabListRow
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
class TabSwipeCloseGestureTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tabGridCard_swipeLeftAndRight_closesTabAfterThreshold() {
        val closedIds = mutableListOf<String>()
        var selectedCount = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                Box(modifier = Modifier.width(180.dp)) {
                    TabGridCard(
                        tab = BrowserTabModel(
                            id = "tab-left",
                            title = "Left Swipe",
                            url = "https://example.org/left"
                        ),
                        isActive = false,
                        previewEnabled = false,
                        previewBitmap = null,
                        themeMode = AppThemeMode.DARK,
                        startBackgroundMode = StartBackgroundMode.SOLID,
                        startWallpaperUri = "",
                        onSelect = { selectedCount++ },
                        onClose = { closedIds += "tab-left" }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tab_card_tab-left").performTouchInput {
            swipeLeft(startX = right - 12f, endX = left + 8f, durationMillis = 180)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()

        assertEquals(listOf("tab-left"), closedIds)
        assertEquals(0, selectedCount)
    }

    @Test
    fun tabGridCard_swipeRight_closesTab() {
        val closedIds = mutableListOf<String>()

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                Box(modifier = Modifier.width(180.dp)) {
                    TabGridCard(
                        tab = BrowserTabModel(
                            id = "tab-right",
                            title = "Right Swipe",
                            url = "https://example.org/right"
                        ),
                        isActive = true,
                        previewEnabled = false,
                        previewBitmap = null,
                        themeMode = AppThemeMode.LIGHT,
                        startBackgroundMode = StartBackgroundMode.SOLID,
                        startWallpaperUri = "",
                        onSelect = {},
                        onClose = { closedIds += "tab-right" }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tab_card_tab-right").performTouchInput {
            swipeRight(startX = left + 12f, endX = right - 8f, durationMillis = 180)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()

        assertEquals(listOf("tab-right"), closedIds)
    }

    @Test
    fun tabGridCard_shortHorizontalDrag_snapsBackWithoutClosing() {
        var closed = 0
        var selected = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                Box(modifier = Modifier.width(220.dp)) {
                    TabGridCard(
                        tab = BrowserTabModel(
                            id = "tab-short",
                            title = "Short Drag",
                            url = "https://example.org/short"
                        ),
                        isActive = false,
                        previewEnabled = false,
                        previewBitmap = null,
                        themeMode = AppThemeMode.DARK,
                        startBackgroundMode = StartBackgroundMode.SOLID,
                        startWallpaperUri = "",
                        onSelect = { selected++ },
                        onClose = { closed++ }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tab_card_tab-short").performTouchInput {
            swipeRight(
                startX = centerX,
                endX = centerX + 55f,
                durationMillis = 500
            )
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(400)
        composeRule.waitForIdle()

        assertEquals(0, closed)
        assertEquals(0, selected)
    }

    @Test
    fun tabListRow_swipeLeft_closesTab() {
        val closedIds = mutableListOf<String>()

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                Box(modifier = Modifier.width(340.dp)) {
                    TabListRow(
                        tab = BrowserTabModel(
                            id = "tab-row",
                            title = "List Row",
                            url = "https://example.org/list"
                        ),
                        isActive = false,
                        previewEnabled = false,
                        previewBitmap = null,
                        themeMode = AppThemeMode.DARK,
                        startBackgroundMode = StartBackgroundMode.SOLID,
                        startWallpaperUri = "",
                        onSelect = {},
                        onClose = { closedIds += "tab-row" }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tab_list_row_tab-row").performTouchInput {
            swipeLeft(startX = right - 16f, endX = left + 16f, durationMillis = 160)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()

        assertEquals(listOf("tab-row"), closedIds)
    }

    @Test
    fun tabCards_selectionMode_disablesSwipeToClose() {
        var closed = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                Box(modifier = Modifier.width(200.dp)) {
                    TabGridCard(
                        tab = BrowserTabModel(
                            id = "tab-sel",
                            title = "Selection Locked",
                            url = "https://example.org/sel"
                        ),
                        isActive = false,
                        previewEnabled = false,
                        previewBitmap = null,
                        themeMode = AppThemeMode.DARK,
                        startBackgroundMode = StartBackgroundMode.SOLID,
                        startWallpaperUri = "",
                        onSelect = {},
                        onClose = { closed++ },
                        selectionMode = true,
                        isSelected = true,
                        onToggleSelection = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tab_card_tab-sel").performTouchInput {
            swipeLeft(startX = right - 10f, endX = left + 10f, durationMillis = 160)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()

        assertEquals(0, closed)
    }

    @Test
    fun tabsScreen_verticalScrollYieldsAndDoesNotAccidentallyCloseTabs() {
        val sampleTabs = (1..10).map { idx ->
            BrowserTabModel(
                id = "tab-$idx",
                title = "Tab $idx",
                url = "https://example.org/$idx"
            )
        }
        val closedIds = mutableListOf<String>()

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                TabsScreen(
                    tabs = sampleTabs,
                    activeTabId = "tab-1",
                    tabViewMode = TabViewMode.CARD,
                    tabPreviewEnabled = false,
                    themeMode = AppThemeMode.DARK,
                    startBackgroundMode = StartBackgroundMode.SOLID,
                    startWallpaperUri = "",
                    previewProvider = { _, _ -> null },
                    onChangeViewMode = {},
                    onSelectTab = {},
                    onCloseTab = { closedIds += it },
                    onNewTab = {},
                    onCloseAll = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("tab_card_tab-1").performTouchInput {
            swipeUp(startY = bottom - 8f, endY = top - 240f, durationMillis = 200)
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()

        assertTrue(closedIds.isEmpty())

        composeRule.onNodeWithTag("tab_card_tab-7").performTouchInput {
            swipeDown(startY = top + 8f, endY = bottom + 120f, durationMillis = 200)
        }
        composeRule.waitForIdle()
        assertTrue(closedIds.isEmpty())
    }
}
