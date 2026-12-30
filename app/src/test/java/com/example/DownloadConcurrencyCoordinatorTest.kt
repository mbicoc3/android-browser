package com.example

import com.example.feature.downloads.engine.DownloadConcurrencyCoordinator
import com.example.feature.downloads.engine.DownloadSizeClass
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class DownloadConcurrencyCoordinatorTest {

    private val mb = 1024L * 1024L

    @Test
    fun `classify maps file sizes and guards to expected classes`() {
        assertEquals(DownloadSizeClass.SMALL_DIRECT, DownloadConcurrencyCoordinator.classify(2L * mb, 8))
        assertEquals(DownloadSizeClass.SMALL_DIRECT, DownloadConcurrencyCoordinator.classify(-1L, 8))
        assertEquals(
            DownloadSizeClass.SMALL_DIRECT,
            DownloadConcurrencyCoordinator.classify(200L * mb, 8, isImageTarget = true)
        )
        assertEquals(
            DownloadSizeClass.SMALL_DIRECT,
            DownloadConcurrencyCoordinator.classify(200L * mb, 8, supportsRanges = false)
        )
        assertEquals(DownloadSizeClass.MEDIUM, DownloadConcurrencyCoordinator.classify(20L * mb, 8))
        assertEquals(DownloadSizeClass.LARGE, DownloadConcurrencyCoordinator.classify(75L * mb, 8))
    }

    @Test
    fun `resolveConcurrentChunkCount shares budget across multiple files and same host`() {
        // Single 250 MB file alone gets full 8x.
        assertEquals(
            8,
            DownloadConcurrencyCoordinator.resolveConcurrentChunkCount(
                totalBytes = 250L * mb,
                requestedMaxChunks = 8,
                host = "cdn-a.example.com",
                activeChunkableCount = 1,
                activeChunkableConnections = 0,
                activeSameHostCount = 1
            )
        )
        // Second 250 MB file on different host shares fairly (4x when 8 already used).
        assertEquals(
            4,
            DownloadConcurrencyCoordinator.resolveConcurrentChunkCount(
                totalBytes = 250L * mb,
                requestedMaxChunks = 8,
                host = "cdn-b.example.com",
                activeChunkableCount = 2,
                activeChunkableConnections = 8,
                activeSameHostCount = 1
            )
        )
        // Second 250 MB file on same host is capped further (6 / 2 = 3x).
        assertEquals(
            3,
            DownloadConcurrencyCoordinator.resolveConcurrentChunkCount(
                totalBytes = 250L * mb,
                requestedMaxChunks = 8,
                host = "cdn-a.example.com",
                activeChunkableCount = 2,
                activeChunkableConnections = 8,
                activeSameHostCount = 2
            )
        )
        // Small file always stays 1x regardless of budget.
        assertEquals(
            1,
            DownloadConcurrencyCoordinator.resolveConcurrentChunkCount(
                totalBytes = 2L * mb,
                requestedMaxChunks = 8,
                host = "cdn-a.example.com",
                activeChunkableCount = 2,
                activeChunkableConnections = 12,
                activeSameHostCount = 2
            )
        )
    }

    @Test
    fun `small files run immediately on fast lane while 2 large files are active`() = runBlocking {
        val coordinator = DownloadConcurrencyCoordinator()
        val large1 = coordinator.acquire(1L, "https://a.example.com/1.mp4", 250L * mb, 8)
        val large2 = coordinator.acquire(2L, "https://b.example.com/2.mp4", 250L * mb, 8)
        assertEquals(8, large1.effectiveChunks)
        assertEquals(4, large2.effectiveChunks)

        // Small files across different hosts must NOT block behind the 2 large files.
        val smalls = withTimeout(1000L) {
            listOf(
                coordinator.acquire(3L, "https://c.example.com/1.jpg", 1L * mb, 8, isImageTarget = true),
                coordinator.acquire(4L, "https://d.example.com/2.pdf", 2L * mb, 8),
                coordinator.acquire(5L, "https://e.example.com/3.png", 500L * 1024L, 8, isImageTarget = true),
                coordinator.acquire(6L, "https://f.example.com/4.zip", 4L * mb, 8)
            )
        }
        assertTrue(smalls.all { it.effectiveChunks == 1 && it.sizeClass == DownloadSizeClass.SMALL_DIRECT })

        val snap = coordinator.snapshot()
        assertEquals(6, snap.activeCount)
        assertEquals(2, snap.activeLargeCount)
        assertEquals(4, snap.activeSmallCount)

        smalls.forEach { coordinator.release(it) }
        coordinator.release(large2)
        coordinator.release(large1)
        assertEquals(0, coordinator.snapshot().activeCount)
    }

    @Test
    fun `third large file waits and priority wakes small file ahead of waiting large file`() = runBlocking {
        val coordinator = DownloadConcurrencyCoordinator()
        val large1 = coordinator.acquire(1L, "https://a.example.com/1.iso", 200L * mb, 8)
        val large2 = coordinator.acquire(2L, "https://b.example.com/2.iso", 200L * mb, 8)

        val admittedOrder = Collections.synchronizedList(mutableListOf<Long>())
        var large3Waited = false

        val waitingLarge3 = async {
            coordinator.withSlot(
                downloadId = 3L,
                url = "https://c.example.com/3.iso",
                totalBytes = 200L * mb,
                requestedMaxChunks = 8,
                onWaiting = { large3Waited = true }
            ) {
                admittedOrder.add(3L)
            }
        }
        delay(50L)
        assertTrue(large3Waited)
        assertEquals(1, coordinator.snapshot().waitingCount)

        // Small file on a distinct host acquires immediately even while large3 is waiting.
        val fastSmall = coordinator.acquire(4L, "https://d.example.com/pic.png", 1L * mb, 8, isImageTarget = true)
        admittedOrder.add(4L)
        coordinator.release(fastSmall)

        // Release one large file -> waiting large3 immediately wakes up and completes.
        coordinator.release(large1)
        withTimeout(1000L) { waitingLarge3.await() }
        coordinator.release(large2)

        assertEquals(listOf(4L, 3L), admittedOrder)
        assertEquals(0, coordinator.snapshot().activeCount)
        assertEquals(0, coordinator.snapshot().waitingCount)
    }

    @Test
    fun `per-host cap limits simultaneous downloads from the same CDN host`() = runBlocking {
        val coordinator = DownloadConcurrencyCoordinator()
        val h1 = coordinator.acquire(1L, "https://pbs.twimg.com/a.jpg", 1L * mb, 8, isImageTarget = true)
        val h2 = coordinator.acquire(2L, "https://pbs.twimg.com/b.jpg", 1L * mb, 8, isImageTarget = true)
        val h3 = coordinator.acquire(3L, "https://pbs.twimg.com/c.jpg", 1L * mb, 8, isImageTarget = true)

        var fourthWaited = false
        val fourth = async {
            coordinator.withSlot(
                downloadId = 4L,
                url = "https://pbs.twimg.com/d.jpg",
                totalBytes = 1L * mb,
                requestedMaxChunks = 8,
                isImageTarget = true,
                onWaiting = { fourthWaited = true }
            ) { lease ->
                assertEquals(1, lease.effectiveChunks)
            }
        }
        delay(50L)
        assertTrue(fourthWaited)
        assertEquals(1, coordinator.snapshot().waitingCount)

        coordinator.release(h1)
        withTimeout(1000L) { fourth.await() }
        listOf(h2, h3).forEach { coordinator.release(it) }
        assertEquals(0, coordinator.snapshot().activeCount)
    }

    @Test
    fun `cancelling a waiting download leaves no leaked slot or waiter`() = runBlocking {
        val coordinator = DownloadConcurrencyCoordinator()
        val large1 = coordinator.acquire(1L, "https://a.example.com/1.bin", 150L * mb, 8)
        val large2 = coordinator.acquire(2L, "https://b.example.com/2.bin", 150L * mb, 8)

        val cancelledJob = async {
            coordinator.acquire(3L, "https://c.example.com/3.bin", 150L * mb, 8)
        }
        delay(50L)
        assertEquals(1, coordinator.snapshot().waitingCount)
        cancelledJob.cancel()
        delay(50L)
        assertEquals(0, coordinator.snapshot().waitingCount)

        listOf(large1, large2).map { lease -> async { coordinator.release(lease) } }.awaitAll()
        assertEquals(0, coordinator.snapshot().activeCount)
    }
}
