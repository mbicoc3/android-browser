package com.example

import com.example.core.common.UrlUtils
import com.example.core.navigation.BrowserRoutes
import com.example.feature.browser.model.OmniboxCommandAction
import com.example.feature.browser.model.OmniboxSmartHelper
import com.example.feature.offline.repository.OfflinePagesRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePageUtilsTest {

    @Test
    fun `isOfflineArchiveUrl identifies saved pdf paths only`() {
        val archive = "file:///storage/emulated/0/Android/data/com.example/files/Documents/orbit_offline_pages/news_1234.pdf"
        assertTrue(UrlUtils.isOfflineArchiveUrl(archive))
        assertEquals("Offline Page", UrlUtils.extractHost(archive))

        assertFalse(UrlUtils.isOfflineArchiveUrl("https://example.com/orbit_offline_pages/test"))
        assertFalse(UrlUtils.isOfflineArchiveUrl("file:///sdcard/Download/random.html"))
        assertFalse(UrlUtils.isOfflineArchiveUrl(null))
    }

    @Test
    fun `buildArchiveFileName sanitizes title and produces pdf extension`() {
        val fileName = OfflinePagesRepository.buildArchiveFileName(
            title = "Orbit Browser: Release Notes! (2026)",
            url = "https://example.com/orbit/notes",
            timestampMs = 1_700_000_000_000L
        )
        assertTrue(fileName.startsWith("orbit_browser_release_notes_2026_"))
        assertTrue(fileName.endsWith("_1700000000000.pdf"))
        assertFalse(fileName.contains(" "))
        assertFalse(fileName.contains("/"))
    }

    @Test
    fun `slash offline command routes to offline pages screen`() {
        val matches = OmniboxSmartHelper.matchCommands("/off", isPageActive = false)
        assertEquals(1, matches.size)
        assertEquals(OmniboxCommandAction.OPEN_ROUTE, matches.first().action)
        assertEquals(BrowserRoutes.OFFLINE_PAGES, matches.first().route)
    }

    @Test
    fun `resolveSafeArchiveFile allows existing file inside archive dir and blocks traversal or missing files`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("orbit_offline_test").toFile()
        try {
            val archiveDir = java.io.File(tempRoot, OfflinePagesRepository.OFFLINE_DIR).apply { mkdirs() }
            val siblingDir = java.io.File(tempRoot, "${OfflinePagesRepository.OFFLINE_DIR}_evil").apply { mkdirs() }
            val validPdf = java.io.File(archiveDir, "page_1.pdf").apply { writeText("%PDF-1.4") }
            val siblingPdf = java.io.File(siblingDir, "escape.pdf").apply { writeText("secret") }
            val outsideFile = java.io.File(tempRoot, "secret.db").apply { writeText("secret") }
            val subDir = java.io.File(archiveDir, "nested").apply { mkdirs() }
            val missingPdf = java.io.File(archiveDir, "missing.pdf")

            val allowedDirs = listOf(archiveDir)

            // Valid existing file inside offline dir resolves to its canonical path
            assertEquals(
                validPdf.canonicalFile,
                OfflinePagesRepository.resolveSafeArchiveFile(validPdf.absolutePath, allowedDirs)
            )
            // Blank, missing, and directory paths are rejected
            assertEquals(null, OfflinePagesRepository.resolveSafeArchiveFile("", allowedDirs))
            assertEquals(null, OfflinePagesRepository.resolveSafeArchiveFile(missingPdf.absolutePath, allowedDirs))
            assertEquals(null, OfflinePagesRepository.resolveSafeArchiveFile(subDir.absolutePath, allowedDirs))
            // Traversal and sibling-prefix bypasses are rejected
            val traversalPath = java.io.File(archiveDir, "../secret.db").path
            assertEquals(null, OfflinePagesRepository.resolveSafeArchiveFile(traversalPath, allowedDirs))
            assertEquals(null, OfflinePagesRepository.resolveSafeArchiveFile(outsideFile.absolutePath, allowedDirs))
            assertEquals(null, OfflinePagesRepository.resolveSafeArchiveFile(siblingPdf.absolutePath, allowedDirs))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
