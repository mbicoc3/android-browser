package com.example.feature.downloads.engine

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Safe URL parsing, filename resolution, and local staging helpers for http(s),
 * inline `data:`, and captured `blob:` downloads without blocking the UI thread.
 */
object DownloadUriHelper {

    const val STAGED_BLOB_URI_PREFIX = "orbit-staged://blob/"
    const val STAGED_DATA_URI_PREFIX = "orbit-staged://data/"
    private const val MAX_INLINE_DATA_WORK_PARAM_CHARS = 4096

    private val CONTENT_DISPOSITION_EXTENDED_REGEX = Regex(
        """filename\*=(?:UTF-8''|utf-8''|"?)([^";]+)""",
        RegexOption.IGNORE_CASE
    )
    private val CONTENT_DISPOSITION_FILENAME_REGEX = Regex(
        """filename=(?:"([^"]+)"|([^";\s]+))""",
        RegexOption.IGNORE_CASE
    )

    private val COMMON_MIME_EXTENSIONS = mapOf(
        "application/pdf" to "pdf",
        "application/zip" to "zip",
        "application/x-zip-compressed" to "zip",
        "application/vnd.android.package-archive" to "apk",
        "application/json" to "json",
        "text/plain" to "txt",
        "text/csv" to "csv",
        "text/html" to "html",
        "image/png" to "png",
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/bmp" to "bmp",
        "image/avif" to "avif",
        "image/svg+xml" to "svg",
        "audio/mpeg" to "mp3",
        "video/mp4" to "mp4"
    )

    fun isHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    fun isBlobUrl(url: String): Boolean = url.trim().startsWith("blob:", ignoreCase = true)

    fun isDataUrl(url: String): Boolean = url.trim().startsWith("data:", ignoreCase = true)

    fun isStagedDownloadUrl(url: String): Boolean = url.trim().startsWith("orbit-staged://", ignoreCase = true)

