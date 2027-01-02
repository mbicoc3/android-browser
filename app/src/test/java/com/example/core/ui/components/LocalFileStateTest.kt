package com.example.core.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalFileStateTest {

    @Test
    fun resolveLocalFileSnapshot_handlesExistingMissingDirectoryAndNonLocalPaths() {
        val dir = Files.createTempDirectory("orbit_local_state_test").toFile()
        try {
            val file = File(dir, "wall.jpg").apply { writeBytes(ByteArray(256) { 1 }) }
            val subDir = File(dir, "subdir").apply { mkdirs() }
            val missing = File(dir, "missing.jpg")

            val snap = resolveLocalFileSnapshot(file.absolutePath)
            assertNotNull(snap)
            assertEquals(file, snap?.file)
            assertEquals(256L, snap?.lengthBytes)

            assertNull(resolveLocalFileSnapshot(missing.absolutePath))
            assertNull(resolveLocalFileSnapshot(subDir.absolutePath))
            assertNull(resolveLocalFileSnapshot("https://example.com/wall.jpg"))
            assertNull(resolveLocalFileSnapshot(""))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun filterExistingWallpaperUris_keepsRemoteAndExistingLocalAndDropsExcludedOrDeleted() {
        val dir = Files.createTempDirectory("orbit_wallpaper_filter_test").toFile()
        try {
            val existing = File(dir, "ok.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val missing = File(dir, "deleted.jpg")
            val input = listOf(
                "https://example.com/remote.jpg",
                "builtin://aurora",
                existing.absolutePath,
                missing.absolutePath
            )
            val result = filterExistingWallpaperUris(input) { it.startsWith("builtin://") }
            assertEquals(
                listOf("https://example.com/remote.jpg", existing.absolutePath),
                result
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}
