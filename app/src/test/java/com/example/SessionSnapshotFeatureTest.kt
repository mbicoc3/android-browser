package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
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
import com.example.core.navigation.BrowserRoutes
import com.example.core.network.FaviconExtractor
import com.example.core.network.NetworkClientFactory
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.ui.theme.OrbitTabGroupColors
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import com.example.feature.sandbox.repository.SandboxRepository
import com.example.feature.snapshots.model.SessionSnapshotModel
import com.example.feature.snapshots.model.SessionSnapshotPayload
import com.example.feature.snapshots.model.SnapshotGroupEntry
import com.example.feature.snapshots.model.SnapshotTabEntry
import com.example.feature.snapshots.repository.SessionSnapshotRepository
import com.example.feature.snapshots.ui.SessionSnapshotsScreen
import com.example.feature.snapshots.viewmodel.SessionSnapshotsViewModel
import com.example.feature.tabs.ui.TabsScreen
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SessionSnapshotFeatureTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createInMemoryDeps(context: Context): Triple<OrbitDatabase, BrowserRepository, SandboxRepository> {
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
        val sandboxRepo = SandboxRepository(context, db.sandboxDao(), db.browserTabDao())
        return Triple(db, repo, sandboxRepo)
    }

    private suspend fun awaitCondition(timeoutMs: Long = 5_000L, check: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            delay(25)
        }
    }

    @Test
    fun migration11To12_createsSessionSnapshotsTable_preservingTabsAndGroups() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_11_to_12_test.db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `folder` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_history_visitedAt` ON `history` (`visitedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `browser_tabs` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `isIncognito` INTEGER NOT NULL, `isDesktopMode` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, `position` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `sandboxId` TEXT, `groupId` TEXT, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `tab_groups` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `colorHex` INTEGER NOT NULL, `isCollapsed` INTEGER NOT NULL DEFAULT 0, `position` INTEGER NOT NULL DEFAULT 0, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_tab_groups_position` ON `tab_groups` (`position`)")
        sqlite.execSQL("INSERT INTO `tab_groups` (`id`, `title`, `colorHex`, `isCollapsed`, `position`, `createdAt`, `updatedAt`) VALUES ('grp-v11', 'Dev', 4281909240, 0, 0, 1000, 1000)")
        sqlite.execSQL("INSERT INTO `browser_tabs` (`id`, `title`, `url`, `isIncognito`, `isDesktopMode`, `isActive`, `position`, `updatedAt`, `sandboxId`, `groupId`) VALUES ('tab-v11', 'Kotlin', 'https://kotlinlang.org', 0, 0, 1, 0, 1000, NULL, 'grp-v11')")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fileName` TEXT NOT NULL, `url` TEXT NOT NULL, `localPath` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `bytesDownloaded` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, `speedBytesPerSec` INTEGER NOT NULL DEFAULT 0, `chunkCount` INTEGER NOT NULL DEFAULT 1, `supportsRanges` INTEGER NOT NULL DEFAULT 0, `targetFolderUri` TEXT NOT NULL DEFAULT '', `targetFolderLabel` TEXT NOT NULL DEFAULT 'Downloads (Default)', `stagingPath` TEXT NOT NULL DEFAULT '', `wifiOnly` INTEGER NOT NULL DEFAULT 0, `status` TEXT NOT NULL, `workRequestId` TEXT NOT NULL, `errorMessage` TEXT, `createdAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `vault_notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `label` TEXT NOT NULL, `encryptedPayload` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `speed_dial` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `shortBadge` TEXT NOT NULL, `accentColorHex` INTEGER NOT NULL, `position` INTEGER NOT NULL, `iconPath` TEXT NOT NULL DEFAULT '', `collectionIndex` INTEGER NOT NULL DEFAULT 0)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `site_records` (`origin` TEXT NOT NULL, `host` TEXT NOT NULL, `title` TEXT NOT NULL, `lastVisitedAt` INTEGER NOT NULL, `visitCount` INTEGER NOT NULL, `cookieCount` INTEGER NOT NULL, `localStorageCount` INTEGER NOT NULL, `localStorageBytes` INTEGER NOT NULL, `sessionStorageCount` INTEGER NOT NULL, `sessionStorageBytes` INTEGER NOT NULL, `indexedDbCount` INTEGER NOT NULL, `cacheStorageCount` INTEGER NOT NULL, `serviceWorkerCount` INTEGER NOT NULL, `webStorageUsageBytes` INTEGER NOT NULL, `webStorageQuotaBytes` INTEGER NOT NULL, `lastInspectedAt` INTEGER NOT NULL, PRIMARY KEY(`origin`))")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_site_records_host` ON `site_records` (`host`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_site_records_lastVisitedAt` ON `site_records` (`lastVisitedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `filter_lists` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `sourceUrl` TEXT NOT NULL, `category` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `ruleCount` INTEGER NOT NULL, `cosmeticRuleCount` INTEGER NOT NULL, `lastUpdatedAt` INTEGER NOT NULL, `isBuiltIn` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `filter_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `rawRule` TEXT NOT NULL, `ruleType` TEXT NOT NULL, `domainFilter` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_filter_rules_enabled` ON `filter_rules` (`enabled`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_filter_rules_ruleType` ON `filter_rules` (`ruleType`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `offline_pages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `originalUrl` TEXT NOT NULL, `filePath` TEXT NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `savedAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_offline_pages_originalUrl` ON `offline_pages` (`originalUrl`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_offline_pages_savedAt` ON `offline_pages` (`savedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `credentials` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `normalizedDomain` TEXT NOT NULL, `usernameHint` TEXT, `folderId` TEXT, `isFavorite` INTEGER NOT NULL, `encryptedPayload` BLOB NOT NULL, `encryptionVersion` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_credentials_normalizedDomain` ON `credentials` (`normalizedDomain`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_credentials_folderId` ON `credentials` (`folderId`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_credentials_updatedAt` ON `credentials` (`updatedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `vault_metadata` (`id` TEXT NOT NULL, `encryptedDek` BLOB NOT NULL, `dekNonce` BLOB NOT NULL, `salt` BLOB NOT NULL, `argon2MemoryKb` INTEGER NOT NULL, `argon2Iterations` INTEGER NOT NULL, `argon2Parallelism` INTEGER NOT NULL, `verifierBlob` BLOB NOT NULL, `keystoreWrappedDek` BLOB, `keystoreDekNonce` BLOB, `biometricEnabled` INTEGER NOT NULL, `autoLockTimeoutMs` INTEGER NOT NULL, `lockOnBackground` INTEGER NOT NULL, `clipboardClearSeconds` INTEGER NOT NULL, `allowHttpAutofill` INTEGER NOT NULL, `neverSaveDomainsJson` TEXT NOT NULL, `encryptionVersion` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `credential_folders` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `password_history` (`id` TEXT NOT NULL, `credentialId` TEXT NOT NULL, `encryptedPassword` BLOB NOT NULL, `encryptionVersion` INTEGER NOT NULL, `changedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`credentialId`) REFERENCES `credentials`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_password_history_credentialId` ON `password_history` (`credentialId`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_password_history_changedAt` ON `password_history` (`changedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `backup_metadata` (`id` TEXT NOT NULL, `fileName` TEXT NOT NULL, `credentialCount` INTEGER NOT NULL, `backupVersion` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `sandboxes` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `profileName` TEXT NOT NULL, `pinnedDomain` TEXT NOT NULL DEFAULT '', `startUrl` TEXT NOT NULL DEFAULT '', `colorHex` INTEGER NOT NULL DEFAULT 4281909240, `iconKey` TEXT NOT NULL DEFAULT 'work', `keepLongTerm` INTEGER NOT NULL DEFAULT 1, `preferredCredentialId` TEXT, `createdAt` INTEGER NOT NULL, `lastUsedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sandboxes_profileName` ON `sandboxes` (`profileName`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_sandboxes_lastUsedAt` ON `sandboxes` (`lastUsedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `image_collections` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `imageUrl` TEXT NOT NULL, `sourcePageUrl` TEXT NOT NULL DEFAULT '', `collectionName` TEXT NOT NULL DEFAULT 'General', `createdAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_image_collections_imageUrl` ON `image_collections` (`imageUrl`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_image_collections_collectionName` ON `image_collections` (`collectionName`)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_image_collections_createdAt` ON `image_collections` (`createdAt`)")
        sqlite.version = 11
        sqlite.close()

        val roomDb = Room.databaseBuilder(context, OrbitDatabase::class.java, dbName)
            .addMigrations(OrbitDatabase.MIGRATION_11_12, OrbitDatabase.MIGRATION_12_13)
            .allowMainThreadQueries()
            .build()
        try {
            val existingTabs = roomDb.browserTabDao().getStandardTabsSnapshot()
            val existingGroups = roomDb.tabGroupDao().getAllSnapshot()
            assertEquals(1, existingTabs.size)
            assertEquals("tab-v11", existingTabs.first().id)
            assertEquals("grp-v11", existingTabs.first().groupId)
            assertEquals(1, existingGroups.size)
            assertEquals("Dev", existingGroups.first().title)

            val repo = SessionSnapshotRepository(roomDb.sessionSnapshotDao(), NetworkClientFactory.createMoshi())
            val created = repo.createSnapshot(
                name = "Migrated Workspace",
                tabs = listOf(BrowserTabModel(id = "t1", title = "Kotlin", url = "https://kotlinlang.org")),
                groups = emptyList(),
                activeTabId = "t1"
            )
            assertNotNull(created)
            assertEquals(1, repo.observeSnapshots().first().size)
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun sessionSnapshotRepository_excludesIncognitoTabs_capturesGroupsAndSupportsRenameOverwriteDelete() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = SessionSnapshotRepository(db.sessionSnapshotDao(), NetworkClientFactory.createMoshi())
            val stdGroup = TabGroupModel(
                id = "grp-std",
                title = "Work",
                colorHex = OrbitTabGroupColors[0].second,
                isCollapsed = false,
                isIncognito = false,
                position = 0
            )
            val incGroup = TabGroupModel(
                id = "grp-inc",
                title = "Secret",
                colorHex = OrbitTabGroupColors[1].second,
                isCollapsed = false,
                isIncognito = true,
                position = 1
            )
            val t1 = BrowserTabModel(
                id = "t1",
                title = "GitHub",
                url = "https://github.com",
                groupId = stdGroup.id,
                isDesktopMode = true
            )
            val t2 = BrowserTabModel(
                id = "t2",
                title = "Kotlin Docs",
                url = "https://kotlinlang.org",
                groupId = null
            )
            val incTab = BrowserTabModel(
                id = "p1",
                title = "Private Tab",
                url = "https://duckduckgo.com",
                isIncognito = true,
                groupId = incGroup.id
            )

            val created = repo.createSnapshot(
                name = "Morning Dev",
                tabs = listOf(t1, t2, incTab),
                groups = listOf(stdGroup, incGroup),
                activeTabId = t1.id
            )
            assertNotNull(created)
            assertEquals("Morning Dev", created?.name)
            assertEquals(2, created?.tabCount)
            assertEquals(1, created?.groupCount)
            assertEquals("GitHub", created?.activeTabTitle)
            assertEquals(1, created?.payload?.groups?.size)
            assertEquals("Work", created?.payload?.groups?.first()?.title)
            assertTrue(created!!.payload.tabs.none { it.url.contains("duckduckgo.com") })
            assertTrue(created.payload.tabs.first { it.url == "https://github.com" }.isActive)
            assertTrue(created.payload.tabs.first { it.url == "https://github.com" }.isDesktopMode)

            repo.renameSnapshot(created.id, "Evening Research")
            assertEquals("Evening Research", repo.getSnapshotById(created.id)?.name)

            val t3 = BrowserTabModel(id = "t3", title = "Android", url = "https://developer.android.com")
            val overwritten = repo.overwriteSnapshot(
                id = created.id,
                tabs = listOf(t3),
                groups = emptyList(),
                activeTabId = t3.id
            )
            assertNotNull(overwritten)
            assertEquals(1, overwritten?.tabCount)
            assertEquals(0, overwritten?.groupCount)
            assertEquals("Android", overwritten?.activeTabTitle)
            assertEquals("Evening Research", repo.getSnapshotById(created.id)?.name)

            repo.deleteSnapshot(created.id)
            assertNull(repo.getSnapshotById(created.id))

            // Verify incognito-only tabs never produce a snapshot
            assertNull(repo.createSnapshot("Ghost", listOf(incTab), listOf(incGroup), incTab.id))

            repo.createSnapshot("Temp", listOf(t3), emptyList(), t3.id)
            assertEquals(1, repo.observeSnapshots().first().size)
            repo.deleteAll()
            assertTrue(repo.observeSnapshots().first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun browserViewModel_restoreSnapshotReplaceAndMerge_preservesIncognitoAndMapsFreshGroupIds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, repo, sandboxRepo) = createInMemoryDeps(context)
        val viewModelStore = ViewModelStore()
        val vm = ViewModelProvider(
            viewModelStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    BrowserViewModel(repo, sandboxRepo) as T
            }
        )[BrowserViewModel::class.java]
        val emittedCommands = mutableListOf<WebCommand>()
        val commandJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.webCommands.collect { emittedCommands.add(it) }
        }

        try {
            awaitCondition { vm.uiState.value.tabs.isNotEmpty() }
            val oldStandardId = vm.uiState.value.tabs.first { !it.isIncognito }.id

            // Open an incognito tab that must stay untouched across Replace restores
            vm.openUrlInNewTab("https://private.example.com", isIncognito = true)
            val incognitoTab = vm.uiState.value.tabs.first { it.isIncognito }

            val snapshot = SessionSnapshotModel(
                id = "snap-1",
                name = "Sprint Workspace",
                tabCount = 3,
                groupCount = 1,
                activeTabTitle = "Kotlin",
                payload = SessionSnapshotPayload(
                    groups = listOf(
                        SnapshotGroupEntry(
                            groupKey = "g_0",
                            title = "Docs",
                            colorHex = OrbitTabGroupColors[1].second,
                            isCollapsed = false,
                            position = 0
                        )
                    ),
                    tabs = listOf(
                        SnapshotTabEntry(
                            title = "GitHub",
                            url = "https://github.com",
                            isDesktopMode = false,
                            isActive = false,
                            groupKey = "g_0"
                        ),
                        SnapshotTabEntry(
                            title = "Kotlin",
                            url = "https://kotlinlang.org",
                            isDesktopMode = true,
                            isActive = true,
                            groupKey = "g_0"
                        ),
                        SnapshotTabEntry(
                            title = "News",
                            url = "https://news.ycombinator.com",
                            isDesktopMode = false,
                            isActive = false,
                            groupKey = null
                        )
                    )
                ),
                createdAt = 100L,
                updatedAt = 100L
            )

            // 1. Replace mode
            vm.restoreSessionSnapshot(snapshot, replaceCurrent = true)
            val afterReplace = vm.uiState.value
            val stdAfterReplace = afterReplace.tabs.filter { !it.isIncognito }
            assertEquals(3, stdAfterReplace.size)
            assertFalse(stdAfterReplace.any { it.id == oldStandardId })
            assertTrue(afterReplace.tabs.any { it.id == incognitoTab.id && it.isIncognito })
            assertEquals(1, afterReplace.tabGroups.size)

            val restoredGroupId = afterReplace.tabGroups.first().id
            assertNotEquals("g_0", restoredGroupId)
            val activeRestored = afterReplace.tabs.first { it.id == afterReplace.activeTabId }
            assertEquals("https://kotlinlang.org", activeRestored.url)
            assertEquals(restoredGroupId, activeRestored.groupId)
            assertTrue(activeRestored.isDesktopMode)

            awaitCondition {
                emittedCommands.any { it is WebCommand.DestroyTab && it.tabId == oldStandardId } &&
                    emittedCommands.any { it is WebCommand.LoadUrl && it.tabId == activeRestored.id && it.url == "https://kotlinlang.org" } &&
                    db.browserTabDao().getStandardTabsSnapshot().size == 3 &&
                    db.tabGroupDao().getAllSnapshot().size == 1
            }
            assertTrue(emittedCommands.any { it is WebCommand.DestroyTab && it.tabId == oldStandardId })
            assertTrue(emittedCommands.any { it is WebCommand.LoadUrl && it.tabId == activeRestored.id })
            assertEquals(3, db.browserTabDao().getStandardTabsSnapshot().size)
            assertEquals(1, db.tabGroupDao().getAllSnapshot().size)

            // 2. Merge mode
            vm.restoreSessionSnapshot(snapshot, replaceCurrent = false)
            val afterMerge = vm.uiState.value
            val stdAfterMerge = afterMerge.tabs.filter { !it.isIncognito }
            assertEquals(6, stdAfterMerge.size)
            assertEquals(2, afterMerge.tabGroups.size)
            assertEquals(2, afterMerge.tabGroups.map { it.id }.distinct().size)
            assertEquals(6, stdAfterMerge.map { it.id }.distinct().size)

            awaitCondition {
                db.browserTabDao().getStandardTabsSnapshot().size == 6 &&
                    db.tabGroupDao().getAllSnapshot().size == 2
            }
            assertEquals(6, db.browserTabDao().getStandardTabsSnapshot().size)
            assertEquals(2, db.tabGroupDao().getAllSnapshot().size)
        } finally {
            commandJob.cancel()
            viewModelStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            db.close()
        }
    }

    @Test
    fun browserToolRegistry_exposesSessionSnapshotsModule() {
        val snapshotModule = BrowserToolRegistry.getAllModules()
            .firstOrNull { it.id == "session_snapshots" }
        assertNotNull(snapshotModule)
        assertEquals(BrowserRoutes.SESSION_SNAPSHOTS, snapshotModule?.route)
    }

    @Test
    fun sessionSnapshotsScreen_saveInspectReplaceAndMergeFlow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repo = SessionSnapshotRepository(db.sessionSnapshotDao(), NetworkClientFactory.createMoshi())
        val viewModelStore = ViewModelStore()
        val viewModel = ViewModelProvider(
            viewModelStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SessionSnapshotsViewModel(repo) as T
            }
        )[SessionSnapshotsViewModel::class.java]

        val liveGroup = TabGroupModel(
            id = "grp-live",
            title = "Research",
            colorHex = OrbitTabGroupColors[0].second
        )
        val liveTabs = listOf(
            BrowserTabModel(
                id = "tab-1",
                title = "Kotlin Reference",
                url = "https://kotlinlang.org/docs",
                groupId = liveGroup.id
            ),
            BrowserTabModel(
                id = "tab-2",
                title = "Secret Search",
                url = "https://duckduckgo.com",
                isIncognito = true
            )
        )

        var restoredReplace: Boolean? = null
        var restoredSnapshotName: String? = null

        try {
            composeRule.setContent {
                OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                    SessionSnapshotsScreen(
                        viewModel = viewModel,
                        liveTabs = liveTabs,
                        liveGroups = listOf(liveGroup),
                        liveActiveTabId = "tab-1",
                        onRestoreSnapshot = { snapshot, replace ->
                            restoredSnapshotName = snapshot.name
                            restoredReplace = replace
                        },
                        onOpenSingleUrl = {},
                        onBack = {}
                    )
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_snapshot_fab").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("snapshot_name_input").performTextReplacement("Alpha Reading")
            composeRule.onNodeWithTag("snapshot_dialog_confirm").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("Alpha Reading").fetchSemanticsNodes().isNotEmpty()
            }

            val savedId = runBlocking { repo.observeSnapshots().first().first().id }
            composeRule.onNodeWithTag("snapshot_item_$savedId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("snapshot_detail_tabs_list").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Kotlin Reference").assertIsDisplayed()
            assertEquals(0, composeRule.onAllNodesWithText("Secret Search").fetchSemanticsNodes().size)

            composeRule.onNodeWithTag("snapshot_detail_merge").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals("Alpha Reading", restoredSnapshotName)
            assertEquals(false, restoredReplace)

            composeRule.onNodeWithTag("snapshot_item_$savedId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("snapshot_detail_replace").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("snapshot_detail_replace").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals("Alpha Reading", restoredSnapshotName)
            assertEquals(true, restoredReplace)
        } finally {
            viewModelStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            db.close()
        }
    }

    @Test
    fun tabsScreen_exposesSnapshotsButton() {
        val tab1 = BrowserTabModel(id = "tab-1", title = "Home", url = "https://example.com")
        var snapshotsOpened = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                TabsScreen(
                    tabs = listOf(tab1),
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
                    onOpenSnapshots = { snapshotsOpened = true },
                    onBack = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tabs_snapshots_button").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(snapshotsOpened)
    }
}
