package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import com.example.feature.passwords.crypto.BrowserVaultKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackupRulesSecurityTest {

    private val allowedEntry = "file" to "datastore/orbit_browser_settings.preferences_pb"

    @Test
    fun legacyBackupRules_useStrictAllowlistOfOnlySafePreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val includes = mutableListOf<Pair<String, String>>()
        val excludes = mutableListOf<Pair<String, String>>()

        context.resources.getXml(R.xml.backup_rules).useParser { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val domain = parser.getAttributeValue(null, "domain").orEmpty()
                    val path = parser.getAttributeValue(null, "path").orEmpty()
                    when (parser.name) {
                        "include" -> includes.add(domain to path)
                        "exclude" -> excludes.add(domain to path)
                    }
                }
                event = parser.next()
            }
        }

        assertEquals(
            "backup_rules.xml must allowlist only safe DataStore preferences",
            listOf(allowedEntry),
            includes
        )
        assertTrue("Unexpected <exclude> outside strict allowlist: $excludes", excludes.isEmpty())
    }

    @Test
    fun dataExtractionRules_requireEncryptionAndRestrictCloudAndTransfer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cloudIncludes = mutableListOf<Pair<String, String>>()
        val transferIncludes = mutableListOf<Pair<String, String>>()
        var disableIfNoEncryption: Boolean? = null
        var section = ""

        context.resources.getXml(R.xml.data_extraction_rules).useParser { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "cloud-backup" -> {
                            section = "cloud"
                            disableIfNoEncryption = parser.getAttributeBooleanValue(
                                null,
                                "disableIfNoEncryptionCapabilities",
                                false
                            )
                        }
                        "device-transfer" -> section = "transfer"
                        "include" -> {
                            val entry = parser.getAttributeValue(null, "domain").orEmpty() to
                                parser.getAttributeValue(null, "path").orEmpty()
                            when (section) {
                                "cloud" -> cloudIncludes.add(entry)
                                "transfer" -> transferIncludes.add(entry)
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "cloud-backup" || parser.name == "device-transfer") {
                            section = ""
                        }
                    }
                }
                event = parser.next()
            }
        }

        assertEquals(
            "cloud-backup must set disableIfNoEncryptionCapabilities=\"true\"",
            true,
            disableIfNoEncryption
        )
        assertEquals(listOf(allowedEntry), cloudIncludes)
        assertEquals(listOf(allowedEntry), transferIncludes)
    }

    @Test
    fun sensitivePathsAreNeverAllowedInBackupRules() {
        val forbiddenSubstrings = listOf(
            "orbit_browser.db",
            "orbit_password_browser_bridge",
            "mozilla",
            "orbit_crash_logs",
            "filter_lists",
            "downloads",
            "shortcut_icons",
            "orbit_vault_browser_envelope",
            "orbit_vault_jvm_wrap",
            "workdb"
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (resId in listOf(R.xml.backup_rules, R.xml.data_extraction_rules)) {
            context.resources.getXml(resId).useParser { parser ->
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "include") {
                        val domain = parser.getAttributeValue(null, "domain").orEmpty()
                        val path = parser.getAttributeValue(null, "path").orEmpty()
                        assertFalse("database domain must never be included", domain == "database")
                        assertFalse("sharedpref domain must never be included", domain == "sharedpref")
                        assertFalse("external domain must never be included", domain == "external")
                        assertFalse("root domain must never be included", domain == "root")
                        for (forbidden in forbiddenSubstrings) {
                            assertFalse(
                                "Sensitive path '$forbidden' must never be included in backup rules (found '$path')",
                                path.contains(forbidden, ignoreCase = true)
                            )
                        }
                    }
                    event = parser.next()
                }
            }
        }
    }

    @Test
    fun browserVaultKeyStore_keepsEnvelopesInNoBackupFilesDir() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val noBackupDir = context.noBackupFilesDir
        assertTrue(noBackupDir.absolutePath.contains("no_backup"))
        assertTrue(
            "ApplicationInfo should configure Auto Backup rules",
            (context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        )
        // Confirm BrowserVaultKeyStore exists and does not place envelope inside filesDir root
        assertFalse(File(context.filesDir, "orbit_vault_browser_envelope.bin").exists())
        assertFalse(BrowserVaultKeyStore.hasSealedBrowserDek(context))
    }

    private inline fun XmlResourceParser.useParser(block: (XmlResourceParser) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }
}
