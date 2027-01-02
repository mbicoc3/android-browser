package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.core.datastore.AppThemeMode
import com.example.core.network.OrbitSiteUnblockManager
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.extensions.engine.ExtensionInstallHelper
import com.example.feature.extensions.model.ExtensionsUiState
import com.example.feature.extensions.ui.ExtensionsScreenContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebExtension
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Beta068FixesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun extensionInstallHelper_normalizesUrlsAndRejectsUnsupportedSchemes() {
        assertEquals(
            "https://addons.mozilla.org/ext.xpi",
            ExtensionInstallHelper.normalizeInstallUrl("  https://addons.mozilla.org/ext.xpi  ").getOrNull()
        )
        assertTrue(ExtensionInstallHelper.normalizeInstallUrl("").isFailure)
        assertTrue(ExtensionInstallHelper.normalizeInstallUrl("javascript:alert(1)").isFailure)
        assertTrue(ExtensionInstallHelper.normalizeInstallUrl("ftp://example.com/ext.xpi").isFailure)
    }

    @Test
    fun extensionInstallHelper_validatesXpiArchiveStructure() {
        val dir = Files.createTempDirectory("orbit_xpi_validate").toFile()
        try {
            val validXpi = File(dir, "valid.xpi")
            ZipOutputStream(FileOutputStream(validXpi)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"manifest_version":2,"name":"Demo","version":"1.0"}""".toByteArray())
                zos.closeEntry()
            }
            assertTrue(ExtensionInstallHelper.validateXpiArchive(validXpi).isSuccess)

            val missingManifest = File(dir, "no_manifest.xpi")
            ZipOutputStream(FileOutputStream(missingManifest)).use { zos ->
                zos.putNextEntry(ZipEntry("readme.txt"))
                zos.write("hello".toByteArray())
                zos.closeEntry()
            }
            assertTrue(ExtensionInstallHelper.validateXpiArchive(missingManifest).isFailure)

            val emptyFile = File(dir, "empty.xpi").apply { createNewFile() }
            assertTrue(ExtensionInstallHelper.validateXpiArchive(emptyFile).isFailure)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun extensionInstallHelper_enforcesZipLimitsAndBoundedStreaming() {
        val dir = Files.createTempDirectory("orbit_xpi_limits").toFile()
        try {
            val manifest = """{"manifest_version":2,"name":"Demo","version":"1.0"}""".toByteArray()

            // Entry-count limit enforcement
            val manyEntries = File(dir, "many.xpi")
            ZipOutputStream(FileOutputStream(manyEntries)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifest)
                zos.closeEntry()
                repeat(4) { idx ->
                    zos.putNextEntry(ZipEntry("file_$idx.txt"))
                    zos.write("ok".toByteArray())
                    zos.closeEntry()
                }
            }
            assertTrue(ExtensionInstallHelper.validateXpiArchive(manyEntries, maxEntries = 3).isFailure)
            assertTrue(ExtensionInstallHelper.validateXpiArchive(manyEntries, maxEntries = 5).isSuccess)

            // Total uncompressed size limit enforcement
            val largeArchive = File(dir, "large.xpi")
            ZipOutputStream(FileOutputStream(largeArchive)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifest)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("payload.bin"))
                zos.write(ByteArray(4096) { 1 })
                zos.closeEntry()
            }
            assertTrue(
                ExtensionInstallHelper.validateXpiArchive(
                    largeArchive,
                    maxTotalUncompressedBytes = 1024L
                ).isFailure
            )
            assertTrue(
                ExtensionInstallHelper.validateXpiArchive(
                    largeArchive,
                    maxTotalUncompressedBytes = 10_000L
                ).isSuccess
            )

            // Oversized manifest stream enforcement
            assertTrue(
                ExtensionInstallHelper.validateXpiArchive(
                    largeArchive,
                    maxManifestBytes = 16L
                ).isFailure
            )

            // Bounded stream counter enforces cap safely when entry size is unknown (-1)
            val streamData = ByteArray(1024) { 7 }
            assertEquals(
                1024L,
                ExtensionInstallHelper.countStreamBytesBounded(
                    input = streamData.inputStream(),
                    limitBytes = 1024L,
                    errorMessage = "too large"
                )
            )
            var exceeded = false
            try {
                ExtensionInstallHelper.countStreamBytesBounded(
                    input = streamData.inputStream(),
                    limitBytes = 512L,
                    errorMessage = "too large"
                )
            } catch (_: IllegalStateException) {
                exceeded = true
            }
            assertTrue(exceeded)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun extensionInstallHelper_formatsMozillaErrorCodesClearly() {
        assertTrue(
            ExtensionInstallHelper.formatInstallCode(WebExtension.InstallException.ErrorCodes.ERROR_SIGNEDSTATE_REQUIRED)
                .contains("addons.mozilla.org")
        )
        assertTrue(
            ExtensionInstallHelper.formatInstallCode(WebExtension.InstallException.ErrorCodes.ERROR_CORRUPT_FILE)
                .contains(".xpi")
        )
        assertTrue(
            ExtensionInstallHelper.formatInstallCode(WebExtension.InstallException.ErrorCodes.ERROR_NETWORK_FAILURE)
                .contains("Network")
        )
    }

    @Test
    fun extensionsScreenContent_triggersDesktopAmoAndUrlInstallDialog() {
        var desktopAmoClicks = 0
        var installedUrl: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(extensions = emptyList()),
                    onBrowseAmo = {},
                    onBrowseDesktopAmo = { desktopAmoClicks++ },
                    onPickXpi = {},
                    onInstallFromUrl = { installedUrl = it },
                    onRefresh = {},
                    onToggleEnabled = { _, _ -> },
                    onTogglePrivateBrowsing = { _, _ -> },
                    onOpenExtensionAction = {},
                    onUninstall = {},
                    onClearStatusMessage = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("extensions_browse_desktop_amo_button").assertIsDisplayed().performClick()
        assertEquals(1, desktopAmoClicks)

        composeRule.onNodeWithTag("extensions_install_url_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("extensions_install_url_input")
            .assertIsDisplayed()
            .performTextInput("https://example.org/custom.xpi")
        composeRule.onNodeWithTag("extensions_install_url_confirm").performClick()

        assertEquals("https://example.org/custom.xpi", installedUrl)
    }

    @Test
    fun siteUnblockManager_addProxyStateListener_respectsNotifyImmediatelyFlag() {
        val manager = OrbitSiteUnblockManager(com.example.core.network.OrbitDohDns())
        var immediateCalls = 0
        var deferredCalls = 0
        val removeImmediate = manager.addProxyStateListener(notifyImmediately = true) { immediateCalls++ }
        val removeDeferred = manager.addProxyStateListener(notifyImmediately = false) { deferredCalls++ }
        try {
            assertEquals(1, immediateCalls)
            assertEquals(0, deferredCalls)
        } finally {
            removeImmediate()
            removeDeferred()
        }
    }

    @Test
    fun domainMatcher_normalizeHost_isolatesSubdomainsAndStripsWww() {
        val normalize = com.example.feature.passwords.domain.DomainMatcher::normalizeHost
        assertEquals("accounts.google.com", normalize("https://accounts.google.com/v3/signin/identifier"))
        assertEquals("accounts.google.com", normalize("https://accounts.google.com/v3/signin/challenge/pwd"))
        assertEquals("mail.google.com", normalize("https://mail.google.com/mail/u/0/"))
        assertEquals("example.org", normalize("https://www.example.org/login"))
    }
}
