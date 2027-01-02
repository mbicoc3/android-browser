package com.example.feature.media.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Free, zero-dependency Android MediaExtractor + MediaMuxer helper that merges
 * separate video (MP4/fMP4/TS) and audio (M4A/MP4) tracks into a single playable MP4.
 */
object MediaTrackMuxer {

    private const val INITIAL_BUFFER_SIZE = 1024 * 1024 // 1 MB sample buffer
    private const val MAX_BUFFER_SIZE = 8 * 1024 * 1024 // 8 MB ceiling for 4K keyframes

    fun muxVideoAndAudio(
        videoFile: File,
        audioFile: File?,
        outputFile: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Result<File> = runCatching {
        require(videoFile.exists() && videoFile.length() > 0L) {
            "Video track file is missing or empty"
        }
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val videoExtractor = MediaExtractor()
        val validAudioFile = audioFile?.takeIf { it.exists() && it.length() > 0L }
        val audioExtractor = if (validAudioFile != null) {
            MediaExtractor()
        } else null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var muxSucceeded = false

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            val videoTrackIdx = findTrackIndex(videoExtractor, "video/")
            require(videoTrackIdx >= 0) { "No compatible video track found" }
            videoExtractor.selectTrack(videoTrackIdx)
            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)

            val videoDurationUs = videoFormat.getLongOrDefault(MediaFormat.KEY_DURATION, 0L)
            val embeddedAudioIdx = findTrackIndex(videoExtractor, "audio/")

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoFormat)

            var outAudioTrack = -1
            var activeAudioExtractor: MediaExtractor? = null
            var activeAudioTrackIdx = -1

            if (audioExtractor != null && validAudioFile != null) {
                runCatching {
                    audioExtractor.setDataSource(validAudioFile.absolutePath)
                    val extAudioIdx = findTrackIndex(audioExtractor, "audio/")
                    if (extAudioIdx >= 0) {
                        audioExtractor.selectTrack(extAudioIdx)
                        val audioFormat = audioExtractor.getTrackFormat(extAudioIdx)
                        val addedTrack = muxer.addTrack(audioFormat)
                        outAudioTrack = addedTrack
                        activeAudioExtractor = audioExtractor
                        activeAudioTrackIdx = extAudioIdx
                    }
                }
            }
            // Fall back to embedded audio if external audio was absent or incompatible.
            if (outAudioTrack < 0 && embeddedAudioIdx >= 0) {
                runCatching {
                    videoExtractor.selectTrack(embeddedAudioIdx)
                    val embAudioFormat = videoExtractor.getTrackFormat(embeddedAudioIdx)
                    outAudioTrack = muxer.addTrack(embAudioFormat)
                    activeAudioExtractor = null
                    activeAudioTrackIdx = embeddedAudioIdx
                }
            }

            muxer.start()
            muxerStarted = true

            var buffer = ByteBuffer.allocate(INITIAL_BUFFER_SIZE)
            val bufferInfo = MediaCodec.BufferInfo()
            val lastPtsByTrack = mutableMapOf<Int, Long>()

            // Copy video samples (and embedded audio if present on the same container)
            val videoResult = copyTrackSamples(
                extractor = videoExtractor,
                trackMap = if (activeAudioExtractor == null && outAudioTrack >= 0) {
                    mapOf(videoTrackIdx to outVideoTrack, activeAudioTrackIdx to outAudioTrack)
                } else {
                    mapOf(videoTrackIdx to outVideoTrack)
                },
                muxer = muxer,
                initialBuffer = buffer,
                bufferInfo = bufferInfo,
                lastPtsByTrack = lastPtsByTrack,
                durationUs = videoDurationUs,
                progressStart = 0f,
                progressSpan = if (activeAudioExtractor != null && outAudioTrack >= 0) 0.65f else 1f,
                onProgress = onProgress,
                isCancelled = isCancelled
            )
            buffer = videoResult

            // Copy external audio samples if present
            val extAudio = activeAudioExtractor
            if (extAudio != null && outAudioTrack >= 0) {
                val audioDurUs = extAudio.getTrackFormat(activeAudioTrackIdx)
                    .getLongOrDefault(MediaFormat.KEY_DURATION, videoDurationUs)
                copyTrackSamples(
                    extractor = extAudio,
                    trackMap = mapOf(activeAudioTrackIdx to outAudioTrack),
                    muxer = muxer,
                    initialBuffer = buffer,
                    bufferInfo = bufferInfo,
                    lastPtsByTrack = lastPtsByTrack,
                    durationUs = audioDurUs,
                    progressStart = 0.65f,
                    progressSpan = 0.35f,
                    onProgress = onProgress,
                    isCancelled = isCancelled
                )
            }

            muxer.stop()
            muxerStarted = false
            muxSucceeded = outputFile.exists() && outputFile.length() > 0L
            check(muxSucceeded) { "Muxed output file is empty" }
            onProgress(1f)
            outputFile
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            if (!muxSucceeded) {
                runCatching { outputFile.delete() }
            }
        }
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    private fun copyTrackSamples(
        extractor: MediaExtractor,
        trackMap: Map<Int, Int>,
        muxer: MediaMuxer,
        initialBuffer: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo,
        lastPtsByTrack: MutableMap<Int, Long>,
        durationUs: Long,
        progressStart: Float,
        progressSpan: Float,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean
    ): ByteBuffer {
        var buffer = initialBuffer
        while (true) {
            if (isCancelled()) throw InterruptedException("Mux cancelled")
            val sampleTrack = extractor.sampleTrackIndex
            if (sampleTrack < 0) break
            val outTrack = trackMap[sampleTrack]
            if (outTrack == null) {
                extractor.advance()
                continue
            }
            buffer.clear()
            val sampleSize = try {
                extractor.readSampleData(buffer, 0)
            } catch (_: IllegalArgumentException) {
                if (buffer.capacity() >= MAX_BUFFER_SIZE) throw IllegalStateException("Frame exceeds buffer limit")
                buffer = ByteBuffer.allocate(minOf(buffer.capacity() * 2, MAX_BUFFER_SIZE))
                extractor.readSampleData(buffer, 0)
            }
            if (sampleSize < 0) break
            val sampleTime = extractor.sampleTime.coerceAtLeast(0L)
            val prevPts = lastPtsByTrack[outTrack] ?: 0L
            val monotonicPts = if (sampleTime >= prevPts) sampleTime else prevPts
            lastPtsByTrack[outTrack] = monotonicPts
            bufferInfo.offset = 0
            bufferInfo.size = sampleSize
            bufferInfo.presentationTimeUs = monotonicPts
            bufferInfo.flags = mapSampleFlagsToBufferFlags(extractor.sampleFlags)
            muxer.writeSampleData(outTrack, buffer, bufferInfo)
            if (durationUs > 0L) {
                val frac = (sampleTime.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                onProgress(progressStart + frac * progressSpan)
            }
            extractor.advance()
        }
        return buffer
    }

    internal fun mapSampleFlagsToBufferFlags(sampleFlags: Int): Int {
        var bufferFlags = 0
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            bufferFlags = bufferFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
            bufferFlags = bufferFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return bufferFlags
    }

    private fun MediaFormat.getLongOrDefault(key: String, defaultValue: Long): Long {
        return if (containsKey(key)) runCatching { getLong(key) }.getOrDefault(defaultValue) else defaultValue
    }
}
