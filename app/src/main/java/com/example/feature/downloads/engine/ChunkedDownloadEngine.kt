package com.example.feature.downloads.engine

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class ChunkRange(
    val index: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0L
) {
    val totalLength: Long
        get() = (endByte - startByte + 1L).coerceAtLeast(0L)

    val isComplete: Boolean
        get() = downloadedBytes >= totalLength
}

data class DownloadProgressSnapshot(
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val chunkCount: Int,
    val supportsRanges: Boolean,
    val mimeType: String,
    val stagingPath: String
)

data class CompletedStagingResult(
    val stagingFile: File,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val chunkCount: Int,
    val supportsRanges: Boolean,
    val mimeType: String
)

/**
 * Multi-chunk HTTP Range download engine with positional lock-free FileChannel writes,
 * rolling download speed calculation, and .meta.json pause/resume checkpointing.
 */
class ChunkedDownloadEngine(
    private val client: OkHttpClient
) {

    suspend fun downloadToStaging(
        context: Context,
        downloadId: Long,
        url: String,
        fileName: String,
        requestedChunks: Int,
        existingStagingPath: String,
        preStagedFilePath: String = "",
        requestHeaders: Map<String, String> = emptyMap(),
        preProbedResult: com.example.feature.downloads.model.DownloadProbeResult? = null,
        isStopped: () -> Boolean,
        onProgress: suspend (DownloadProgressSnapshot) -> Unit
    ): CompletedStagingResult = withContext(Dispatchers.IO) {
        val stagingDir = File(context.cacheDir, "download_staging").apply { mkdirs() }
        val safeName = DownloadFolderHelper.sanitizeFileName(fileName)
        val stagingFile = if (existingStagingPath.isNotBlank() && !DownloadUriHelper.isStagedDownloadUrl(url)) {
            File(existingStagingPath)
        } else {
            File(stagingDir, "orbit_${downloadId}_$safeName.part")
        }
        val metaFile = File("${stagingFile.absolutePath}.meta.json")

        val stagedCandidate = preStagedFilePath.trim()
            .ifBlank { if (DownloadUriHelper.isStagedDownloadUrl(url)) existingStagingPath.trim() else "" }
        if (stagedCandidate.isNotBlank()) {
            val sourceFile = File(stagedCandidate)
            if (sourceFile.exists() && sourceFile.isFile) {
                return@withContext finalizePreStagedFile(
                    preStagedFile = sourceFile,
                    stagingFile = stagingFile,
                    metaFile = metaFile,
                    mimeType = requestHeaders["X-Orbit-Mime"] ?: "application/octet-stream",
                    onProgress = onProgress
                )
            }
        }

        if (DownloadUriHelper.isStagedDownloadUrl(url) || DownloadUriHelper.isBlobUrl(url)) {
            error("Page download data expired; please tap download again")
        }

        if (url.startsWith("data:", ignoreCase = true)) {
            return@withContext saveDataUriToStaging(
                dataUrl = url,
                stagingFile = stagingFile,
                metaFile = metaFile,
                onProgress = onProgress
            )
        }

        val hintMime = requestHeaders["X-Orbit-Mime"]?.substringBefore(';')?.trim()?.ifBlank { null }
            ?: "application/octet-stream"
        val httpHeaders = requestHeaders.filterKeys { !it.equals("X-Orbit-Mime", ignoreCase = true) }
        val isImageDirect = DownloadUriHelper.isImageDownloadTarget(url, hintMime, fileName)
        if (isImageDirect) {
            return@withContext downloadSingleStream(
                url = url,
                expectedBytes = -1L,
                fallbackMime = hintMime,
                stagingFile = stagingFile,
                metaFile = metaFile,
                requestHeaders = httpHeaders,
                isStopped = isStopped,
                onProgress = onProgress
            )
        }

        val probe = preProbedResult ?: DownloadFolderHelper.probeRemoteFile(
            client,
            url,
            fallbackMime = hintMime,
            headers = httpHeaders
        )
        val effectiveChunks = resolveSmartChunkCount(
            totalBytes = probe.totalBytes,
            requestedMaxChunks = requestedChunks,
            isImageTarget = DownloadUriHelper.isImageDownloadTarget(
                url,
                probe.mimeType,
                probe.suggestedFileName ?: fileName
            ),
            supportsRanges = probe.supportsRanges
        )

        if (probe.supportsRanges && probe.totalBytes > 0L && effectiveChunks > 1) {
            try {
                downloadChunkedParallel(
                    url = url,
                    totalBytes = probe.totalBytes,
                    eTag = probe.eTag,
                    mimeType = probe.mimeType,
                    requestedChunks = effectiveChunks,
                    stagingFile = stagingFile,
                    metaFile = metaFile,
                    requestHeaders = httpHeaders,
                    isStopped = isStopped,
                    onProgress = onProgress
                )
            } catch (_: RangeIgnoredException) {
                if (isStopped()) throw CancellationException("Stopped")
                metaFile.delete()
                stagingFile.delete()
                downloadSingleStream(
                    url = url,
                    expectedBytes = probe.totalBytes,
                    fallbackMime = probe.mimeType,
                    stagingFile = stagingFile,
                    metaFile = metaFile,
                    requestHeaders = httpHeaders,
                    isStopped = isStopped,
                    onProgress = onProgress
                )
            }
        } else {
            downloadSingleStream(
                url = url,
                expectedBytes = probe.totalBytes,
                fallbackMime = probe.mimeType,
                stagingFile = stagingFile,
                metaFile = metaFile,
                requestHeaders = httpHeaders,
                isStopped = isStopped,
                onProgress = onProgress
            )
        }
    }

    private suspend fun finalizePreStagedFile(
        preStagedFile: File,
        stagingFile: File,
        metaFile: File,
        mimeType: String,
        onProgress: suspend (DownloadProgressSnapshot) -> Unit
    ): CompletedStagingResult {
        metaFile.delete()
        stagingFile.parentFile?.mkdirs()
        if (preStagedFile.absolutePath != stagingFile.absolutePath) {
            if (!preStagedFile.renameTo(stagingFile)) {
                preStagedFile.inputStream().use { input ->
                    FileOutputStream(stagingFile).use { output ->
                        input.copyTo(output, STREAM_BUFFER_BYTES)
                        output.flush()
                    }
                }
                preStagedFile.delete()
            }
        }
        val bytes = stagingFile.length()
        val resolvedMime = mimeType.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        onProgress(
            DownloadProgressSnapshot(
                bytesDownloaded = bytes,
                totalBytes = bytes,
                speedBytesPerSec = bytes,
                chunkCount = 1,
                supportsRanges = false,
                mimeType = resolvedMime,
                stagingPath = stagingFile.absolutePath
            )
        )
        return CompletedStagingResult(
            stagingFile = stagingFile,
            bytesDownloaded = bytes,
            totalBytes = bytes,
            chunkCount = 1,
            supportsRanges = false,
            mimeType = resolvedMime
        )
    }

    private suspend fun saveDataUriToStaging(
        dataUrl: String,
        stagingFile: File,
        metaFile: File,
        onProgress: suspend (DownloadProgressSnapshot) -> Unit
    ): CompletedStagingResult {
        metaFile.delete()
        val commaIndex = dataUrl.indexOf(',')
        if (commaIndex <= 5) error("Invalid data URL")
        val header = dataUrl.substring(5, commaIndex)
        val parts = header.split(';')
        val mimeType = parts.firstOrNull()?.trim()?.takeIf { it.contains('/') } ?: "application/octet-stream"
        val isBase64 = parts.any { it.equals("base64", ignoreCase = true) }

        stagingFile.parentFile?.mkdirs()
        var writtenBytes = 0L
        FileOutputStream(stagingFile).use { output ->
            writtenBytes = if (isBase64) {
                streamDecodeBase64Payload(
                    source = dataUrl,
                    startIndex = commaIndex + 1,
                    output = output
                )
            } else {
                streamDecodePercentPayload(
                    source = dataUrl,
                    startIndex = commaIndex + 1,
                    output = output
                )
            }
            output.flush()
        }

        onProgress(
            DownloadProgressSnapshot(
                bytesDownloaded = writtenBytes,
                totalBytes = writtenBytes,
                speedBytesPerSec = writtenBytes,
                chunkCount = 1,
                supportsRanges = false,
                mimeType = mimeType,
                stagingPath = stagingFile.absolutePath
            )
        )
        return CompletedStagingResult(
            stagingFile = stagingFile,
            bytesDownloaded = writtenBytes,
            totalBytes = writtenBytes,
            chunkCount = 1,
            supportsRanges = false,
            mimeType = mimeType
        )
    }

    private suspend fun streamDecodeBase64Payload(
        source: CharSequence,
        startIndex: Int,
        output: FileOutputStream
    ): Long {
        val outBuf = ByteArray(STREAM_BUFFER_BYTES)
        var outPos = 0
        var totalWritten = 0L
        var quantum = 0
        var sextetCount = 0
        var index = startIndex
        val length = source.length

        while (index < length) {
            if ((index and 0x3FFF) == 0) currentCoroutineContext().ensureActive()
            var c = source[index]
            if (c == '%' && index + 2 < length) {
                val hi = hexDigitValue(source[index + 1])
                val lo = hexDigitValue(source[index + 2])
                if (hi >= 0 && lo >= 0) {
                    c = ((hi shl 4) or lo).toChar()
                    index += 2
                }
            }
            index++

            val value = base64CharValue(c)
            when {
                value == -1 -> continue // ASCII whitespace
                value == -2 -> break // '=' padding reached
                value < 0 -> throw IllegalArgumentException("Invalid Base64 character in data URI")
                else -> {
                    quantum = (quantum shl 6) or value
                    sextetCount++
                    if (sextetCount == 4) {
                        if (outPos + 3 > outBuf.size) {
                            output.write(outBuf, 0, outPos)
                            totalWritten += outPos
                            outPos = 0
                        }
                        outBuf[outPos++] = ((quantum ushr 16) and 0xFF).toByte()
                        outBuf[outPos++] = ((quantum ushr 8) and 0xFF).toByte()
                        outBuf[outPos++] = (quantum and 0xFF).toByte()
                        quantum = 0
                        sextetCount = 0
                    }
                }
            }
        }

        if (sextetCount == 1) {
            throw IllegalArgumentException("Truncated Base64 payload in data URI")
        } else if (sextetCount == 2) {
            if (outPos + 1 > outBuf.size) {
                output.write(outBuf, 0, outPos)
                totalWritten += outPos
                outPos = 0
            }
            outBuf[outPos++] = ((quantum ushr 4) and 0xFF).toByte()
        } else if (sextetCount == 3) {
            if (outPos + 2 > outBuf.size) {
                output.write(outBuf, 0, outPos)
                totalWritten += outPos
                outPos = 0
            }
            outBuf[outPos++] = ((quantum ushr 10) and 0xFF).toByte()
            outBuf[outPos++] = ((quantum ushr 2) and 0xFF).toByte()
        }

        if (outPos > 0) {
            output.write(outBuf, 0, outPos)
            totalWritten += outPos
        }
        return totalWritten
    }

    private suspend fun streamDecodePercentPayload(
        source: CharSequence,
        startIndex: Int,
        output: FileOutputStream
    ): Long {
        val outBuf = ByteArray(STREAM_BUFFER_BYTES)
        var outPos = 0
        var totalWritten = 0L
        var index = startIndex
        val length = source.length

        while (index < length) {
            if ((index and 0x3FFF) == 0) currentCoroutineContext().ensureActive()
            val c = source[index]
            if (c == '%' && index + 2 < length) {
                val hi = hexDigitValue(source[index + 1])
                val lo = hexDigitValue(source[index + 2])
                if (hi >= 0 && lo >= 0) {
                    if (outPos + 1 > outBuf.size) {
                        output.write(outBuf, 0, outPos)
                        totalWritten += outPos
                        outPos = 0
                    }
                    outBuf[outPos++] = ((hi shl 4) or lo).toByte()
                    index += 3
                    continue
                }
            }
            if (c.code < 0x80) {
                if (outPos + 1 > outBuf.size) {
                    output.write(outBuf, 0, outPos)
                    totalWritten += outPos
                    outPos = 0
                }
                outBuf[outPos++] = c.code.toByte()
                index++
            } else {
                val charCount = if (Character.isHighSurrogate(c) && index + 1 < length && Character.isLowSurrogate(source[index + 1])) 2 else 1
                val utf8 = source.subSequence(index, index + charCount).toString().toByteArray(Charsets.UTF_8)
                if (outPos + utf8.size > outBuf.size) {
                    output.write(outBuf, 0, outPos)
                    totalWritten += outPos
                    outPos = 0
                }
                utf8.copyInto(outBuf, destinationOffset = outPos)
                outPos += utf8.size
                index += charCount
            }
        }
        if (outPos > 0) {
            output.write(outBuf, 0, outPos)
            totalWritten += outPos
        }
        return totalWritten
    }

    private suspend fun downloadChunkedParallel(
        url: String,
        totalBytes: Long,
        eTag: String?,
        mimeType: String,
        requestedChunks: Int,
        stagingFile: File,
        metaFile: File,
        requestHeaders: Map<String, String> = emptyMap(),
        isStopped: () -> Boolean,
        onProgress: suspend (DownloadProgressSnapshot) -> Unit
    ): CompletedStagingResult = coroutineScope {
        val chunks = loadOrCreateChunks(
            metaFile = metaFile,
            stagingFile = stagingFile,
            url = url,
            totalBytes = totalBytes,
            eTag = eTag,
            requestedChunks = requestedChunks
        )

        stagingFile.parentFile?.mkdirs()
        val raf = RandomAccessFile(stagingFile, "rw")
        raf.setLength(totalBytes)
        val channel = raf.channel

        val progressArray = Array(chunks.size) { idx -> AtomicLong(chunks[idx].downloadedBytes) }
        val totalDownloaded = AtomicLong(chunks.sumOf { it.downloadedBytes })
        val lastEmitMs = AtomicLong(System.currentTimeMillis())
        val lastWindowBytes = AtomicLong(totalDownloaded.get())
        val speedRef = AtomicLong(0L)
        val progressLock = Any()
        val firstFailure = AtomicReference<Throwable?>(null)

        onProgress(
            DownloadProgressSnapshot(
                bytesDownloaded = totalDownloaded.get(),
                totalBytes = totalBytes,
                speedBytesPerSec = 0L,
                chunkCount = chunks.size,
                supportsRanges = true,
                mimeType = mimeType,
                stagingPath = stagingFile.absolutePath
            )
        )

        try {
            val jobs = chunks.map { chunk ->
                async(Dispatchers.IO) {
                    if (chunk.isComplete) return@async
                    val startOffset = chunk.startByte + chunk.downloadedBytes
                    val request = Request.Builder()
                        .url(url)
                        .applyCustomHeaders(requestHeaders)
                        .header("Range", "bytes=$startOffset-${chunk.endByte}")
                        .build()

                    client.newCall(request).execute().use { response ->
                        if (response.code == 200) {
                            throw RangeIgnoredException()
                        }
                        if (response.code != 206) {
                            error("HTTP ${response.code} for chunk ${chunk.index}")
                        }
                        val contentRangeHeader = response.header("Content-Range")
                        if (!contentRangeHeader.isNullOrBlank()) {
                            val parsedRange = parseContentRangeHeader(contentRangeHeader)
                                ?: throw RangeIgnoredException()
                            if (parsedRange.start != startOffset) {
                                throw RangeIgnoredException()
                            }
                            if (parsedRange.total != null && parsedRange.total != totalBytes) {
                                error("Remote file size mismatch: expected $totalBytes, got ${parsedRange.total}")
                            }
                        }

                        val body = response.body ?: error("Empty response body")
                        val buffer = ByteArray(STREAM_BUFFER_BYTES)
                        var writePosition = startOffset
                        var chunkWritten = chunk.downloadedBytes

                        body.byteStream().use { input ->
                            while (true) {
                                ensureActive()
                                if (isStopped() || firstFailure.get() != null) {
                                    throw CancellationException("Stopped")
                                }
                                val remaining = (chunk.endByte - writePosition + 1L).coerceAtLeast(0L)
                                if (remaining == 0L) break

                                val read = input.read(buffer)
                                if (read == -1) break

                                val bytesToWrite = minOf(read.toLong(), remaining).toInt()
                                val byteBuffer = ByteBuffer.wrap(buffer, 0, bytesToWrite)
                                while (byteBuffer.hasRemaining()) {
                                    writePosition += channel.write(byteBuffer, writePosition)
                                }
                                chunkWritten += bytesToWrite
                                progressArray[chunk.index].set(chunkWritten)
                                val currentTotal = totalDownloaded.addAndGet(bytesToWrite.toLong())

                                val now = System.currentTimeMillis()
                                val prevMs = lastEmitMs.get()
                                if (now - prevMs >= PROGRESS_INTERVAL_MS && lastEmitMs.compareAndSet(prevMs, now)) {
                                    val elapsedSec = ((now - prevMs).coerceAtLeast(1L)) / 1000.0
                                    val deltaBytes = (currentTotal - lastWindowBytes.getAndSet(currentTotal)).coerceAtLeast(0L)
                                    val instantSpeed = (deltaBytes / elapsedSec).toLong()
                                    speedRef.set(instantSpeed)

                                    val snapshot = synchronized(progressLock) {
                                        val updatedChunks = chunks.mapIndexed { i, c ->
                                            c.copy(downloadedBytes = progressArray[i].get())
                                        }
                                        saveMetadata(metaFile, url, totalBytes, eTag, updatedChunks)
                                        DownloadProgressSnapshot(
                                            bytesDownloaded = currentTotal,
                                            totalBytes = totalBytes,
                                            speedBytesPerSec = instantSpeed,
                                            chunkCount = chunks.size,
                                            supportsRanges = true,
                                            mimeType = mimeType,
                                            stagingPath = stagingFile.absolutePath
                                        )
                                    }
                                    onProgress(snapshot)
                                }
                            }
                        }

                        if (chunkWritten < chunk.totalLength) {
                            error("Incomplete chunk ${chunk.index}: $chunkWritten/${chunk.totalLength}")
                        }
                    }
                }
            }
            jobs.awaitAll()
            CompletedStagingResult(
                stagingFile = stagingFile,
                bytesDownloaded = totalDownloaded.get(),
                totalBytes = totalBytes,
                chunkCount = chunks.size,
                supportsRanges = true,
                mimeType = mimeType
            )
        } catch (ce: CancellationException) {
            val savedChunks = chunks.mapIndexed { i, c -> c.copy(downloadedBytes = progressArray[i].get()) }
            saveMetadata(metaFile, url, totalBytes, eTag, savedChunks)
            throw ce
        } catch (t: Throwable) {
            firstFailure.compareAndSet(null, t)
            if (t is RangeIgnoredException) {
                runCatching { metaFile.delete() }
            } else {
                val savedChunks = chunks.mapIndexed { i, c -> c.copy(downloadedBytes = progressArray[i].get()) }
                saveMetadata(metaFile, url, totalBytes, eTag, savedChunks)
            }
            throw t
        } finally {
            runCatching { channel.force(false) }
            runCatching { channel.close() }
            runCatching { raf.close() }
        }
    }

    private suspend fun downloadSingleStream(
        url: String,
        expectedBytes: Long,
        fallbackMime: String,
        stagingFile: File,
        metaFile: File,
        requestHeaders: Map<String, String> = emptyMap(),
        isStopped: () -> Boolean,
        onProgress: suspend (DownloadProgressSnapshot) -> Unit
    ): CompletedStagingResult {
        metaFile.delete()
        val request = Request.Builder()
            .url(url)
            .applyCustomHeaders(requestHeaders)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("Empty response body")
            val totalBytes = body.contentLength().takeIf { it > 0L } ?: expectedBytes
            val mimeType = body.contentType()?.toString()
                ?.substringBefore(';')
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: fallbackMime

            onProgress(
                DownloadProgressSnapshot(
                    bytesDownloaded = 0L,
                    totalBytes = totalBytes,
                    speedBytesPerSec = 0L,
                    chunkCount = 1,
                    supportsRanges = false,
                    mimeType = mimeType,
                    stagingPath = stagingFile.absolutePath
                )
            )

            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var downloaded = 0L
            var lastWindowBytes = 0L
            var lastEmitMs = System.currentTimeMillis()

            stagingFile.parentFile?.mkdirs()
            body.byteStream().use { input ->
                FileOutputStream(stagingFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (isStopped()) {
                            throw CancellationException("Stopped")
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= PROGRESS_INTERVAL_MS) {
                            val elapsedSec = ((now - lastEmitMs).coerceAtLeast(1L)) / 1000.0
                            val deltaBytes = (downloaded - lastWindowBytes).coerceAtLeast(0L)
                            val speed = (deltaBytes / elapsedSec).toLong()
                            lastWindowBytes = downloaded
                            lastEmitMs = now
                            onProgress(
                                DownloadProgressSnapshot(
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = speed,
                                    chunkCount = 1,
                                    supportsRanges = false,
                                    mimeType = mimeType,
                                    stagingPath = stagingFile.absolutePath
                                )
                            )
                        }
                    }
                    output.flush()
                }
            }

            return CompletedStagingResult(
                stagingFile = stagingFile,
                bytesDownloaded = downloaded,
                totalBytes = if (totalBytes > 0L) totalBytes else downloaded,
                chunkCount = 1,
                supportsRanges = false,
                mimeType = mimeType
            )
        }
    }

    private fun Request.Builder.applyCustomHeaders(headers: Map<String, String>): Request.Builder {
        headers.forEach { (name, value) ->
            val trimmedValue = value.trim()
            if (name.isNotBlank() && trimmedValue.isNotEmpty()) {
                runCatching { header(name, trimmedValue) }
            }
        }
        return this
    }

    private fun loadOrCreateChunks(
        metaFile: File,
        stagingFile: File,
        url: String,
        totalBytes: Long,
        eTag: String?,
        requestedChunks: Int
    ): List<ChunkRange> {
        if (metaFile.exists() && stagingFile.exists() && stagingFile.length() == totalBytes) {
            val restored = runCatching {
                val root = JSONObject(metaFile.readText())
                if (root.optString("url") != url || root.optLong("totalBytes") != totalBytes) {
                    return@runCatching null
                }
                val savedETag = root.optString("eTag")
                if (!eTag.isNullOrBlank() && savedETag.isNotBlank() && savedETag != eTag) {
                    return@runCatching null
                }
                val arr = root.getJSONArray("chunks")
                val loaded = (0 until arr.length()).map { idx ->
                    val obj = arr.getJSONObject(idx)
                    val start = obj.getLong("start")
                    val end = obj.getLong("end")
                    val len = (end - start + 1L).coerceAtLeast(0L)
                    ChunkRange(
                        index = obj.getInt("index"),
                        startByte = start,
                        endByte = end,
                        downloadedBytes = obj.getLong("written").coerceIn(0L, len)
                    )
                }
                val isValid = loaded.isNotEmpty() &&
                    loaded.first().startByte == 0L &&
                    loaded.last().endByte == totalBytes - 1L &&
                    loaded.indices.all { idx ->
                        val c = loaded[idx]
                        c.index == idx &&
                            c.startByte <= c.endByte &&
                            (idx == loaded.lastIndex || c.endByte + 1L == loaded[idx + 1].startByte)
                    }
                if (isValid) loaded else null
            }.getOrNull()
            if (!restored.isNullOrEmpty()) return restored
        }
        return planChunks(totalBytes, requestedChunks)
    }

    private fun saveMetadata(
        metaFile: File,
        url: String,
        totalBytes: Long,
        eTag: String?,
        chunks: List<ChunkRange>
    ) {
        runCatching {
            val arr = JSONArray()
            chunks.forEach { c ->
                arr.put(
                    JSONObject().apply {
                        put("index", c.index)
                        put("start", c.startByte)
                        put("end", c.endByte)
                        put("written", c.downloadedBytes)
                    }
                )
            }
            val root = JSONObject().apply {
                put("url", url)
                put("totalBytes", totalBytes)
                put("eTag", eTag.orEmpty())
                put("chunks", arr)
            }
            metaFile.writeText(root.toString())
        }
    }

    private class RangeIgnoredException : RuntimeException("Server ignored HTTP Range header")

    private data class ParsedContentRange(
        val start: Long,
        val end: Long,
        val total: Long?
    )

    private fun parseContentRangeHeader(header: String): ParsedContentRange? {
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes ", ignoreCase = true)) return null
        val rangeAndTotal = trimmed.substring(6).trim()
        val slashIndex = rangeAndTotal.indexOf('/')
        if (slashIndex <= 0) return null
        val rangePart = rangeAndTotal.substring(0, slashIndex).trim()
        val totalPart = rangeAndTotal.substring(slashIndex + 1).trim()
        val dashIndex = rangePart.indexOf('-')
        if (dashIndex <= 0) return null
        val start = rangePart.substring(0, dashIndex).toLongOrNull() ?: return null
        val end = rangePart.substring(dashIndex + 1).toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        val total = if (totalPart == "*") null else totalPart.toLongOrNull() ?: return null
        return ParsedContentRange(start = start, end = end, total = total)
    }

    private fun base64CharValue(c: Char): Int = when (c) {
        in 'A'..'Z' -> c.code - 'A'.code
        in 'a'..'z' -> c.code - 'a'.code + 26
        in '0'..'9' -> c.code - '0'.code + 52
        '+', '-' -> 62
        '/', '_' -> 63
        ' ', '\t', '\r', '\n' -> -1
        '=' -> -2
        else -> -3
    }

    private fun hexDigitValue(c: Char): Int = when (c) {
        in '0'..'9' -> c.code - '0'.code
        in 'a'..'f' -> c.code - 'a'.code + 10
        in 'A'..'F' -> c.code - 'A'.code + 10
        else -> -1
    }

    companion object {
        const val MIN_CHUNKED_SIZE_BYTES = 5L * 1024L * 1024L // 5 MB
        const val SMART_CHUNK_TIER_20_MB = 20L * 1024L * 1024L
        const val SMART_CHUNK_TIER_75_MB = 75L * 1024L * 1024L
        const val SMART_CHUNK_TIER_200_MB = 200L * 1024L * 1024L
        private const val STREAM_BUFFER_BYTES = 64 * 1024 // 64 KB I/O buffer
        private const val PROGRESS_INTERVAL_MS = 350L

        fun resolveSmartChunkCount(
            totalBytes: Long,
            requestedMaxChunks: Int,
            isImageTarget: Boolean = false,
            supportsRanges: Boolean = true
        ): Int {
            val maxCap = requestedMaxChunks.coerceIn(1, 8)
            if (isImageTarget || !supportsRanges || maxCap <= 1 || totalBytes < MIN_CHUNKED_SIZE_BYTES) {
                return 1
            }
            val sizeTierCap = when {
                totalBytes < SMART_CHUNK_TIER_20_MB -> 2
                totalBytes < SMART_CHUNK_TIER_75_MB -> 4
                totalBytes < SMART_CHUNK_TIER_200_MB -> 6
                else -> 8
            }
            return minOf(maxCap, sizeTierCap)
        }

        fun planChunks(totalBytes: Long, requestedChunks: Int): List<ChunkRange> {
            if (totalBytes <= 0L) return emptyList()
            val chunkCount = resolveSmartChunkCount(
                totalBytes = totalBytes,
                requestedMaxChunks = requestedChunks
            )
            if (chunkCount == 1) {
                return listOf(ChunkRange(index = 0, startByte = 0L, endByte = totalBytes - 1L))
            }
            val baseSize = totalBytes / chunkCount
            var cursor = 0L
            return List(chunkCount) { index ->
                val end = if (index == chunkCount - 1) totalBytes - 1L else (cursor + baseSize - 1L)
                val range = ChunkRange(index = index, startByte = cursor, endByte = end)
                cursor = end + 1L
                range
            }
        }
    }
}