    fun isSupportedDownloadUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return false
        return isHttpUrl(trimmed) || isDataUrl(trimmed) || isBlobUrl(trimmed) || isStagedDownloadUrl(trimmed)
    }

    private val IMAGE_FILE_EXTENSIONS = setOf(
        "jpg", "jpeg", "jpe", "jfif", "png", "webp", "gif", "bmp",
        "avif", "heic", "heif", "svg", "ico", "tif", "tiff"
    )

    fun isImageDownloadTarget(
        url: String,
        mimeType: String?,
        fileName: String? = null
    ): Boolean {
        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (cleanMime.startsWith("image/")) return true
        val lowerUrl = url.trim().lowercase()
        if (lowerUrl.startsWith("data:image/")) return true
        if (!fileName.isNullOrBlank()) {
            val cleanName = fileName.trim().lowercase()
            val dot = cleanName.lastIndexOf('.')
            if (dot in 1 until cleanName.length - 1) {
                val ext = cleanName.substring(dot + 1)
                if (ext in IMAGE_FILE_EXTENSIONS) return true
            }
        }
        val pathOnly = lowerUrl.substringBefore('#').substringBefore('?')
        val lastSeg = pathOnly.substringAfterLast('/')
        val urlDot = lastSeg.lastIndexOf('.')
        if (urlDot in 1 until lastSeg.length - 1 && lastSeg.substring(urlDot + 1) in IMAGE_FILE_EXTENSIONS) {
            return true
        }
        return lowerUrl.contains("pbs.twimg.com/media/") && !pathOnly.endsWith(".mp4")
    }

    fun shouldPreStageDataUri(url: String): Boolean =
        isDataUrl(url) && url.length > MAX_INLINE_DATA_WORK_PARAM_CHARS

    fun extractDataUriMimeType(dataUrl: String): String {
        val scanLimit = minOf(dataUrl.length, 256)
        val commaIndex = dataUrl.indexOf(',', startIndex = 0).takeIf { it in 6 until scanLimit } ?: return "application/octet-stream"
        val header = dataUrl.substring(5, commaIndex)
        return header.split(';')
            .firstOrNull()
            ?.trim()
            ?.takeIf { it.contains('/') }
            ?.lowercase()
            ?: "application/octet-stream"
    }

    fun extractFileNameFromContentDisposition(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrBlank()) return null
        val extendedMatch = CONTENT_DISPOSITION_EXTENDED_REGEX.find(contentDisposition)
        val raw = extendedMatch?.groupValues?.getOrNull(1)
            ?: CONTENT_DISPOSITION_FILENAME_REGEX.find(contentDisposition)?.let { m ->
                m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: m.groupValues.getOrNull(2)
            }
            ?: return null
        val cleaned = raw.trim().trim('"')
        val decoded = runCatching { Uri.decode(cleaned) }.getOrDefault(cleaned).trim()
        return decoded.takeIf { it.isNotBlank() }
    }

    fun resolveExtensionForMime(mimeType: String?): String {
        val clean = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (clean.isBlank()) return "bin"
        COMMON_MIME_EXTENSIONS[clean]?.let { return it }
        return MimeTypeMap.getSingleton().getExtensionFromMimeType(clean)
            ?.takeIf { it.isNotBlank() }
            ?: "bin"
    }

    fun safeGuessFileName(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
        preferredName: String? = null
    ): String {
        val explicit = preferredName?.trim()?.takeIf { it.isNotBlank() }
        if (explicit != null) {
            return DownloadFolderHelper.sanitizeFileName(explicit)
        }
        val fromDisposition = extractFileNameFromContentDisposition(contentDisposition)
        if (fromDisposition != null) {
            return DownloadFolderHelper.sanitizeFileName(fromDisposition)
        }

        val trimmed = url.trim()
        if (isDataUrl(trimmed)) {
            val resolvedMime = mimeType?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() }
                ?: extractDataUriMimeType(trimmed)
            val ext = resolveExtensionForMime(resolvedMime)
            return DownloadFolderHelper.sanitizeFileName("orbit_file_${System.currentTimeMillis()}.$ext")
        }
        if (isBlobUrl(trimmed) || isStagedDownloadUrl(trimmed)) {
            val ext = resolveExtensionForMime(mimeType)
            return DownloadFolderHelper.sanitizeFileName("orbit_download_${System.currentTimeMillis()}.$ext")
        }

        val boundedUrl = if (trimmed.length > 2048) trimmed.take(2048) else trimmed
        val guessed = runCatching {
            URLUtil.guessFileName(boundedUrl, contentDisposition, mimeType)
        }.getOrNull().orEmpty()
        return DownloadFolderHelper.sanitizeFileName(guessed.ifBlank { "orbit_download_${System.currentTimeMillis()}.bin" })
    }

    fun formatDisplayUrlForSheet(url: String): String {
        val trimmed = url.trim()
        return when {
            isDataUrl(trimmed) -> "Inline file (${extractDataUriMimeType(trimmed)})"
            isBlobUrl(trimmed) -> {
                val inner = trimmed.substring(5)
                val host = runCatching { Uri.parse(inner).host }.getOrNull()?.takeIf { it.isNotBlank() }
                if (host != null) "Page blob (${host.take(48)})" else "In-page blob file"
            }
            trimmed.startsWith(STAGED_BLOB_URI_PREFIX, ignoreCase = true) -> "Captured page download (Ready)"
            trimmed.startsWith(STAGED_DATA_URI_PREFIX, ignoreCase = true) -> "Captured inline file (Ready)"
            trimmed.length > 512 -> trimmed.take(512) + "…"
            else -> trimmed
        }
    }

    fun writeDataUriToTempStagingFile(
        context: Context,
        dataUrl: String,
        suggestedFileName: String
    ): Pair<File, String> {
        val stagingDir = File(context.cacheDir, "download_staging").apply { mkdirs() }
        val safeName = DownloadFolderHelper.sanitizeFileName(suggestedFileName)
        val tempFile = File(stagingDir, "orbit_data_${UUID.randomUUID()}_$safeName.part")
        val commaIndex = dataUrl.indexOf(',')
        if (commaIndex <= 5) error("Invalid data URL")
        val header = dataUrl.substring(5, commaIndex)
        val parts = header.split(';')
        val mimeType = parts.firstOrNull()?.trim()?.takeIf { it.contains('/') } ?: "application/octet-stream"
        val isBase64 = parts.any { it.equals("base64", ignoreCase = true) }

        FileOutputStream(tempFile).use { output ->
            if (isBase64) {
                decodeBase64PayloadToStream(dataUrl, commaIndex + 1, output)
            } else {
                decodePercentPayloadToStream(dataUrl, commaIndex + 1, output)
            }
            output.flush()
        }
        return tempFile to mimeType
    }

    private fun decodeBase64PayloadToStream(
        source: CharSequence,
        startIndex: Int,
        output: FileOutputStream
    ) {
        val outBuf = ByteArray(64 * 1024)
        var outPos = 0
        var quantum = 0
        var sextets = 0
        var index = startIndex
        val length = source.length
        while (index < length) {
            var c = source[index]
            if (c == '%' && index + 2 < length) {
                val hi = hexVal(source[index + 1])
                val lo = hexVal(source[index + 2])
                if (hi >= 0 && lo >= 0) {
                    c = ((hi shl 4) or lo).toChar()
                    index += 2
                }
            }
            index++
            val v = b64Val(c)
            when {
                v == -1 -> continue
                v == -2 -> break
                v < 0 -> throw IllegalArgumentException("Invalid Base64 character in data URI")
                else -> {
                    quantum = (quantum shl 6) or v
                    sextets++
                    if (sextets == 4) {
                        if (outPos + 3 > outBuf.size) {
                            output.write(outBuf, 0, outPos)
                            outPos = 0
                        }
                        outBuf[outPos++] = ((quantum ushr 16) and 0xFF).toByte()
                        outBuf[outPos++] = ((quantum ushr 8) and 0xFF).toByte()
                        outBuf[outPos++] = (quantum and 0xFF).toByte()
                        quantum = 0
                        sextets = 0
                    }
                }
            }
        }
        if (sextets == 2) {
            if (outPos + 1 > outBuf.size) {
                output.write(outBuf, 0, outPos)
                outPos = 0
            }
            outBuf[outPos++] = ((quantum ushr 4) and 0xFF).toByte()
        } else if (sextets == 3) {
            if (outPos + 2 > outBuf.size) {
                output.write(outBuf, 0, outPos)
                outPos = 0
            }
            outBuf[outPos++] = ((quantum ushr 10) and 0xFF).toByte()
            outBuf[outPos++] = ((quantum ushr 2) and 0xFF).toByte()
        }
        if (outPos > 0) output.write(outBuf, 0, outPos)
    }

    private fun decodePercentPayloadToStream(
        source: CharSequence,
        startIndex: Int,
        output: FileOutputStream
    ) {
        val outBuf = ByteArray(64 * 1024)
        var outPos = 0
        var index = startIndex
        val length = source.length
        while (index < length) {
            val c = source[index]
            if (c == '%' && index + 2 < length) {
                val hi = hexVal(source[index + 1])
                val lo = hexVal(source[index + 2])
                if (hi >= 0 && lo >= 0) {
                    if (outPos + 1 > outBuf.size) {
                        output.write(outBuf, 0, outPos)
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
                    outPos = 0
                }
                outBuf[outPos++] = c.code.toByte()
                index++
            } else {
                val count = if (Character.isHighSurrogate(c) && index + 1 < length && Character.isLowSurrogate(source[index + 1])) 2 else 1
                val bytes = source.subSequence(index, index + count).toString().toByteArray(Charsets.UTF_8)
                if (outPos + bytes.size > outBuf.size) {
                    output.write(outBuf, 0, outPos)
                    outPos = 0
                }
                bytes.copyInto(outBuf, outPos)
                outPos += bytes.size
                index += count
            }
        }
        if (outPos > 0) output.write(outBuf, 0, outPos)
    }

    private fun b64Val(c: Char): Int = when (c) {
        in 'A'..'Z' -> c.code - 'A'.code
        in 'a'..'z' -> c.code - 'a'.code + 26
        in '0'..'9' -> c.code - '0'.code + 52
        '+', '-' -> 62
        '/', '_' -> 63
        ' ', '\t', '\r', '\n' -> -1
        '=' -> -2
        else -> -3
    }

    private fun hexVal(c: Char): Int = when (c) {
        in '0'..'9' -> c.code - '0'.code
        in 'a'..'f' -> c.code - 'a'.code + 10
        in 'A'..'F' -> c.code - 'A'.code + 10
        else -> -1
    }
}
