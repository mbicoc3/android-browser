package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.OrbitDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DatabaseMigrationSafetyTest {

    @Test
    fun allMigrations_formContiguousChainFromV2ToV12() {
        val pairs = OrbitDatabase.ALL_MIGRATIONS.map { it.startVersion to it.endVersion }.sortedBy { it.first }
        val expected = (2 until 12).map { it to (it + 1) }
        assertEquals("Migration chain must cover every version step without gaps", expected, pairs)
    }

    @Test
    fun migration2To12_preservesExistingUserDataAndPassesStrictSchemaValidation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_2_to_12_full_test.db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create legacy v2 database with real sample user data
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `folder` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
            )
            sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)")
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL)"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_history_visitedAt` ON `history` (`visitedAt`)")
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `browser_tabs` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `isIncognito` INTEGER NOT NULL, `isDesktopMode` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, `position` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fileName` TEXT NOT NULL, `url` TEXT NOT NULL, `localPath` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `bytesDownloaded` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, `workRequestId` TEXT NOT NULL, `errorMessage` TEXT, `createdAt` INTEGER NOT NULL)"
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `vault_notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `label` TEXT NOT NULL, `encryptedPayload` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `speed_dial` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `shortBadge` TEXT NOT NULL, `accentColorHex` INTEGER NOT NULL, `position` INTEGER NOT NULL)"
            )

            sqlite.execSQL(
                "INSERT INTO `bookmarks` (`title`, `url`, `folder`, `createdAt`) VALUES ('Orbit', 'https://orbit.example', 'General', 1000)"
            )
            sqlite.execSQL(
                "INSERT INTO `history` (`title`, `url`, `visitedAt`) VALUES ('Docs', 'https://docs.example', 2000)"
            )
            sqlite.execSQL(
                "INSERT INTO `browser_tabs` (`id`, `title`, `url`, `isIncognito`, `isDesktopMode`, `isActive`, `position`, `updatedAt`) VALUES ('tab-v2', 'Saved Tab', 'https://tab.example', 0, 0, 1, 0, 3000)"
            )
            sqlite.execSQL(
                "INSERT INTO `downloads` (`fileName`, `url`, `localPath`, `mimeType`, `bytesDownloaded`, `totalBytes`, `status`, `workRequestId`, `errorMessage`, `createdAt`) VALUES ('guide.pdf', 'https://dl.example/guide.pdf', '/tmp/guide.pdf', 'application/pdf', 512, 1024, 'PAUSED', 'work-1', NULL, 4000)"
            )
            sqlite.execSQL(
                "INSERT INTO `vault_notes` (`label`, `encryptedPayload`, `createdAt`, `updatedAt`) VALUES ('Secret', 'iv:cipher', 5000, 5000)"
            )
            sqlite.execSQL(
                "INSERT INTO `speed_dial` (`title`, `url`, `shortBadge`, `accentColorHex`, `position`) VALUES ('Home', 'https://home.example', 'H', 4281909240, 0)"
            )
            sqlite.version = 2
        }

        val roomDb = Room.databaseBuilder(context, OrbitDatabase::class.java, dbName)
            .addMigrations(*OrbitDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        try {
            val bookmarks = roomDb.bookmarkDao().observeAllBookmarks().first()
            assertEquals(1, bookmarks.size)
            assertEquals("https://orbit.example", bookmarks.first().url)

            val history = roomDb.historyDao().observeHistory().first()
            assertEquals(1, history.size)
            assertEquals("https://docs.example", history.first().url)

            val tabs = roomDb.browserTabDao().observeStandardTabs().first()
            assertEquals(1, tabs.size)
            assertEquals("tab-v2", tabs.first().id)
            assertEquals(null, tabs.first().sandboxId)
            assertEquals(null, tabs.first().groupId)

            val downloads = roomDb.downloadDao().observeDownloads().first()
            assertEquals(1, downloads.size)
            assertEquals("guide.pdf", downloads.first().fileName)
            assertEquals(1, downloads.first().chunkCount)
            assertEquals("Downloads (Default)", downloads.first().targetFolderLabel)

            val notes = roomDb.vaultNoteDao().observeAllNotes().first()
            assertEquals(1, notes.size)
            assertEquals("Secret", notes.first().label)

            val dials = roomDb.speedDialDao().observeAll().first()
            assertEquals(1, dials.size)
            assertEquals("Home", dials.first().title)
            assertEquals("", dials.first().iconPath)
            assertEquals(0, dials.first().collectionIndex)

            // Verify newly migrated tables are writable and queryable at v12
            assertTrue(roomDb.sandboxDao().observeAll().first().isEmpty())
            assertTrue(roomDb.imageCollectionDao().observeAll().first().isEmpty())
            assertTrue(roomDb.tabGroupDao().observeAll().first().isEmpty())
            assertTrue(roomDb.sessionSnapshotDao().observeAll().first().isEmpty())
            assertTrue(roomDb.passwordVaultDao().getAllCredentialsSnapshot().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun missingMigration_failsLoudlyInsteadOfWipingUserData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "no_destructive_fallback_test.db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS `user_bookmarks` (`id` INTEGER PRIMARY KEY, `url` TEXT NOT NULL)")
            sqlite.execSQL("INSERT INTO `user_bookmarks` (`id`, `url`) VALUES (1, 'https://keep-safe.example')")
            sqlite.version = 99
        }

        val roomDb = Room.databaseBuilder(context, OrbitDatabase::class.java, dbName)
            .addMigrations(*OrbitDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        try {
            roomDb.openHelper.writableDatabase
            fail("Expected IllegalStateException when migration path is missing without destructive fallback")
        } catch (expected: IllegalStateException) {
            assertTrue(
                "Error message should mention missing migration (got: ${expected.message})",
                expected.message.orEmpty().contains("migration", ignoreCase = true)
            )
        } finally {
            roomDb.close()
        }

        // Confirm existing rows were NOT wiped!
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            sqlite.rawQuery("SELECT url FROM `user_bookmarks` WHERE id = 1", null).use { cursor ->
                assertTrue("Existing user row must remain intact", cursor.moveToFirst())
                assertEquals("https://keep-safe.example", cursor.getString(0))
            }
        }
        context.deleteDatabase(dbName)
    }

    @Test
    fun exportedSchemaV12_existsAndContainsAllEntities() {
        val schemaFile = resolveSchemaFile()
        assertTrue(
            "Expected exported Room schema at ${schemaFile.absolutePath}",
            schemaFile.exists() && schemaFile.isFile
        )
        val json = JSONObject(schemaFile.readText())
        val database = json.getJSONObject("database")
        assertEquals(12, database.getInt("version"))

        val entities = database.getJSONArray("entities")
        val tableNames = (0 until entities.length())
            .map { entities.getJSONObject(it).getString("tableName") }
            .toSet()

        val requiredTables = setOf(
            "bookmarks",
            "history",
            "browser_tabs",
            "downloads",
            "vault_notes",
            "speed_dial",
            "site_records",
            "filter_lists",
            "filter_rules",
            "offline_pages",
            "credentials",
            "vault_metadata",
            "credential_folders",
            "password_history",
            "backup_metadata",
            "sandboxes",
            "image_collections",
            "tab_groups",
            "session_snapshots"
        )
        assertTrue(
            "Missing tables in exported schema: ${requiredTables - tableNames}",
            tableNames.containsAll(requiredTables)
        )
    }

    @Test
    fun orbitDatabaseSource_hasExportSchemaEnabledAndNoDestructiveFallback() {
        val candidates = listOf(
            File("src/main/java/com/example/core/database/OrbitDatabase.kt"),
            File("app/src/main/java/com/example/core/database/OrbitDatabase.kt")
        )
        val sourceFile = candidates.firstOrNull { it.exists() }
        assertTrue("Expected OrbitDatabase.kt source file", sourceFile != null)
        val source = sourceFile!!.readText()
        assertTrue("OrbitDatabase must set exportSchema = true", source.contains("exportSchema = true"))
        assertFalse(
            "OrbitDatabase must never enable fallbackToDestructiveMigration",
            source.contains("fallbackToDestructiveMigration")
        )
    }

    private fun resolveSchemaFile(): File {
        val relative = "schemas/com.example.core.database.OrbitDatabase/12.json"
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }
}
