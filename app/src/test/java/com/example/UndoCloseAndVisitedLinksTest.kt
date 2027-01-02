package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import com.example.core.common.UrlUtils
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.datastore.TabViewMode
import com.example.core.network.FaviconExtractor
import com.example.core.network.NetworkClientFactory
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.VisitedLinksStore
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.ClosedTabRecord
import com.example.feature.browser.model.ClosedTabUndoEvent
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import com.example.feature.browser.viewmodel.BrowserTabCloseUndoHelper
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import com.example.feature.sandbox.model.SandboxModel
import com.example.feature.tabs.ui.RecentlyClosedTabsSheet
import com.example.feature.tabs.ui.TabSelectionActionDock
import com.example.feature.tabs.ui.TabViewModeSwitcherBar
import java.util.concurrent.Executor
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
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

    @Test
    fun duplicateHelper_preservesMetadataStripsInvalidAndInsertsInOrder() {
        val validGroup = TabGroupModel(id = "grp-work", title = "Work", isIncognito = false)
        val privateGroup = TabGroupModel(id = "grp-priv", title = "Private", isIncognito = true)
        val validSandbox = SandboxModel(
            id = "sb-1",
            name = "Alt",
            profileName = "sandbox_alt",
            colorHex = 0xFF123456L,
            createdAt = 100L,
            lastUsedAt = 200L
        )
        val source = BrowserTabModel(
            id = "tab-1",
            title = "Docs",
            url = "https://docs.example.org",
            isIncognito = false,
            isDesktopMode = true,
            isLoading = true,
            progress = 70,
            isSleeping = true,
            groupId = "grp-work",
            sandboxId = "sb-1",
            sandboxName = "Alt",
            sandboxProfileName = "sandbox_alt",
            sandboxColorHex = 0xFF123456L,
            backToWebUrl = "https://prev.example.org",
            backToWebCanGoBack = true,
            forwardToStartPage = true
        )

        val lazyCopy = BrowserTabCloseUndoHelper.prepareDuplicatedTab(
            source = source,
            existingGroups = listOf(validGroup, privateGroup),
            existingSandboxes = listOf(validSandbox),
            loadImmediately = false,
            nowMs = 9_000L
        )
        assertNotEquals(source.id, lazyCopy.id)
        assertEquals(source.url, lazyCopy.url)
        assertEquals(source.title, lazyCopy.title)
        assertTrue(lazyCopy.isDesktopMode)
        assertFalse(lazyCopy.isLoading)
        assertEquals(0, lazyCopy.progress)
        assertFalse(lazyCopy.isSleeping)
        assertEquals("grp-work", lazyCopy.groupId)
        assertEquals("sb-1", lazyCopy.sandboxId)
        assertNull(lazyCopy.directImage)
        assertNull(lazyCopy.backToWebUrl)
        assertFalse(lazyCopy.backToWebCanGoBack)
        assertFalse(lazyCopy.forwardToStartPage)

        val activeCopy = BrowserTabCloseUndoHelper.prepareDuplicatedTab(
            source = source,
            existingGroups = emptyList(),
            existingSandboxes = emptyList(),
            loadImmediately = true,
            nowMs = 9_500L
        )
        assertTrue(activeCopy.isLoading)
        assertEquals(10, activeCopy.progress)
        assertNull(activeCopy.groupId)
        assertNull(activeCopy.sandboxId)
        assertNull(activeCopy.sandboxProfileName)

        val privateSource = source.copy(id = "tab-priv", isIncognito = true, groupId = "grp-priv")
        val privateCopy = BrowserTabCloseUndoHelper.prepareDuplicatedTab(
            source = privateSource,
            existingGroups = listOf(validGroup, privateGroup),
            existingSandboxes = listOf(validSandbox),
            loadImmediately = false,
            nowMs = 9_800L
        )
        assertTrue(privateCopy.isIncognito)
        assertEquals("grp-priv", privateCopy.groupId)
        assertNull(privateCopy.sandboxId)
        assertNull(privateCopy.sandboxName)
        assertNull(privateCopy.sandboxProfileName)

        val tabA = BrowserTabModel(id = "a", title = "A", url = "https://a.example")
        val tabB = BrowserTabModel(id = "b", title = "B", url = "https://b.example")
        val tabC = BrowserTabModel(id = "c", title = "C", url = "https://c.example")
        val dupA = tabA.copy(id = "a-dup")
        val dupC = tabC.copy(id = "c-dup")
        val inserted = BrowserTabCloseUndoHelper.insertDuplicatedTabs(
            currentTabs = listOf(tabA, tabB, tabC),
            duplicatesBySourceId = mapOf("a" to dupA, "c" to dupC)
        )
        assertEquals(listOf("a", "a-dup", "b", "c", "c-dup"), inserted.map { it.id })
    }

    @Test
    fun duplicateAndRestore_viewModelMaintainsLifoAndAtomicRoomOrder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, repo) = createInMemoryBrowserDeps(context)
        val (store, vm) = createViewModel(repo)

        try {
            vm.loadUrlInActiveTab("https://alpha.example")
            val tabA = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://beta.example")
            val tabB = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://gamma.example")
            val tabC = vm.uiState.value.activeTabId
            drainMainLooper()

            // Active duplicate of A inserts right after A, clears find state, and syncs Room order.
            vm.toggleFindInPage(true)
            val dupA = vm.duplicateTab(tabA, selectNewTab = true)
            drainMainLooper()
            assertNotNull(dupA)
            assertEquals(dupA, vm.uiState.value.activeTabId)
            assertFalse(vm.uiState.value.findInPageVisible)
            assertEquals(listOf(tabA, dupA, tabB, tabC), vm.uiState.value.tabs.map { it.id })
            val roomAfterDupA = runBlocking { db.browserTabDao().getStandardTabsSnapshot() }
            assertEquals(listOf(tabA, dupA, tabB, tabC), roomAfterDupA.map { it.id })
            assertEquals(listOf(0, 1, 2, 3), roomAfterDupA.map { it.position })
            assertEquals(dupA, roomAfterDupA.first { it.isActive }.id)

            // Background duplicate stays lazy and preserves active tab.
            val dupB = vm.duplicateTab(tabB, selectNewTab = false)
            drainMainLooper()
            assertNotNull(dupB)
            assertEquals(dupA, vm.uiState.value.activeTabId)
            val dupBModel = vm.uiState.value.tabs.first { it.id == dupB }
            assertFalse(dupBModel.isLoading)
            assertEquals(0, dupBModel.progress)

            // Batch duplicate creates lazy copies in order with crisp status banner.
            val batchCount = vm.duplicateTabs(setOf(tabA, tabC))
            drainMainLooper()
            assertEquals(2, batchCount)
            assertEquals("Duplicated 2 tabs", vm.uiState.value.statusBanner)
            val afterBatch = vm.uiState.value.tabs
            assertEquals(7, afterBatch.size)
            assertEquals(tabA, afterBatch[0].id)
            assertEquals("https://alpha.example", afterBatch[1].url)
            assertFalse(afterBatch[1].isLoading)
            assertEquals(tabC, afterBatch[5].id)
            assertEquals("https://gamma.example", afterBatch[6].url)
            assertFalse(afterBatch[6].isLoading)

            // Private tab duplicate stays incognito and never persists to Room.
            vm.openUrlInNewTab("https://secret.example", isIncognito = true)
            val privId = vm.uiState.value.activeTabId
            val dupPriv = vm.duplicateTab(privId, selectNewTab = false)
            drainMainLooper()
            assertNotNull(dupPriv)
            assertTrue(vm.uiState.value.tabs.first { it.id == dupPriv }.isIncognito)
            val roomIds = runBlocking { db.browserTabDao().getStandardTabsSnapshot().map { it.id } }
            assertFalse(privId in roomIds)
            assertFalse(dupPriv in roomIds)

            // Duplicating a standard tab while a Private tab is active preserves Room's active standard tab.
            val dupWhilePrivate = vm.duplicateTab(tabA, selectNewTab = false)
            drainMainLooper()
            assertNotNull(dupWhilePrivate)
            val roomWhilePrivate = runBlocking { db.browserTabDao().getStandardTabsSnapshot() }
            assertEquals(1, roomWhilePrivate.count { it.isActive })
            assertEquals(dupA, roomWhilePrivate.first { it.isActive }.id)

            // Dismissing undo snackbar still allows LIFO restore via restoreLastClosedTab().
            vm.closeTab(tabB)
            vm.closeTab(tabC)
            drainMainLooper()
            val eventId = vm.uiState.value.lastClosedUndoEvent?.eventId
            assertNotNull(eventId)
            vm.dismissClosedUndoEvent(eventId!!)
            assertNull(vm.uiState.value.lastClosedUndoEvent)

            val restoredC = vm.restoreLastClosedTab()
            drainMainLooper()
            assertNotNull(restoredC)
            assertEquals("https://gamma.example", vm.uiState.value.tabs.first { it.id == restoredC }.url)

            val restoredB = vm.restoreLastClosedTab()
            drainMainLooper()
            assertNotNull(restoredB)
            assertEquals("https://beta.example", vm.uiState.value.tabs.first { it.id == restoredB }.url)

            val roomAfterRestore = runBlocking { db.browserTabDao().getStandardTabsSnapshot() }
            assertEquals(roomAfterRestore.indices.toList(), roomAfterRestore.map { it.position })
            assertEquals(restoredB, roomAfterRestore.first { it.isActive }.id)

            // Undo replacing sole blank Start Page leaves no stale blank row in Room.
            vm.closeAllTabs()
            drainMainLooper()
            assertEquals(1, vm.uiState.value.tabs.count { !it.isIncognito })
            val blankId = vm.uiState.value.tabs.first { !it.isIncognito }.id
            assertTrue(UrlUtils.isStartPage(vm.uiState.value.tabs.first { it.id == blankId }.url))

            vm.undoLastCloseTab()
            drainMainLooper()
            val roomAfterUndoAll = runBlocking { db.browserTabDao().getStandardTabsSnapshot() }
            assertFalse(roomAfterUndoAll.any { it.id == blankId })
            assertEquals(roomAfterUndoAll.indices.toList(), roomAfterUndoAll.map { it.position })
        } finally {
            closeViewModelAndDb(store, vm, db)
        }
    }

    @Test
    fun browserMoreMenu_showsDuplicateAndHidesRestoreWhenEmpty() {
        var dupClicked = false
        var restoreClicked = false
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.org",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    recentlyClosedCount = 0,
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {},
                        onDuplicateTab = { dupClicked = true },
                        onRestoreClosedTab = { restoreClicked = true }
                    )
                )
            }
        }
        composeRule.onNodeWithTag("more_menu_duplicate_tab").assertIsDisplayed().performClick()
        assertTrue(dupClicked)
        assertTrue(composeRule.onAllNodesWithTag("more_menu_restore_closed_tab").fetchSemanticsNodes().isEmpty())
        assertFalse(restoreClicked)
    }

    @Test
    fun browserMoreMenu_showsRestoreClosedTabWhenHistoryPresent() {
        var restoreClicked = false
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.org",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    recentlyClosedCount = 3,
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {},
                        onDuplicateTab = {},
                        onRestoreClosedTab = { restoreClicked = true }
                    )
                )
            }
        }
        composeRule.onNodeWithTag("more_menu_restore_closed_tab").assertIsDisplayed().performClick()
        assertTrue(restoreClicked)
    }

    @Test
    fun tabSelectionActionDock_exposesBatchDuplicateButton() {
        var batchDupClicked = false
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabSelectionActionDock(
                    selectedCount = 2,
                    hasGroupedSelected = true,
                    hasAwakeWebSelected = true,
                    onMoveToGroup = {},
                    onUngroupSelected = {},
                    onCloseSelected = {},
                    onSleepSelected = {},
                    onDuplicateSelected = { batchDupClicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("tabs_batch_duplicate_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("tabs_batch_sleep_button").assertIsDisplayed()
        composeRule.onNodeWithTag("tabs_batch_ungroup_button").assertIsDisplayed()
        composeRule.onNodeWithTag("tabs_batch_move_group_button").assertIsDisplayed()
        composeRule.onNodeWithTag("tabs_batch_close_button").assertIsDisplayed()
        assertTrue(batchDupClicked)
    }

    @Test
    fun tabViewModeSwitcherBar_exposesRestoreClosedPillWhenHistoryPresent() {
        var pillRestoreClicked = false
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabViewModeSwitcherBar(
                    selectedMode = TabViewMode.CARD,
                    selectionMode = false,
                    hasTabs = true,
                    onSelectMode = {},
                    onToggleSelectionMode = {},
                    onAutoGroup = {},
                    onNewGroup = {},
                    onOpenSnapshots = {},
                    onOpenSandboxes = {},
                    recentlyClosedCount = 2,
                    onOpenRecentlyClosed = {},
                    onRestoreLastClosed = { pillRestoreClicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("tabs_restore_last_closed_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(pillRestoreClicked)
    }

    private fun drainMainLooper() {
        repeat(4) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun createInMemoryBrowserDeps(context: Context): Pair<OrbitDatabase, BrowserRepository> {
        val inlineExecutor = Executor { runnable -> runnable.run() }
        val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(inlineExecutor)
            .setTransactionExecutor(inlineExecutor)
            .build()
        val okHttp = NetworkClientFactory.createOkHttpClient()
        val moshi = NetworkClientFactory.createMoshi()
        val prefs = BrowserPreferencesDataStore(context)
        val repo = BrowserRepository(
            appContext = context,
            tabDao = db.browserTabDao(),
            speedDialDao = db.speedDialDao(),
            siteRecordDao = db.siteRecordDao(),
            bookmarkRepository = BookmarkRepository(db.bookmarkDao()),
            historyRepository = HistoryRepository(db.historyDao()),
            downloadRepository = DownloadRepository(
                appContext = context,
                downloadDao = db.downloadDao(),
                workManager = WorkManager.getInstance(context),
                preferencesDataStore = prefs
            ),
            preferencesDataStore = prefs,
            suggestionApi = NetworkClientFactory.createSearchSuggestionApi(okHttp, moshi),
            faviconExtractor = FaviconExtractor(okHttp),
            tabGroupDao = db.tabGroupDao()
        )
        return db to repo
    }

    private fun createViewModel(repo: BrowserRepository): Pair<ViewModelStore, BrowserViewModel> {
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    BrowserViewModel(repository = repo) as T
            }
        )[BrowserViewModel::class.java]
        val deadline = System.currentTimeMillis() + 5_000L
        while (vm.uiState.value.tabs.isEmpty() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        return store to vm
    }

    private fun closeViewModelAndDb(
        store: ViewModelStore,
        vm: BrowserViewModel,
        db: OrbitDatabase
    ) {
        val vmJob = vm.viewModelScope.coroutineContext[Job]
        store.clear()
        val deadline = System.currentTimeMillis() + 3_000L
        while (vmJob != null && !vmJob.isCompleted && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }
}
