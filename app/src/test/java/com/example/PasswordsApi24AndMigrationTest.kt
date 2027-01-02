package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.OrbitDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class PasswordsApi24AndMigrationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun api24_openPasswords_createVault_andAddCredential_doesNotCrash() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_tools_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("sheet_tool_passwords").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("sheet_tool_passwords").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("vault_setup_master_input").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("vault_setup_master_input").performScrollTo().performTextInput("Api24Pass123!")
        composeRule.onNodeWithTag("vault_setup_confirm_input").performScrollTo().performTextInput("Api24Pass123!")
        composeRule.onNodeWithTag("vault_setup_create_button").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag("passwords_add_fab").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("passwords_add_fab").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("cred_dialog_title_input").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cred_dialog_title_input").performTextInput("Proton")
        composeRule.onNodeWithTag("cred_dialog_url_input").performTextInput("https://proton.me")
        composeRule.onNodeWithTag("cred_dialog_password_input").performTextInput("Api24SecretValue!9")
        composeRule.onNodeWithTag("cred_dialog_save_button").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Proton").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun migration7To8_upgradesExistingDatabaseWithoutSchemaError() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_7_to_8_test.db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create minimal v7 database with user_version = 7
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `folder` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_history_visitedAt` ON `history` (`visitedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `browser_tabs` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `isIncognito` INTEGER NOT NULL, `isDesktopMode` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, `position` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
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
        sqlite.version = 7
        sqlite.close()

        val roomDb = Room.databaseBuilder(context, OrbitDatabase::class.java, dbName)
            .addMigrations(
                OrbitDatabase.MIGRATION_7_8,
                OrbitDatabase.MIGRATION_8_9,
                OrbitDatabase.MIGRATION_9_10,
                OrbitDatabase.MIGRATION_10_11,
                OrbitDatabase.MIGRATION_11_12,
                OrbitDatabase.MIGRATION_12_13
            )
            .allowMainThreadQueries()
            .build()
        try {
            val metadata = roomDb.passwordVaultDao().getMetadata()
            assertNull(metadata)
            assertTrue(roomDb.passwordVaultDao().getAllCredentialsSnapshot().isEmpty())
            assertTrue(roomDb.passwordVaultDao().getFoldersSnapshot().isEmpty())
            assertTrue(roomDb.tabGroupDao().getAllSnapshot().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migration10To11_createsTabGroupsAndGroupIdColumn() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_10_to_11_test.db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `folder` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_history_visitedAt` ON `history` (`visitedAt`)")
        sqlite.execSQL("CREATE TABLE IF NOT EXISTS `browser_tabs` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `isIncognito` INTEGER NOT NULL, `isDesktopMode` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, `position` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `sandboxId` TEXT, PRIMARY KEY(`id`))")
        sqlite.execSQL("INSERT INTO `browser_tabs` (`id`, `title`, `url`, `isIncognito`, `isDesktopMode`, `isActive`, `position`, `updatedAt`, `sandboxId`) VALUES ('tab-v10', 'GitHub', 'https://github.com', 0, 0, 1, 0, 1000, NULL)")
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
        sqlite.version = 10
        sqlite.close()

        val roomDb = Room.databaseBuilder(context, OrbitDatabase::class.java, dbName)
            .addMigrations(OrbitDatabase.MIGRATION_10_11, OrbitDatabase.MIGRATION_11_12, OrbitDatabase.MIGRATION_12_13)
            .allowMainThreadQueries()
            .build()
        try {
            val survivingTabs = roomDb.browserTabDao().getStandardTabsSnapshot()
            assertTrue(survivingTabs.size == 1)
            assertNull(survivingTabs.first().groupId)
            assertTrue(roomDb.tabGroupDao().getAllSnapshot().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }
}
