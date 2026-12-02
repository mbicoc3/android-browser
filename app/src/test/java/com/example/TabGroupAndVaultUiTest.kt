package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.TabViewMode
import com.example.core.network.FaviconExtractor
import com.example.core.network.NetworkClientFactory
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.ui.theme.OrbitTabGroupColors
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.browser.ui.BrowserGroupBar
import com.example.feature.browser.viewmodel.BrowserTabGroupHandler
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.model.VaultSecuritySettings
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import com.example.feature.passwords.ui.VaultGateScreen
import com.example.feature.passwords.viewmodel.PasswordsUiState
import com.example.feature.passwords.viewmodel.PasswordsViewModel
import com.example.feature.tabs.ui.TabsScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TabGroupAndVaultUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createInMemoryDeps(context: Context): Pair<OrbitDatabase, BrowserRepository> {
        val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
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

    @Test
    fun tabGroupHandler_managesLifecycleAutoGroupingAndSkipsIncognitoPersistence() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, repo) = createInMemoryDeps(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            val t1 = BrowserTabModel(id = "t1", title = "GitHub Repo", url = "https://github.com/a/b")
            val t2 = BrowserTabModel(id = "t2", title = "GitHub Issues", url = "https://github.com/a/b/issues")
            val t3 = BrowserTabModel(id = "t3", title = "Wikipedia", url = "https://en.wikipedia.org/wiki/Kotlin")
            val p1 = BrowserTabModel(id = "p1", title = "Private Search", url = "https://duckduckgo.com", isIncognito = true)

            val stateFlow = MutableStateFlow(
                BrowserUiState(
                    tabs = listOf(t1, t2, t3, p1),
                    activeTabId = t1.id
                )
            )
            val handler = BrowserTabGroupHandler(
                scope = scope,
                uiState = stateFlow,
                repository = repo,
                persistTabById = {}
            )

            // 1. Auto-group by domain should group the two github.com tabs into "GitHub"
            handler.autoGroupTabsByDomain(isIncognitoMode = false)
            val groupsAfterAuto = stateFlow.value.tabGroups
            assertEquals(1, groupsAfterAuto.size)
            val githubGroup = groupsAfterAuto.first()
            assertEquals("GitHub", githubGroup.title)
            assertEquals(githubGroup.id, stateFlow.value.tabs.first { it.id == "t1" }.groupId)
            assertEquals(githubGroup.id, stateFlow.value.tabs.first { it.id == "t2" }.groupId)
            assertNull(stateFlow.value.tabs.first { it.id == "t3" }.groupId)

            // Wait for coroutine DB save and verify Room persistence
            awaitCondition { db.tabGroupDao().getAllSnapshot().size == 1 }
            assertEquals(1, db.tabGroupDao().getAllSnapshot().size)

            // 2. Rename, recolor, and toggle collapse
            val altColor = OrbitTabGroupColors[2].second
            handler.renameAndRecolorGroup(githubGroup.id, "Code Work", altColor)
            handler.toggleGroupCollapsed(githubGroup.id)
            val updatedGroup = stateFlow.value.tabGroups.first { it.id == githubGroup.id }
            assertEquals("Code Work", updatedGroup.title)
            assertEquals(altColor, updatedGroup.colorHex)
            assertTrue(updatedGroup.isCollapsed)

            // 3. Incognito group should exist in state but NEVER persist in Room
            handler.createGroupForTab(p1.id, "Stealth")
            val incGroup = stateFlow.value.tabGroups.firstOrNull { it.isIncognito }
            assertNotNull(incGroup)
            assertEquals("Stealth", incGroup?.title)
            kotlinx.coroutines.delay(150)
            assertFalse(db.tabGroupDao().getAllSnapshot().any { it.id == incGroup?.id })

            // Cross-mode assignment must be ignored
            handler.assignTabToGroup(t3.id, incGroup!!.id)
            assertNull(stateFlow.value.tabs.first { it.id == "t3" }.groupId)

            // 4. Same-mode assignment, removal, ungroup, and closeGroupAndTabs
            handler.assignTabToGroup(t3.id, githubGroup.id)
            assertEquals(githubGroup.id, stateFlow.value.tabs.first { it.id == "t3" }.groupId)
            handler.removeTabFromGroup(t3.id)
            assertNull(stateFlow.value.tabs.first { it.id == "t3" }.groupId)

            handler.closeGroupAndTabs(githubGroup.id, onDestroyTab = {})
            assertFalse(stateFlow.value.tabs.any { it.id == "t1" || it.id == "t2" })
            assertFalse(stateFlow.value.tabGroups.any { it.id == githubGroup.id })
            awaitCondition { db.tabGroupDao().getAllSnapshot().none { it.id == githubGroup.id } }
            assertTrue(db.tabGroupDao().getAllSnapshot().none { it.id == githubGroup.id })
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            db.close()
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long = 2_000L, check: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            kotlinx.coroutines.delay(25)
        }
    }

    @Test
    fun tabsScreen_andBrowserGroupBar_renderControlsAndDispatchGroupActions() {
        val group = TabGroupModel(
            id = "grp-1",
            title = "Research",
            colorHex = OrbitTabGroupColors[0].second,
            isCollapsed = false,
            isIncognito = false
        )
        val tab1 = BrowserTabModel(id = "tab-1", title = "Kotlin Docs", url = "https://kotlinlang.org", groupId = "grp-1")
        val tab2 = BrowserTabModel(id = "tab-2", title = "Android", url = "https://developer.android.com", groupId = "grp-1")
        val tab3 = BrowserTabModel(id = "tab-3", title = "News", url = "https://news.ycombinator.com", groupId = null)

        var autoGrouped = false
        var selectedFromBar: String? = null
        var addedInGroup = false
        var openedTabsFromBar = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier.weight(1f)
                    ) {
                        TabsScreen(
                            tabs = listOf(tab1, tab2, tab3),
                            activeTabId = tab1.id,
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
                            tabGroups = listOf(group),
                            onAutoGroupTabs = { autoGrouped = true },
                            onBack = {}
                        )
                    }
                    BrowserGroupBar(
                        group = group,
                        groupTabs = listOf(tab1, tab2),
                        activeTabId = tab1.id,
                        onSelectTab = { selectedFromBar = it },
                        onNewTabInGroup = { addedInGroup = true },
                        onOpenTabs = { openedTabsFromBar = true }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tabs_auto_group_button").assertIsDisplayed().performClick()
        assertTrue(autoGrouped)
        composeRule.onNodeWithTag("tabs_new_group_button").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_card_tab-3").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_group_section_grp-1").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tab_group_detail_sheet_grp-1").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_card_tab-1").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_card_tab-2").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_group_add_grp-1").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_group_menu_grp-1").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_card_tab-1").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tabs_mode_private").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("tab_card_tab-3").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("tabs_mode_standard").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tab_card_tab-3").assertIsDisplayed()

        composeRule.onNodeWithTag("browser_group_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("browser_group_chip_tab-2").performClick()
        assertEquals("tab-2", selectedFromBar)

        composeRule.onNodeWithTag("browser_group_add_tab").performClick()
        assertTrue(addedInGroup)

        composeRule.onNodeWithTag("browser_group_title_pill").performClick()
        assertTrue(openedTabsFromBar)
    }

    @Test
    fun vaultGateScreen_phoneLockOnlyVault_hidesMasterPasswordInputsWhenDeviceAuthActive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val biometricHelper = VaultBiometricKeystoreHelper()
        val localRepo = LocalVaultRepository(context, db.passwordVaultDao(), biometricHelper)
        val viewModelStore = ViewModelStore()
        val viewModel = ViewModelProvider(
            viewModelStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    PasswordsViewModel(
                        appContext = context,
                        localVaultRepository = localRepo,
                        protonPassIntegration = ProtonPassIntegration(context),
                        okHttpClient = NetworkClientFactory.createOkHttpClient()
                    ) as T
            }
        )[PasswordsViewModel::class.java]
        val fragmentActivity = Robolectric.buildActivity(FragmentActivity::class.java).create().get()

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalContext provides fragmentActivity) {
                    OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                        VaultGateScreen(
                            uiState = PasswordsUiState(
                                lockState = VaultLockState.LOCKED,
                                settings = VaultSecuritySettings(
                                    biometricAvailable = true,
                                    biometricEnabled = true,
                                    autoVaultWithoutMaster = true
                                )
                            ),
                            viewModel = viewModel,
                            biometricHelper = biometricHelper,
                            onBack = {}
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("vault_biometric_unlock_button").assertIsDisplayed()
            assertEquals(0, composeRule.onAllNodesWithTag("vault_unlock_password_input").fetchSemanticsNodes().size)
            assertEquals(0, composeRule.onAllNodesWithText("OR MASTER PASSWORD").fetchSemanticsNodes().size)
        } finally {
            viewModelStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            runBlocking { localRepo.closeAndJoin() }
            db.close()
        }
    }

    @Test
    fun tabGroupHandler_batchCreateAssignRemovePrunesEmptiedGroups() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, repo) = createInMemoryDeps(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            val t1 = BrowserTabModel(id = "bt1", title = "Docs", url = "https://kotlinlang.org")
            val t2 = BrowserTabModel(id = "bt2", title = "Guide", url = "https://developer.android.com")
            val t3 = BrowserTabModel(id = "bt3", title = "Mail", url = "https://mail.example.com")
            val stateFlow = MutableStateFlow(BrowserUiState(tabs = listOf(t1, t2, t3), activeTabId = t1.id))
            val handler = BrowserTabGroupHandler(
                scope = scope,
                uiState = stateFlow,
                repository = repo,
                persistTabById = {}
            )

            handler.createGroupForTabs(setOf("bt1", "bt2"), "Work", OrbitTabGroupColors[1].second)
            val created = stateFlow.value.tabGroups.single()
            assertEquals("Work", created.title)
            assertEquals(created.id, stateFlow.value.tabs.first { it.id == "bt1" }.groupId)
            assertEquals(created.id, stateFlow.value.tabs.first { it.id == "bt2" }.groupId)
            assertNull(stateFlow.value.tabs.first { it.id == "bt3" }.groupId)

            handler.assignTabsToGroup(setOf("bt3"), created.id)
            assertEquals(created.id, stateFlow.value.tabs.first { it.id == "bt3" }.groupId)

            handler.removeTabsFromGroups(setOf("bt1", "bt2", "bt3"))
            assertTrue(stateFlow.value.tabs.all { it.groupId == null })
            assertTrue(stateFlow.value.tabGroups.isEmpty())
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            db.close()
        }
    }

    @Test
    fun tabsScreen_selectionModeDispatchesBatchMoveAndClose() {
        val tab1 = BrowserTabModel(id = "sel-1", title = "Alpha", url = "https://alpha.example")
        val tab2 = BrowserTabModel(id = "sel-2", title = "Beta", url = "https://beta.example")
        val tab3 = BrowserTabModel(id = "sel-3", title = "Gamma", url = "https://gamma.example")

        var createdIds: Set<String> = emptySet()
        var closedIds: Set<String> = emptySet()

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabsScreen(
                    tabs = listOf(tab1, tab2, tab3),
                    activeTabId = tab1.id,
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
                    onCreateGroupForTabs = { ids, _, _ -> createdIds = ids },
                    onCloseTabs = { ids -> closedIds = ids },
                    onBack = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tabs_select_mode_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tabs_selection_dock").assertIsDisplayed()

        composeRule.onNodeWithTag("tab_card_sel-1").performClick()
        composeRule.onNodeWithTag("tab_card_sel-2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tabs_selection_count").assertIsDisplayed()

        composeRule.onNodeWithTag("tabs_batch_move_group_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tab_group_create_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf("sel-1", "sel-2"), createdIds)

        // Enter selection again and verify batch close
        composeRule.onNodeWithTag("tabs_select_mode_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tabs_selection_all_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tabs_batch_close_button").performClick()
        assertEquals(setOf("sel-1", "sel-2", "sel-3"), closedIds)
    }
}
