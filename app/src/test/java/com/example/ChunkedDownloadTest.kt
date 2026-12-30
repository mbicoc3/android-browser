package com.example

import com.example.feature.downloads.engine.ChunkedDownloadEngine
import com.example.feature.downloads.engine.DownloadFolderHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkedDownloadTest {

    @Test
    fun `planChunks splits large file into contiguous non-overlapping ranges`() {
        val total = 50L * 1024L * 1024L + 137L // ~50 MB non-aligned (tier cap = 4)
        val chunks = ChunkedDownloadEngine.planChunks(total, requestedChunks = 4)

        assertEquals(4, chunks.size)
        assertEquals(0L, chunks.first().startByte)
        assertEquals(total - 1L, chunks.last().endByte)

        for (i in 0 until chunks.lastIndex) {
            assertEquals(chunks[i].endByte + 1L, chunks[i + 1].startByte)
        }
        assertEquals(total, chunks.sumOf { it.totalLength })
    }

    @Test
    fun `planChunks uses single chunk below 5 MB or for 1 chunk`() {
        val underFiveMb = 5L * 1024L * 1024L - 1L
        val singleSmall = ChunkedDownloadEngine.planChunks(underFiveMb, requestedChunks = 8)
        assertEquals(1, singleSmall.size)
        assertEquals(underFiveMb, singleSmall.first().totalLength)

        val unknownSize = ChunkedDownloadEngine.planChunks(-1L, requestedChunks = 8)
        assertTrue(unknownSize.isEmpty())

        val large = 60L * 1024L * 1024L
        val forcedSingle = ChunkedDownloadEngine.planChunks(large, requestedChunks = 1)
        assertEquals(1, forcedSingle.size)
        assertEquals(large, forcedSingle.first().totalLength)
    }

    @Test
    fun `planChunks caps requested chunks smartly by size and max 8`() {
        val large = 250L * 1024L * 1024L
        val capped = ChunkedDownloadEngine.planChunks(large, requestedChunks = 32)
        assertEquals(8, capped.size)
        assertEquals(large, capped.sumOf { it.totalLength })

        val mediumSmall = 10L * 1024L * 1024L
        assertEquals(2, ChunkedDownloadEngine.planChunks(mediumSmall, requestedChunks = 8).size)
    }

    @Test
    fun `resolveSmartChunkCount scales cleanly across size tiers and guards`() {
        val mb = 1024L * 1024L
        assertEquals(1, ChunkedDownloadEngine.resolveSmartChunkCount(0L, 8))
        assertEquals(1, ChunkedDownloadEngine.resolveSmartChunkCount(-1L, 8))
        assertEquals(1, ChunkedDownloadEngine.resolveSmartChunkCount(4L * mb, 8))
        assertEquals(1, ChunkedDownloadEngine.resolveSmartChunkCount(5L * mb - 1L, 8))
        assertEquals(2, ChunkedDownloadEngine.resolveSmartChunkCount(5L * mb, 8))
        assertEquals(2, ChunkedDownloadEngine.resolveSmartChunkCount(19L * mb, 8))
        assertEquals(4, ChunkedDownloadEngine.resolveSmartChunkCount(20L * mb, 8))
        assertEquals(2, ChunkedDownloadEngine.resolveSmartChunkCount(50L * mb, 2))
        assertEquals(4, ChunkedDownloadEngine.resolveSmartChunkCount(74L * mb, 8))
        assertEquals(6, ChunkedDownloadEngine.resolveSmartChunkCount(75L * mb, 8))
        assertEquals(6, ChunkedDownloadEngine.resolveSmartChunkCount(199L * mb, 8))
        assertEquals(8, ChunkedDownloadEngine.resolveSmartChunkCount(200L * mb, 8))
        assertEquals(6, ChunkedDownloadEngine.resolveSmartChunkCount(500L * mb, 6))
        assertEquals(1, ChunkedDownloadEngine.resolveSmartChunkCount(250L * mb, 8, isImageTarget = true))
        assertEquals(1, ChunkedDownloadEngine.resolveSmartChunkCount(250L * mb, 8, supportsRanges = false))
    }

    @Test
    fun `sanitizeFileName strips illegal path characters cleanly`() {
        val sanitized = DownloadFolderHelper.sanitizeFileName("report:2026/final*?name.pdf")
        assertTrue(!sanitized.contains("/"))
        assertTrue(!sanitized.contains(":"))
        assertTrue(!sanitized.contains("*"))
        assertTrue(!sanitized.contains("?"))
        assertTrue(sanitized.endsWith(".pdf"))
    }

    @Test
    fun `sanitizeFileName rejects dot traversal names and caps overly long names`() {
        listOf(".", "..", "...", " .. ", "").forEach { bad ->
            val sanitized = DownloadFolderHelper.sanitizeFileName(bad)
            assertTrue("Expected safe fallback for '$bad' but got '$sanitized'", sanitized.startsWith("download_"))
            assertTrue(sanitized.endsWith(".bin"))
        }

        val longName = "a".repeat(260) + ".pdf"
        val capped = DownloadFolderHelper.sanitizeFileName(longName)
        assertTrue(capped.length <= 160)
        assertTrue(capped.endsWith(".pdf"))
    }
}
