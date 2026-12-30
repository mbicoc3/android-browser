package com.example.feature.media.engine

import android.content.Context
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.media.MediaDownloadRequest
import com.example.feature.media.MediaTransferEvent
import com.example.feature.media.model.MediaFormatType
import com.example.feature.media.model.MediaKind
import com.example.feature.media.resolver.ManifestParser
import com.example.feature.media.resolver.MediaUrlUpgrader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Downloads media streams into Orbit's standard Downloads pipeline (`DownloadRepository`):
 *  - Direct progressive images & videos -> enqueued directly to `DownloadRepository` (chunked + resume!)
 *  - Dual-track DASH/MP4 or unencrypted HLS streams -> staged into `cacheDir/download_staging/`,
 *    muxed with Android `MediaMuxer` when needed, then published via `DownloadRepository(stagedFilePath=...)`.
 * Enforces cancellation, size caps, and automatic temp-file cleanup on failure.
 */
class MediaStreamDownloader(
    private val appContext: Context,
    private val okHttpClient: OkHttpClient,
    private val downloadRepository: DownloadRepository
) {
    private val stagingDir: File
        get() = File(appContext.cacheDir, "download_staging").apply { mkdirs() }

    suspend fun download(
        request: MediaDownloadRequest,
        onEvent: (MediaTransferEvent) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val option = request.option
        val item = request.item
        val fileName = buildOutputFileName(item.title, item.platformLabel, item.kind, option.mimeType, option.label)

        // Simple direct progressive download -> hand straight to Orbit's DownloadRepository
        if (option.formatType == MediaFormatType.DIRECT && option.audioUrl.isNullOrBlank()) {
            onEvent(MediaTransferEvent.Preparing("Queueing download..."))
            downloadRepository.enqueueDownload(
                url = option.url,
                suggestedFileName = fileName,
                mimeType = option.mimeType,
                isPrivateTab = request.isPrivateTab,
                userAgent = item.userAgent,
                refererUrl = item.refererUrl,
                cookieHeader = request.cookieHeader
            )
            onEvent(MediaTransferEvent.Queued(fileName))
            return@withContext Result.success(fileName)
        }

        // Complex stream (HLS playlist or separate video + audio requiring muxing)
        val jobId = UUID.randomUUID().toString().take(8)
        val tempVideoFile = File(stagingDir, "media_v_$jobId.mp4")
        val tempAudioFile = if (!option.audioUrl.isNullOrBlank()) File(stagingDir, "media_a_$jobId.m4a") else null
        val finalOutputFile = File(stagingDir, "media_out_$jobId.mp4")
        var handedOffToRepo = false

        try {
            currentCoroutineContext().ensureActive()
            onEvent(MediaTransferEvent.Preparing("Preparing stream..."))

            // 1. Download video stream
            if (option.formatType == MediaFormatType.HLS_M3U8) {
                downloadHlsStreamToFile(
                    playlistUrl = option.url,
                    destFile = tempVideoFile,
                    item = item,
                    cookieHeader = request.cookieHeader,
                    progressStart = 0f,
                    progressSpan = if (tempAudioFile != null) 0.65f else 0.90f,
                    statusPrefix = "Downloading video",
                    onEvent = onEvent
                )
            } else {
                downloadDirectToFile(
                    url = option.url,
                    initSegmentUrl = option.initSegmentUrl,
                    destFile = tempVideoFile,
                    item = item,
                    cookieHeader = request.cookieHeader,
                    progressStart = 0f,
                    progressSpan = if (tempAudioFile != null) 0.60f else 0.90f,
                    statusLabel = "Downloading video...",
                    onEvent = onEvent
                )
            }

            // 2. Download paired audio stream if present
            if (tempAudioFile != null && !option.audioUrl.isNullOrBlank()) {
                currentCoroutineContext().ensureActive()
                if (option.formatType == MediaFormatType.HLS_M3U8 || MediaUrlUpgrader.isHlsUrl(option.audioUrl)) {
                    downloadHlsStreamToFile(
                        playlistUrl = option.audioUrl,
                        destFile = tempAudioFile,
                        item = item,
                        cookieHeader = request.cookieHeader,
                        progressStart = 0.65f,
                        progressSpan = 0.25f,
                        statusPrefix = "Downloading audio",
                        onEvent = onEvent
                    )
                } else {
                    downloadDirectToFile(
                        url = option.audioUrl,
                        initSegmentUrl = option.audioInitSegmentUrl,
                        destFile = tempAudioFile,
                        item = item,
                        cookieHeader = request.cookieHeader,
                        progressStart = 0.60f,
                        progressSpan = 0.28f,
                        statusLabel = "Downloading audio...",
                        onEvent = onEvent
                    )
                }
            }

            currentCoroutineContext().ensureActive()
            val activeJob = currentCoroutineContext()[Job]

            // 3. Mux video + audio using Android built-in MediaExtractor + MediaMuxer
            val needsContainerRemux = tempAudioFile != null && tempAudioFile.exists() && tempAudioFile.length() > 0L
            val isMpegTs = looksLikeMpegTs(tempVideoFile)
            val outputToPublish: File
            val publishFileName: String
            val publishMime: String

            if (needsContainerRemux || isMpegTs) {
                onEvent(
                    MediaTransferEvent.Muxing(
                        0f,
                        if (needsContainerRemux) "Merging video & audio..." else "Finalizing video container..."
                    )
                )
                val muxRes = MediaTrackMuxer.muxVideoAndAudio(
                    videoFile = tempVideoFile,
                    audioFile = tempAudioFile?.takeIf { it.exists() && it.length() > 0L },
                    outputFile = finalOutputFile,
                    onProgress = { p ->
                        onEvent(
                            MediaTransferEvent.Muxing(
                                p,
                                if (needsContainerRemux) {
                                    "Merging video & audio... ${(p * 100).toInt()}%"
                                } else {
                                    "Finalizing video... ${(p * 100).toInt()}%"
                                }
                            )
                        )
                    },
                    isCancelled = { activeJob?.isActive == false }
                )
                currentCoroutineContext().ensureActive()
                val muxed = muxRes.getOrNull()
                if (muxed != null) {
                    outputToPublish = muxed
                    publishFileName = fileName
                    publishMime = "video/mp4"
                } else {
                    outputToPublish = tempVideoFile
                    publishFileName = if (isMpegTs) fileName.replaceAfterLast('.', "ts") else fileName
                    publishMime = if (isMpegTs) "video/mp2t" else "video/mp4"
                }
            } else {
                outputToPublish = tempVideoFile
                publishFileName = fileName
                publishMime = "video/mp4"
            }

            // 4. Hand off staged video to Orbit's DownloadRepository so it saves via SAF/MediaStore & shows in Downloads!
            downloadRepository.enqueueDownload(
                url = option.url,
                suggestedFileName = publishFileName,
                mimeType = publishMime,
                isPrivateTab = request.isPrivateTab,
                stagedFilePath = outputToPublish.absolutePath,
                userAgent = item.userAgent,
                refererUrl = item.refererUrl,
                cookieHeader = request.cookieHeader
            )
            handedOffToRepo = true
            // Clean up whichever temp files were not handed off
            if (outputToPublish != tempVideoFile) runCatching { tempVideoFile.delete() }
            runCatching { tempAudioFile?.delete() }
            onEvent(MediaTransferEvent.Queued(publishFileName))
            Result.success(publishFileName)
        } catch (ce: CancellationException) {
            cleanupTempFiles(tempVideoFile, tempAudioFile, finalOutputFile, handedOffToRepo)
            throw ce
        } catch (t: Throwable) {
            cleanupTempFiles(tempVideoFile, tempAudioFile, finalOutputFile, handedOffToRepo)
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Download failed"
            onEvent(MediaTransferEvent.Failed(msg))
            Result.failure(t)
        }
    }

    private suspend fun downloadHlsStreamToFile(
        playlistUrl: String,
        destFile: File,
        item: com.example.feature.media.model.DetectedMediaItem,
        cookieHeader: String?,
        progressStart: Float,
        progressSpan: Float,
        statusPrefix: String,
        onEvent: (MediaTransferEvent) -> Unit
    ) {
        val playlistBody = fetchString(playlistUrl, item.userAgent, item.refererUrl, cookieHeader)
            ?: error("Could not fetch stream playlist")
        // If caller supplied a master playlist, pick the best variant playlist automatically.
        var activeUrl = playlistUrl
        var activeBody = playlistBody
        if (activeBody.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            val master = ManifestParser.parseHlsPlaylist(activeUrl, activeBody)
            if (master.isDrmProtected) error("Stream is encrypted or DRM-protected")
            val bestVariant = master.options.firstOrNull() ?: error("No playable stream variants found")
            activeUrl = bestVariant.url
            activeBody = fetchString(activeUrl, item.userAgent, item.refererUrl, cookieHeader)
                ?: error("Could not fetch variant stream playlist")
        }
        val parsed = ManifestParser.parseHlsSegments(activeUrl, activeBody)
            ?: error("Stream is encrypted or unsupported")
        val (initSeg, segments) = parsed
        require(segments.isNotEmpty()) { "Playlist contains no downloadable segments" }

        val totalCount = segments.size + if (initSeg != null) 1 else 0
        var writtenBytes = 0L
        var doneCount = 0

        FileOutputStream(destFile).use { out ->
            if (!initSeg.isNullOrBlank()) {
                currentCoroutineContext().ensureActive()
                writtenBytes += appendUrlBytes(initSeg, out, item.userAgent, item.refererUrl, cookieHeader, writtenBytes)
                doneCount++
            }
            for (segUrl in segments) {
                currentCoroutineContext().ensureActive()
                writtenBytes += appendUrlBytes(segUrl, out, item.userAgent, item.refererUrl, cookieHeader, writtenBytes)
                doneCount++
                val frac = doneCount.toFloat() / totalCount.toFloat()
                onEvent(
                    MediaTransferEvent.Downloading(
                        progress = progressStart + frac * progressSpan,
                        status = "$statusPrefix... ${(frac * 100).toInt()}%"
                    )
                )
            }
        }
    }

    private suspend fun downloadDirectToFile(
        url: String,
        initSegmentUrl: String?,
        destFile: File,
        item: com.example.feature.media.model.DetectedMediaItem,
        cookieHeader: String?,
        progressStart: Float,
        progressSpan: Float,
        statusLabel: String,
        onEvent: (MediaTransferEvent) -> Unit
    ) {
        onEvent(MediaTransferEvent.Downloading(progressStart, statusLabel))
        var writtenBytes = 0L
        FileOutputStream(destFile).use { out ->
            if (!initSegmentUrl.isNullOrBlank() && initSegmentUrl != url) {
                currentCoroutineContext().ensureActive()
                writtenBytes += appendUrlBytes(initSegmentUrl, out, item.userAgent, item.refererUrl, cookieHeader, writtenBytes)
            }
            val req = buildRequest(url, item.userAgent, item.refererUrl, cookieHeader)
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} while downloading stream")
                val body = resp.body ?: error("Empty stream response")
                val totalLen = body.contentLength()
                val buf = ByteArray(32 * 1024)
                body.byteStream().use { input ->
                    var read: Int
                    var localRead = 0L
                    while (input.read(buf).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        writtenBytes += read
                        localRead += read
                        if (writtenBytes > MAX_STAGED_BYTES) {
                            error("Stream exceeds 500 MB staging limit")
                        }
                        out.write(buf, 0, read)
                        if (totalLen > 0L) {
                            val frac = (localRead.toFloat() / totalLen.toFloat()).coerceIn(0f, 1f)
                            onEvent(
                                MediaTransferEvent.Downloading(
                                    progress = progressStart + frac * progressSpan,
                                    status = "$statusLabel ${(frac * 100).toInt()}%"
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun appendUrlBytes(
        url: String,
        out: FileOutputStream,
        userAgent: String?,
        refererUrl: String?,
        cookieHeader: String?,
        alreadyWritten: Long
    ): Long {
        val req = buildRequest(url, userAgent, refererUrl, cookieHeader)
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} fetching media segment")
            val body = resp.body ?: error("Empty segment body")
            var total = 0L
            val buf = ByteArray(32 * 1024)
            body.byteStream().use { input ->
                var read: Int
                while (input.read(buf).also { read = it } != -1) {
                    total += read
                    if (alreadyWritten + total > MAX_STAGED_BYTES) {
                        error("Stream exceeds 500 MB staging limit")
                    }
                    out.write(buf, 0, read)
                }
            }
            return total
        }
    }

    private fun fetchString(
        url: String,
        userAgent: String?,
        refererUrl: String?,
        cookieHeader: String?
    ): String? = runCatching {
        okHttpClient.newCall(buildRequest(url, userAgent, refererUrl, cookieHeader)).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string()
        }
    }.getOrNull()

    private fun buildRequest(
        url: String,
        userAgent: String?,
        refererUrl: String?,
        cookieHeader: String?
    ): Request = Request.Builder().url(url).apply {
        if (!userAgent.isNullOrBlank()) header("User-Agent", userAgent)
        if (!refererUrl.isNullOrBlank()) header("Referer", refererUrl)
        if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
    }.build()

    private fun buildOutputFileName(
        title: String,
        platformLabel: String,
        kind: MediaKind,
        mimeType: String,
        qualityLabel: String
    ): String {
        val ext = when {
            kind == MediaKind.VIDEO -> "mp4"
            mimeType.contains("png", true) -> "png"
            mimeType.contains("webp", true) -> "webp"
            mimeType.contains("gif", true) -> "gif"
            mimeType.contains("avif", true) -> "avif"
            else -> "jpg"
        }
        val tag = qualityLabel.substringBefore('·').trim().replace(Regex("[^a-zA-Z0-9x]"), "").lowercase()
        val stem = MediaUrlUpgrader.buildSafeFileStem(title, platformLabel, tag)
        return "$stem.$ext"
    }

    private fun looksLikeMpegTs(file: File): Boolean {
        return runCatching {
            if (!file.exists() || file.length() < 377L) return false
            file.inputStream().use { input ->
                val header = ByteArray(377)
                val read = input.read(header)
                read >= 377 &&
                    header[0] == 0x47.toByte() &&
                    header[188] == 0x47.toByte() &&
                    header[376] == 0x47.toByte()
            }
        }.getOrDefault(false)
    }

    private fun cleanupTempFiles(videoFile: File, audioFile: File?, outFile: File, handedOff: Boolean) {
        if (!handedOff) {
            runCatching { videoFile.delete() }
            runCatching { outFile.delete() }
        }
        runCatching { audioFile?.delete() }
    }

    companion object {
        private const val MAX_STAGED_BYTES = 500L * 1024L * 1024L
    }
}
