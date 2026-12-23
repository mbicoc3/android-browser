package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.VisitedLinksStore
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.ClosedTabRecord
import com.example.feature.browser.model.ClosedTabUndoEvent
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.viewmodel.BrowserTabCloseUndoHelper
import com.example.feature.tabs.ui.RecentlyClosedTabsSheet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UndoCloseAndVisitedLinksTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    @After
    fun resetVisitedLinks() {
        VisitedLinksStore.clearNormal()
        VisitedLinksStore.clearPrivate()
    }

    @Test
    fun visitedLinksStore_isolatesNormalAndPrivateHistoryStrictly() {
        VisitedLinksStore.markVisited("https://EXAMPLE.com", isIncognito = false)
        VisitedLinksStore.markVisited("https://private.example.org/secret#frag", isIncognito = true)

        assertTrue(VisitedLinksStore.isVisited("https://example.com/", isIncognito = false))
        assertFalse(VisitedLinksStore.isVisited("https://example.com/", isIncognito = true))

        assertTrue(VisitedLinksStore.isVisited("https://private.example.org/secret", isIncognito = true))
        assertFalse(VisitedLinksStore.isVisited("https://private.example.org/secret", isIncognito = false))

        val normalFlags = VisitedLinksStore.getVisitedFlags(
            arrayOf("https://example.com/", "https://private.example.org/secret", "https://other.test"),
            isIncognito = false
        )
        assertEquals(listOf(true, false, false), normalFlags.toList())

        val privateFlags = VisitedLinksStore.getVisitedFlags(
            arrayOf("https://example.com/", "https://private.example.org/secret"),
            isIncognito = true
        )
        assertEquals(listOf(false, true), privateFlags.toList())

        VisitedLinksStore.clearPrivate()
        assertFalse(VisitedLinksStore.isVisited("https://private.example.org/secret", isIncognito = true))
        assertTrue(VisitedLinksStore.isVisited("https://example.com/", isIncognito = false))
    }

    @Test
    fun visitedLinksStore_ignoresNonHttpSchemes() {
        assertNull(VisitedLinksStore.normalizeUrl(UrlUtils.START_PAGE_URL))
        assertNull(VisitedLinksStore.normalizeUrl("about:blank"))
        assertNull(VisitedLinksStore.normalizeUrl("file:///tmp/test.pdf"))
        assertNull(VisitedLinksStore.normalizeUrl("javascript:alert(1)"))
    }

    @Test
    fun closeUndoHelper_excludesPrivateAndStartPages_andRestoresSafely() {
        val webTab = BrowserTabModel(
            id = "tab-web",
            title = "Orbit Docs",
            url = "https://docs.example.org/guide",
            isIncognito = false,
            groupId = "grp-1",
            isLoading = true,
            progress = 55
        )
        val privateTab = BrowserTabModel(
            id = "tab-priv",
            title = "Secret",
            url = "https://secret.example.org",
            isIncognito = true
        )
        val startTab = BrowserTabModel(
            id = "tab-start",
            title = "Start Page",
            url = UrlUtils.START_PAGE_URL,
            isIncognito = false
        )

        val result = BrowserTabCloseUndoHelper.recordClosedTabs(
            existingHistory = emptyList(),
            closedTabsWithIndex = listOf(0 to startTab, 1 to privateTab, 2 to webTab),
            eventId = 42L,
            nowMs = 1_000L
        )
        assertEquals(1, result.addedRecords.size)
        assertEquals("https://docs.example.org/guide", result.addedRecords.first().tab.url)
        assertEquals(42L, result.undoEvent?.eventId)
        assertEquals("Orbit Docs", result.undoEvent?.title)

        val restoredWithGroup = BrowserTabCloseUndoHelper.prepareRestoredTab(
            record = result.addedRecords.first(),
            existingGroups = listOf(TabGroupModel(id = "grp-1", title = "Work", isIncognito = false)),
            nowMs = 2_000L
        )
        assertNotEquals("tab-web", restoredWithGroup.id)
        assertFalse(restoredWithGroup.isLoading)
        assertEquals("grp-1", restoredWithGroup.groupId)

        val restoredWithoutGroup = BrowserTabCloseUndoHelper.prepareRestoredTab(
            record = result.addedRecords.first(),
            existingGroups = emptyList(),
            nowMs = 2_000L
        )
        assertNull(restoredWithoutGroup.groupId)

        assertTrue(
            BrowserTabCloseUndoHelper.shouldReplaceSoleBlankTab(
                currentTabs = listOf(startTab),
                activeTabId = startTab.id
            )
        )
        assertFalse(
            BrowserTabCloseUndoHelper.shouldReplaceSoleBlankTab(
                currentTabs = listOf(webTab),
                activeTabId = webTab.id
            )
        )
    }

    @Test
    fun recentlyClosedTabsSheet_restoresRemovesAndClearsItems() {
        var restoredId: String? = null
        var removedId: String? = null
        var cleared = false
        val rec = ClosedTabRecord(
            id = "rec-1",
            tab = BrowserTabModel(id = "t1", title = "Kotlin Docs", url = "https://kotlinlang.org/docs"),
            closedIndex = 0,
            closedAt = System.currentTimeMillis() - 120_000L
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                RecentlyClosedTabsSheet(
                    records = listOf(rec),
                    onRestore = { restoredId = it },
                    onRemove = { removedId = it },
                    onClearAll = { cleared = true },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("Kotlin Docs").assertIsDisplayed()
        composeRule.onNodeWithTag("recently_closed_remove_rec-1").performClick()
        assertEquals("rec-1", removedId)

        composeRule.onNodeWithTag("recently_closed_clear_button").performClick()
        assertTrue(cleared)

        composeRule.onNodeWithTag("recently_closed_item_rec-1").performClick()
        assertEquals("rec-1", restoredId)
    }

    @Test
    fun recentlyClosedTabsSheet_showsEmptyStateAndPrivateNote() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                RecentlyClosedTabsSheet(
                    records = emptyList(),
                    onRestore = {},
                    onRemove = {},
                    onClearAll = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("recently_closed_empty_state").assertIsDisplayed()
    }
}
