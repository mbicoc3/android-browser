package com.example.feature.downloads.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.URI

enum class DownloadSizeClass(val priority: Int) {
    /** Images, unknown size, non-range servers, or files < 5 MB (fast lane, always 1 stream). */
    SMALL_DIRECT(priority = 0),

    /** Range-supported files between 5 MB and < 75 MB. */
    MEDIUM(priority = 1),

    /** Range-supported files >= 75 MB. */
    LARGE(priority = 2)
}

data class DownloadLease(
    val downloadId: Long,
    val host: String,
    val sizeClass: DownloadSizeClass,
    val effectiveChunks: Int
)

/**
 * Coordinates concurrent downloads globally so small files never stall behind large downloads,
 * heavy files share a bounded connection budget, and individual hosts are not hammered.
 */
class DownloadConcurrencyCoordinator(
    private val maxTotalActiveFiles: Int = DEFAULT_MAX_TOTAL_ACTIVE_FILES,
    private val maxActiveChunkableFiles: Int = DEFAULT_MAX_ACTIVE_CHUNKABLE_FILES,
    private val maxActiveLargeFiles: Int = DEFAULT_MAX_ACTIVE_LARGE_FILES,
    private val maxActiveSmallFiles: Int = DEFAULT_MAX_ACTIVE_SMALL_FILES,
    private val maxActiveFilesPerHost: Int = DEFAULT_MAX_ACTIVE_FILES_PER_HOST,
    private val maxChunkableConnections: Int = DEFAULT_MAX_CHUNKABLE_CONNECTIONS,
    private val maxConnectionsPerSharedHost: Int = DEFAULT_MAX_CONNECTIONS_PER_SHARED_HOST
) {
    private val mutex = Mutex()
    private val active = LinkedHashMap<Long, DownloadLease>()
    private val waiters = mutableListOf<Waiter>()
    private var nextSequence = 0L

    private class Waiter(
        val downloadId: Long,
        val host: String,
        val totalBytes: Long,
        val requestedMaxChunks: Int,
        val isImageTarget: Boolean,
        val supportsRanges: Boolean,
        val sizeClass: DownloadSizeClass,
        val sequence: Long,
        val deferred: CompletableDeferred<DownloadLease>,
        var grantedLease: DownloadLease? = null
    )

    data class Snapshot(
        val activeCount: Int,
        val waitingCount: Int,
        val activeChunkableConnections: Int,
        val activeSmallCount: Int,
        val activeLargeCount: Int
    )

    suspend fun snapshot(): Snapshot = mutex.withLock {
        val chunkableConns = active.values
            .filter { it.sizeClass != DownloadSizeClass.SMALL_DIRECT }
            .sumOf { it.effectiveChunks }
        Snapshot(
            activeCount = active.size,
            waitingCount = waiters.size,
            activeChunkableConnections = chunkableConns,
            activeSmallCount = active.values.count { it.sizeClass == DownloadSizeClass.SMALL_DIRECT },
            activeLargeCount = active.values.count { it.sizeClass == DownloadSizeClass.LARGE }
        )
    }

    suspend fun <T> withSlot(
        downloadId: Long,
        url: String,
        totalBytes: Long,
        requestedMaxChunks: Int,
        isImageTarget: Boolean = false,
        supportsRanges: Boolean = true,
        isStopped: () -> Boolean = { false },
        onWaiting: (suspend () -> Unit)? = null,
        block: suspend (DownloadLease) -> T
    ): T {
        val lease = acquire(
            downloadId = downloadId,
            url = url,
            totalBytes = totalBytes,
            requestedMaxChunks = requestedMaxChunks,
            isImageTarget = isImageTarget,
            supportsRanges = supportsRanges,
            isStopped = isStopped,
            onWaiting = onWaiting
        )
        return try {
            block(lease)
        } finally {
            withContext(NonCancellable) {
                release(lease)
            }
        }
    }

    suspend fun acquire(
        downloadId: Long,
        url: String,
        totalBytes: Long,
        requestedMaxChunks: Int,
        isImageTarget: Boolean = false,
        supportsRanges: Boolean = true,
        isStopped: () -> Boolean = { false },
        onWaiting: (suspend () -> Unit)? = null
    ): DownloadLease {
        val host = extractNormalizedHost(url)
        val sizeClass = classify(
            totalBytes = totalBytes,
            requestedMaxChunks = requestedMaxChunks,
            isImageTarget = isImageTarget,
            supportsRanges = supportsRanges
        )
        var waiterToAwait: Waiter? = null
        val immediateLease = mutex.withLock {
            if (active.containsKey(downloadId)) {
                return@withLock active.getValue(downloadId)
            }
            if (canAdmitLocked(sizeClass = sizeClass, host = host)) {
                createAndRegisterLeaseLocked(
                    downloadId = downloadId,
                    host = host,
                    totalBytes = totalBytes,
                    requestedMaxChunks = requestedMaxChunks,
                    isImageTarget = isImageTarget,
                    supportsRanges = supportsRanges,
                    sizeClass = sizeClass
                )
            } else {
                val waiter = Waiter(
                    downloadId = downloadId,
                    host = host,
                    totalBytes = totalBytes,
                    requestedMaxChunks = requestedMaxChunks,
                    isImageTarget = isImageTarget,
                    supportsRanges = supportsRanges,
                    sizeClass = sizeClass,
                    sequence = nextSequence++,
                    deferred = CompletableDeferred()
                )
                waiters.removeAll { it.downloadId == downloadId }
                waiters.add(waiter)
                waiterToAwait = waiter
                null
            }
        }
        if (immediateLease != null) {
            return immediateLease
        }
        val pending = waiterToAwait ?: error("Waiter missing for download $downloadId")
        if (isStopped()) {
            cancelWaiter(pending)
            throw kotlinx.coroutines.CancellationException("Download stopped while queued")
        }
        onWaiting?.invoke()
        if (isStopped()) {
            cancelWaiter(pending)
            throw kotlinx.coroutines.CancellationException("Download stopped while queued")
        }
        return try {
            pending.deferred.await()
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                cancelWaiter(pending)
            }
            throw t
        }
    }

    suspend fun release(lease: DownloadLease) {
        mutex.withLock {
            val current = active[lease.downloadId]
            if (current === lease) {
                active.remove(lease.downloadId)
            }
            drainWaitersLocked()
        }
    }

    private suspend fun cancelWaiter(waiter: Waiter) {
        mutex.withLock {
            waiters.remove(waiter)
            val granted = waiter.grantedLease
            if (granted != null) {
                waiter.grantedLease = null
                if (active[granted.downloadId] === granted) {
                    active.remove(granted.downloadId)
                }
                drainWaitersLocked()
            } else {
                waiter.deferred.cancel()
            }
        }
    }

    private fun drainWaitersLocked() {
        if (waiters.isEmpty()) return
        val ordered = waiters.sortedWith(compareBy<Waiter> { it.sizeClass.priority }.thenBy { it.sequence })
        for (waiter in ordered) {
            if (!waiters.contains(waiter)) continue
            if (canAdmitLocked(sizeClass = waiter.sizeClass, host = waiter.host)) {
                waiters.remove(waiter)
                val lease = createAndRegisterLeaseLocked(
                    downloadId = waiter.downloadId,
                    host = waiter.host,
                    totalBytes = waiter.totalBytes,
                    requestedMaxChunks = waiter.requestedMaxChunks,
                    isImageTarget = waiter.isImageTarget,
                    supportsRanges = waiter.supportsRanges,
                    sizeClass = waiter.sizeClass
                )
                waiter.grantedLease = lease
                waiter.deferred.complete(lease)
            }
        }
    }

    private fun canAdmitLocked(sizeClass: DownloadSizeClass, host: String): Boolean {
        if (active.isEmpty()) return true
        if (active.size >= maxTotalActiveFiles) return false
        if (host.isNotBlank()) {
            val hostCount = active.values.count { it.host == host }
            if (hostCount >= maxActiveFilesPerHost) return false
        }
        return when (sizeClass) {
            DownloadSizeClass.SMALL_DIRECT -> {
                val smallCount = active.values.count { it.sizeClass == DownloadSizeClass.SMALL_DIRECT }
                smallCount < maxActiveSmallFiles
            }
            DownloadSizeClass.MEDIUM -> {
                val chunkableCount = active.values.count { it.sizeClass != DownloadSizeClass.SMALL_DIRECT }
                chunkableCount < maxActiveChunkableFiles
            }
            DownloadSizeClass.LARGE -> {
                val chunkableCount = active.values.count { it.sizeClass != DownloadSizeClass.SMALL_DIRECT }
                val largeCount = active.values.count { it.sizeClass == DownloadSizeClass.LARGE }
                chunkableCount < maxActiveChunkableFiles && largeCount < maxActiveLargeFiles
            }
        }
    }

    private fun createAndRegisterLeaseLocked(
        downloadId: Long,
        host: String,
        totalBytes: Long,
        requestedMaxChunks: Int,
        isImageTarget: Boolean,
        supportsRanges: Boolean,
        sizeClass: DownloadSizeClass
    ): DownloadLease {
        val activeChunkable = active.values.filter { it.sizeClass != DownloadSizeClass.SMALL_DIRECT }
        val activeSameHostCount = if (host.isBlank()) {
            1
        } else {
            active.values.count { it.host == host } + 1
        }
        val activeChunkableCount = if (sizeClass == DownloadSizeClass.SMALL_DIRECT) {
            activeChunkable.size
        } else {
            activeChunkable.size + 1
        }
        val activeChunkableConnections = activeChunkable.sumOf { it.effectiveChunks }

        val effectiveChunks = resolveConcurrentChunkCount(
            totalBytes = totalBytes,
            requestedMaxChunks = requestedMaxChunks,
            isImageTarget = isImageTarget,
            supportsRanges = supportsRanges,
            host = host,
            activeChunkableCount = activeChunkableCount,
            activeChunkableConnections = activeChunkableConnections,
            activeSameHostCount = activeSameHostCount,
            maxChunkableConnections = maxChunkableConnections,
            maxConnectionsPerSharedHost = maxConnectionsPerSharedHost
        )
        val lease = DownloadLease(
            downloadId = downloadId,
            host = host,
            sizeClass = sizeClass,
            effectiveChunks = effectiveChunks
        )
        active[downloadId] = lease
        return lease
    }

    companion object {
        const val DEFAULT_MAX_TOTAL_ACTIVE_FILES = 6
        const val DEFAULT_MAX_ACTIVE_CHUNKABLE_FILES = 3
        const val DEFAULT_MAX_ACTIVE_LARGE_FILES = 2
        const val DEFAULT_MAX_ACTIVE_SMALL_FILES = 4
        const val DEFAULT_MAX_ACTIVE_FILES_PER_HOST = 3
        const val DEFAULT_MAX_CHUNKABLE_CONNECTIONS = 12
        const val DEFAULT_MAX_CONNECTIONS_PER_SHARED_HOST = 6

        val shared: DownloadConcurrencyCoordinator by lazy { DownloadConcurrencyCoordinator() }

        fun classify(
            totalBytes: Long,
            requestedMaxChunks: Int = 8,
            isImageTarget: Boolean = false,
            supportsRanges: Boolean = true
        ): DownloadSizeClass {
            val baseSmart = ChunkedDownloadEngine.resolveSmartChunkCount(
                totalBytes = totalBytes,
                requestedMaxChunks = requestedMaxChunks,
                isImageTarget = isImageTarget,
                supportsRanges = supportsRanges
            )
            return when {
                baseSmart <= 1 -> DownloadSizeClass.SMALL_DIRECT
                totalBytes >= ChunkedDownloadEngine.SMART_CHUNK_TIER_75_MB -> DownloadSizeClass.LARGE
                else -> DownloadSizeClass.MEDIUM
            }
        }

        fun resolveConcurrentChunkCount(
            totalBytes: Long,
            requestedMaxChunks: Int,
            isImageTarget: Boolean = false,
            supportsRanges: Boolean = true,
            host: String = "",
            activeChunkableCount: Int = 1,
            activeChunkableConnections: Int = 0,
            activeSameHostCount: Int = 1,
            maxChunkableConnections: Int = DEFAULT_MAX_CHUNKABLE_CONNECTIONS,
            maxConnectionsPerSharedHost: Int = DEFAULT_MAX_CONNECTIONS_PER_SHARED_HOST
        ): Int {
            val baseSmart = ChunkedDownloadEngine.resolveSmartChunkCount(
                totalBytes = totalBytes,
                requestedMaxChunks = requestedMaxChunks,
                isImageTarget = isImageTarget,
                supportsRanges = supportsRanges
            )
            if (baseSmart <= 1) return 1

            val fairShare = when {
                activeChunkableCount <= 1 -> baseSmart
                activeChunkableCount == 2 -> minOf(baseSmart, 4)
                else -> minOf(baseSmart, 3)
            }
            val perHostCap = if (host.isBlank() || activeSameHostCount <= 1) {
                baseSmart
            } else {
                (maxConnectionsPerSharedHost / activeSameHostCount).coerceAtLeast(1)
            }
            val remainingBudget = (maxChunkableConnections - activeChunkableConnections).coerceAtLeast(1)
            return minOf(baseSmart, fairShare, perHostCap, remainingBudget).coerceAtLeast(1)
        }

        fun extractNormalizedHost(url: String): String {
            return runCatching {
                URI(url.trim()).host
                    ?.lowercase()
                    ?.removePrefix("www.")
                    .orEmpty()
            }.getOrDefault("")
        }
    }
}
