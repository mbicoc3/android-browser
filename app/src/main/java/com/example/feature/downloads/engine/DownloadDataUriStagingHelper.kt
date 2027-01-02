package com.example.feature.downloads.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream

/**
 * Handles local pre-staged file finalization and streaming `data:` URI decoding
 * (Base64 and percent-encoded) into download staging files.
 */
internal object DownloadDataUriStagingHelper {

    suspend fun finalizePreStagedFile(
        preStagedFile: File,
        stagingFile: File,
        metaFile: File,
        mimeType: String,
        bufferBytes: Int,
        onProgress: suspend (DownloadProgressSnapshot) -> Unit
    ): CompletedStagingResult {
        metaFile.delete()
        stagingFile.parentFile?.mkdirs()
        if (preStagedFile.absolutePath != stagingFile.absolutePath) {
            if (!preStagedFile.renameTo(stagingFile)) {
                preStagedFile.inputStream().use { input ->
                    FileOutputStream(stagingFile).use { output ->
                        input.copyTo(output, bufferBytes)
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

    suspend fun saveDataUriToStaging(
        dataUrl: String,
        stagingFile: File,
        metaFile: File,
        bufferBytes: Int,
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
                    output = output,
                    bufferBytes = bufferBytes
                )
            } else {
                streamDecodePercentPayload(
                    source = dataUrl,
                    startIndex = commaIndex + 1,
                    output = output,
                    bufferBytes = bufferBytes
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
        output: FileOutputStream,
        bufferBytes: Int
    ): Long {
        val outBuf = ByteArray(bufferBytes)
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
        output: FileOutputStream,
        bufferBytes: Int
    ): Long {
        val outBuf = ByteArray(bufferBytes)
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
                val charCount = if (
                    Character.isHighSurrogate(c) &&
                    index + 1 < length &&
                    Character.isLowSurrogate(source[index + 1])
                ) 2 else 1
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
}
