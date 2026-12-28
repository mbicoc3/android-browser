package com.example

import android.content.ComponentCallbacks2
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.RamSaverLevel
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.TabViewMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.viewmodel.BrowserMemoryHandler
import com.example.feature.browser.webview.PoolMemoryStats
import com.example.feature.browser.webview.WebTabHibernationStore
import com.example.feature.settings.ui.MemorySaverSettingsSection
import com.example.feature.tabs.ui.TabsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RamSaverAndManyTabsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun selectPoolEvictionCandidates_respectsActiveLoadingStartPageAndLiveCap() {
        val now = 1_000_000L
        val tabs = listOf(
            BrowserTabModel(id = "oldest_idle", url = "https://a.example", lastActiveAt = now - 20 * 60_000L),
            BrowserTabModel(id = "loading_bg", url = "https://b.example", isLoading = true, lastActiveAt = now - 20 * 60_000L),
            BrowserTabModel(id = "start_page", url = UrlUtils.START_PAGE_URL, lastActiveAt = now - 20 * 60_000L),
            BrowserTabModel(id = "recent_1", url = "https://c.example", lastActiveAt = now - 10_000L),
            BrowserTabModel(id = "recent_2", url = "https://d.example", lastActiveAt = now - 5_000L),
            BrowserTabModel(id = "active", url = "https://e.example", lastActiveAt = now)
        ).associateBy { it.id }

        val candidates = WebTabHibernationStore.selectPoolEvictionCandidates(
            liveOrderOldestFirst = listOf("oldest_idle", "loading_bg", "start_page", "recent_1", "recent_2", "active"),
            tabsById = tabs,
            activeTabId = "active",
            preferences = BrowserPreferences(
                ramSaverEnabled = true,
                ramSaverLevel = RamSaverLevel.AGGRESSIVE
            ),
            nowMs = now
        )

        assertTrue("oldest_idle" in candidates)
        assertTrue("recent_1" in candidates)
        assertTrue("recent_2" in candidates)
        assertFalse("active" in candidates)
        assertFalse("loading_bg" in candidates)
        assertFalse("start_page" in candidates)
    }

    @Test
    fun findDuplicateTabIds_preservesActiveIsolatesSandboxesAndNormalizesTrailingSlashes() {
        val tabs = listOf(
            BrowserTabModel(id = "t1", url = "https://example.com/news/", lastActiveAt = 100L),
            BrowserTabModel(id = "t2", url = "https://EXAMPLE.com:443/news", lastActiveAt = 200L),
            BrowserTabModel(id = "t3_active", url = "https://example.com/news", lastActiveAt = 50L),
            BrowserTabModel(id = "t4_sandbox", url = "https://example.com/news", sandboxId = "work", lastActiveAt = 300L),
            BrowserTabModel(id = "s1", url = UrlUtils.START_PAGE_URL, lastActiveAt = 10L),
            BrowserTabModel(id = "s2", url = UrlUtils.START_PAGE_URL, lastActiveAt = 40L)
        )

        val dupes = BrowserMemoryHandler.findDuplicateTabIds(
            tabs = tabs,
            activeTabId = "t3_active",
            isIncognitoMode = false
        )

        assertEquals(setOf("t1", "t2", "s1"), dupes)
    }

    @Test
    fun hibernationStore_savesConsumesTracksRestoredAndRespondsToOsTrim() {
        val store = WebTabHibernationStore(maxBundleKb = 2048)
        val bundle = Bundle().apply { putString("url", "https://example.org") }

        store.saveBundle("tab_9", bundle)
        assertTrue(store.hasSavedBundle("tab_9"))
        assertEquals(1, store.savedCount())

        val restored = store.consumeBundle("tab_9")
        assertNotNull(restored)
        assertNull(store.consumeBundle("tab_9"))

        store.markJustRestored("tab_9")
        assertTrue(store.consumeJustRestored("tab_9"))
        assertFalse(store.consumeJustRestored("tab_9"))

        @Suppress("DEPRECATION")
        assertTrue(WebTabHibernationStore.shouldHibernateBackgroundOnTrim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        @Suppress("DEPRECATION")
        assertTrue(WebTabHibernationStore.shouldHibernateBackgroundOnTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        @Suppress("DEPRECATION")
        assertFalse(WebTabHibernationStore.shouldAggressivelyTrimPreviews(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        @Suppress("DEPRECATION")
        assertFalse(WebTabHibernationStore.shouldAggressivelyTrimPreviews(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        @Suppress("DEPRECATION")
        assertTrue(WebTabHibernationStore.shouldAggressivelyTrimPreviews(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        @Suppress("DEPRECATION")
        assertTrue(WebTabHibernationStore.shouldAggressivelyTrimPreviews(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        @Suppress("DEPRECATION")
        assertTrue(WebTabHibernationStore.shouldAggressivelyTrimPreviews(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun hibernationStore_preservesLruOrderCachesSizesAndIsolatesOversizedBundles() {
        val store = WebTabHibernationStore(maxBundleKb = 512)
        val chunk200Kb = ByteArray(200 * 1024) { 1 }
        val chunk260Kb = ByteArray(260 * 1024) { 2 }
        val oversized600Kb = ByteArray(600 * 1024) { 3 }

        val b1 = Bundle().apply { putByteArray("data", chunk200Kb) }
        val b2 = Bundle().apply { putByteArray("data", chunk200Kb) }
        val b3 = Bundle().apply { putByteArray("data", chunk200Kb) }
        val expectedB1Kb = WebTabHibernationStore.measureBundleKb(b1)

        store.saveBundle("oldest", b1)
        store.saveBundle("newer", b2)
        assertEquals(2, store.savedCount())
        assertTrue(store.hasSavedBundle("oldest"))
        assertEquals(expectedB1Kb * 2, store.approximateSizeKb())

        // Oversized bundle must not wipe healthy cached bundles, and must clear stale data for its own tabId.
        store.saveBundle("huge", Bundle().apply { putByteArray("data", oversized600Kb) })
        assertFalse(store.hasSavedBundle("huge"))
        assertTrue(store.hasSavedBundle("oldest"))
        assertTrue(store.hasSavedBundle("newer"))

        // Updating an existing tab must replace its cached size rather than double-counting.
        val b2Updated = Bundle().apply { putByteArray("data", chunk260Kb) }
        val expectedB2UpdatedKb = WebTabHibernationStore.measureBundleKb(b2Updated)
        store.saveBundle("newer", b2Updated)
        assertEquals(expectedB1Kb + expectedB2UpdatedKb, store.approximateSizeKb())

        // Re-check count/existence before eviction; "oldest" must still be evicted first.
        assertEquals(2, store.savedCount())
        assertTrue(store.hasSavedBundle("oldest"))
        store.saveBundle("newest", b3)
        assertFalse(store.hasSavedBundle("oldest"))
        assertTrue(store.hasSavedBundle("newer"))
        assertTrue(store.hasSavedBundle("newest"))

        // Updating "newer" with an oversized bundle drops stale "newer" while keeping "newest".
        store.saveBundle("newer", Bundle().apply { putByteArray("data", oversized600Kb) })
        assertFalse(store.hasSavedBundle("newer"))
        assertTrue(store.hasSavedBundle("newest"))
        assertEquals(WebTabHibernationStore.measureBundleKb(b3), store.approximateSizeKb())

        store.clear()
        assertEquals(0, store.savedCount())
        assertEquals(0, store.approximateSizeKb())
    }

    @Test
    fun selectPoolEvictionCandidates_enforcesSoftCapWhenRamSaverDisabled() {
        val now = 1_000_000L
        val ids = (1..12).map { "tab_$it" }
        val tabs = ids.associateWith { id ->
            BrowserTabModel(id = id, url = "https://$id.example", lastActiveAt = now)
        }
        val candidates = WebTabHibernationStore.selectPoolEvictionCandidates(
            liveOrderOldestFirst = ids,
            tabsById = tabs,
            activeTabId = "tab_12",
            preferences = BrowserPreferences(ramSaverEnabled = false),
            nowMs = now,
            protectedTabIds = setOf("tab_1")
        )

        assertEquals(10, WebTabHibernationStore.UNSAVED_POOL_SOFT_CAP)
        assertEquals(listOf("tab_2", "tab_3"), candidates)
    }

    @Test
    fun tabsScreen_rendersManyTabControlsSleepingBadgesAndBatchSleep() {
        val tabs = listOf(
            BrowserTabModel(id = "t2", title = "GitHub", url = "https://github.com", isSleeping = true),
            BrowserTabModel(id = "t3", title = "Docs Dupe", url = "https://kotlinlang.org"),
            BrowserTabModel(id = "t4", title = "MDN", url = "https://developer.mozilla.org"),
            BrowserTabModel(id = "t5", title = "Android", url = "https://developer.android.com"),
            BrowserTabModel(id = "t1", title = "Docs", url = "https://kotlinlang.org/"),
            BrowserTabModel(id = "t6", title = "Wiki", url = "https://wikipedia.org")
        )
        var sleepInactiveCalled = false
        var cleanDupesCalled = false
        var batchSleptIds: Set<String> = emptySet()

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabsScreen(
                    tabs = tabs,
                    activeTabId = "t1",
                    tabViewMode = TabViewMode.CARD,
                    tabPreviewEnabled = false,
                    themeMode = AppThemeMode.LIGHT,
                    startBackgroundMode = StartBackgroundMode.SOLID,
                    startWallpaperUri = "",
                    previewProvider = { _, _ -> null },
                    onChangeViewMode = {},
                    onSelectTab = {},
                    onCloseTab = {},
                    onNewTab = {},
                    onCloseAll = {},
                    onSleepInactiveTabs = { sleepInactiveCalled = true },
                    onSleepTabs = { batchSleptIds = it },
                    onCloseDuplicateTabs = { cleanDupesCalled = true },
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("tabs_memory_status_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_sleeping_badge_t2", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("tabs_sleep_inactive_button").performScrollTo().performClick()
        assertTrue(sleepInactiveCalled)

        composeRule.onNodeWithTag("tabs_clean_duplicates_button").performScrollTo().performClick()
        assertTrue(cleanDupesCalled)

        composeRule.onNodeWithTag("tabs_jump_active_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("tabs_select_mode_button").performClick()
        composeRule.onNodeWithTag("tabs_selection_all_button").performClick()
        composeRule.onNodeWithTag("tabs_batch_sleep_button").assertIsDisplayed().performClick()
        assertTrue(batchSleptIds.contains("t4"))
    }

    @Test
    fun memorySaverSettingsSection_togglesModeSelectsLevelAndSleepsBackgroundTabs() {
        var prefs by mutableStateOf(BrowserPreferences())
        var manualSleepClicks = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                MemorySaverSettingsSection(
                    preferences = prefs,
                    memoryStats = PoolMemoryStats(
                        liveWebViewCount = 3,
                        savedStateCount = 4,
                        savedStateApproxKb = 256,
                        previewCacheKb = 512,
                        totalHibernatedCount = 4
                    ),
                    liveTabsCount = 3,
                    sleepingTabsCount = 4,
                    awakeBackgroundTabsCount = 2,
                    onRamSaverEnabledChange = { prefs = prefs.copy(ramSaverEnabled = it) },
                    onRamSaverLevelChange = { prefs = prefs.copy(ramSaverLevel = it) },
                    onSleepBackgroundTabsNow = { manualSleepClicks++ }
                )
            }
        }

        composeRule.onNodeWithTag("settings_memory_live_stats_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("ram_saver_level_aggressive").performClick()
        assertEquals(RamSaverLevel.AGGRESSIVE, prefs.ramSaverLevel)

        composeRule.onNodeWithTag("settings_sleep_inactive_tabs_button")
            .assertIsEnabled()
            .performClick()
        assertEquals(1, manualSleepClicks)

        composeRule.onNodeWithTag("setting_ram_saver_enabled").performClick()
        assertFalse(prefs.ramSaverEnabled)
    }
}
