package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import java.util.concurrent.Executor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import com.example.core.common.UrlUtils
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.TabViewMode
import com.example.core.network.FaviconExtractor
import com.example.core.network.NetworkClientFactory
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import com.example.feature.tabs.ui.TabsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TabCloseSelectionTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    @Test
    fun closeTab_returnsToPreviousActiveTabInsteadOfTrailingNewTab() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, repo) = createInMemoryBrowserDeps(context)
        val (store, vm) = createViewModel(repo)

        try {
            val initialTabId = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://alpha.example")
            val tabA = vm.uiState.value.activeTabId
            vm.openUrlInNewTab(UrlUtils.START_PAGE_URL)
            val trailingNewTab = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://gamma.example")
            val tabC = vm.uiState.value.activeTabId

            // Revisit tabA then tabC, leaving trailingNewTab behind tabC in the list
            vm.selectTab(tabA)
            vm.selectTab(tabC)
            assertEquals(tabC, vm.uiState.value.activeTabId)

            // Closing tabC must return to previous tabA, NOT trailingNewTab (Start Page)
            vm.closeTab(tabC)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(tabA, vm.uiState.value.activeTabId)
            assertEquals("https://alpha.example", vm.uiState.value.activeTab?.url)

            // Closing tabA then falls back to the remaining previous tab (trailingNewTab)
            vm.closeTab(tabA)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(trailingNewTab, vm.uiState.value.activeTabId)
            assertTrue(vm.uiState.value.tabs.any { it.id == initialTabId })
        } finally {
            closeViewModelAndDb(store, vm, db)
        }
    }

    @Test
    fun closeTab_prefersSameModeBeforeCrossMode_andWakesSleepingPreviousTab() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, repo) = createInMemoryBrowserDeps(context)
        val (store, vm) = createViewModel(repo)

        try {
            vm.openUrlInNewTab("https://std1.example")
            val s1 = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://std2.example")
            val s2 = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://priv1.example", isIncognito = true)
            val p1 = vm.uiState.value.activeTabId
            vm.onPageFinished(p1, "https://priv1.example", "Private 1", canGoBack = false, canGoForward = false)
            vm.openUrlInNewTab("https://priv2.example", isIncognito = true)
            val p2 = vm.uiState.value.activeTabId

            // Activation order: s1 -> p1 -> s2 -> p2
            vm.selectTab(p1)
            vm.selectTab(s2)
            vm.selectTab(p2)
            vm.sleepTabs(setOf(p1))
            assertTrue(vm.uiState.value.tabs.first { it.id == p1 }.isSleeping)

            // Closing p2 should pick p1 (same Private mode) and wake it up
            vm.closeTab(p2)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(p1, vm.uiState.value.activeTabId)
            assertFalse(vm.uiState.value.activeTab?.isSleeping == true)

            // Closing last Private tab p1 should return to s2 (previous Standard tab), not s1
            vm.closeTab(p1)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(s2, vm.uiState.value.activeTabId)
            assertTrue(vm.uiState.value.tabs.any { it.id == s1 })
        } finally {
            closeViewModelAndDb(store, vm, db)
        }
    }

    @Test
    fun closeGroupAndTabs_andBatchCloseTabs_returnToPreviousActiveTab() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, repo) = createInMemoryBrowserDeps(context)
        val (store, vm) = createViewModel(repo)

        try {
            vm.openUrlInNewTab("https://prev.example")
            val prevTab = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://group-1.example")
            val g1 = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://group-2.example")
            val g2 = vm.uiState.value.activeTabId
            vm.openUrlInNewTab(UrlUtils.START_PAGE_URL) // trailing New Tab

            vm.createGroupForTabs(setOf(g1, g2), "Batch", 0xFF4285F4L)
            val groupId = vm.uiState.value.tabGroups.single().id

            // Focus prevTab -> g2 so prevTab is MRU before the closed group
            vm.selectTab(prevTab)
            vm.selectTab(g2)
            vm.closeGroupAndTabs(groupId)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(prevTab, vm.uiState.value.activeTabId)

            // Now create a trailing Start Page, open two web tabs, visit first -> second, batch-close second
            vm.openUrlInNewTab(UrlUtils.START_PAGE_URL)
            vm.openUrlInNewTab("https://batch-keep.example")
            val keepId = vm.uiState.value.activeTabId
            vm.openUrlInNewTab("https://batch-close.example")
            val closeId = vm.uiState.value.activeTabId

            vm.selectTab(keepId)
            vm.selectTab(closeId)
            vm.closeTabs(setOf(closeId))
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(keepId, vm.uiState.value.activeTabId)
        } finally {
            closeViewModelAndDb(store, vm, db)
        }
    }

    @Test
    fun tabsScreen_closingLastPrivateTab_switchesToRemainingStandardTabs() {
        val stdTab = BrowserTabModel(id = "std-1", title = "Docs", url = "https://kotlinlang.org", isIncognito = false)
        val privTab = BrowserTabModel(id = "priv-1", title = "Private", url = "https://duckduckgo.com", isIncognito = true)
        var tabList by mutableStateOf(listOf(stdTab, privTab))
        var activeId by mutableStateOf(privTab.id)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabsScreen(
                    tabs = tabList,
                    activeTabId = activeId,
                    tabViewMode = TabViewMode.CARD,
                    tabPreviewEnabled = false,
                    themeMode = AppThemeMode.LIGHT,
                    startBackgroundMode = StartBackgroundMode.SOLID,
                    startWallpaperUri = "",
                    previewProvider = { _, _ -> null },
                    onChangeViewMode = {},
                    onSelectTab = { activeId = it },
                    onCloseTab = { closedId ->
                        tabList = tabList.filterNot { it.id == closedId }
                        activeId = tabList.firstOrNull()?.id.orEmpty()
                    },
                    onNewTab = {},
                    onCloseAll = {},
                    onBack = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tab_card_priv-1").assertIsDisplayed()
        composeRule.onNodeWithTag("close_tab_priv-1").performClick()
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("tab_card_priv-1").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("tab_card_std-1").assertIsDisplayed()
    }
}
