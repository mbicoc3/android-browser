package com.example.feature.downloads.engine

import android.webkit.MimeTypeMap

/**
 * Pure MIME type and magic-byte sniffing helpers for accurate file-type
 * classification across Downloads cards and external viewers.
 */
object DownloadMimeResolver {

    const val MIME_APK = "application/vnd.android.package-archive"
    const val MIME_XPI = "application/x-xpinstall"
    const val GENERIC_MIME = "application/octet-stream"
    const val SNIFF_BYTES = 32

    private val GENERIC_MIMES = setOf(
        "",
        "*/*",
        GENERIC_MIME,
        "binary/octet-stream",
        "application/unknown",
        "application/force-download",
        "application/x-download",
        "application/binary"
    )

    private val EXTENSION_TO_MIME = mapOf(
        "apk" to MIME_APK,
        "apks" to GENERIC_MIME,
        "xapk" to GENERIC_MIME,
        "xpi" to MIME_XPI,
        "pdf" to "application/pdf",
        "epub" to "application/epub+zip",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "jpe" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "bmp" to "image/bmp",
        "svg" to "image/svg+xml",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "ico" to "image/x-icon",
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "avi" to "video/x-msvideo",
        "3gp" to "video/3gpp",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "opus" to "audio/opus",
        "wav" to "audio/wav",
        "flac" to "audio/flac",
        "zip" to "application/zip",
        "rar" to "application/vnd.rar",
        "7z" to "application/x-7z-compressed",
        "tar" to "application/x-tar",
        "gz" to "application/gzip",
        "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2",
        "xz" to "application/x-xz",
        "txt" to "text/plain",
        "log" to "text/plain",
        "md" to "text/plain",
        "csv" to "text/csv",
        "json" to "application/json",
        "xml" to "application/xml",
        "html" to "text/html",
        "htm" to "text/html",
        "css" to "text/css",
        "js" to "text/javascript",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odt" to "application/vnd.oasis.opendocument.text",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "rtf" to "application/rtf",
        "vcf" to "text/x-vcard",
        "ics" to "text/calendar"
    )

    private val MIME_TO_EXTENSION = mapOf(
        MIME_APK to "apk",
        MIME_XPI to "xpi",
        "application/pdf" to "pdf",
        "application/epub+zip" to "epub",
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/bmp" to "bmp",
        "image/svg+xml" to "svg",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "image/avif" to "avif",
        "video/mp4" to "mp4",
        "video/x-matroska" to "mkv",
        "video/webm" to "webm",
        "video/quicktime" to "mov",
        "video/x-msvideo" to "avi",
        "video/3gpp" to "3gp",
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/aac" to "aac",
        "audio/ogg" to "ogg",
        "audio/opus" to "opus",
        "audio/wav" to "wav",
        "audio/x-wav" to "wav",
        "audio/flac" to "flac",
        "application/zip" to "zip",
        "application/x-zip-compressed" to "zip",
        "application/vnd.rar" to "rar",
        "application/x-7z-compressed" to "7z",
        "application/gzip" to "gz",
        "text/plain" to "txt",
        "text/csv" to "csv",
        "text/html" to "html",
        "application/json" to "json",
        "application/xml" to "xml",
        "application/msword" to "doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.ms-excel" to "xls",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.ms-powerpoint" to "ppt",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx"
    )

    fun extractExtension(nameOrPath: String): String {
        val cleaned = nameOrPath.substringBefore('?').substringBefore('#').trim()
        val lastSegment = cleaned.substringAfterLast('/').substringAfterLast('\\')
        val dot = lastSegment.lastIndexOf('.')
        if (dot <= 0 || dot >= lastSegment.length - 1) return ""
        val ext = lastSegment.substring(dot + 1).lowercase()
        return ext.takeIf { it.length in 1..10 && it.all { ch -> ch.isLetterOrDigit() } }.orEmpty()
    }

    fun normalizeMime(raw: String?): String =
        raw?.substringBefore(';')?.trim()?.lowercase().orEmpty()

    fun isGenericMime(mime: String?): Boolean = normalizeMime(mime) in GENERIC_MIMES

    fun mimeFromExtension(extension: String): String? {
        val ext = extension.lowercase().trimStart('.')
        if (ext.isBlank()) return null
        EXTENSION_TO_MIME[ext]?.takeIf { !isGenericMime(it) }?.let { return it }
        return runCatching {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }.getOrNull()?.let { normalizeMime(it) }?.takeIf { !isGenericMime(it) }
    }

    fun extensionFromMime(mimeType: String?): String? {
        val clean = normalizeMime(mimeType)
        if (isGenericMime(clean)) return null
        MIME_TO_EXTENSION[clean]?.let { return it }
        return runCatching {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(clean)
        }.getOrNull()?.lowercase()?.takeIf { it.isNotBlank() && it != "bin" }
    }

    fun sniffMimeFromBytes(bytes: ByteArray, length: Int = bytes.size): String? {
        if (length < 4) return null
        fun b(i: Int) = bytes[i].toInt() and 0xFF

        if (b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF) return "image/jpeg"
        if (length >= 8 && b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 &&
            b(4) == 0x0D && b(5) == 0x0A && b(6) == 0x1A && b(7) == 0x0A
        ) return "image/png"
        if (length >= 6 && b(0) == 'G'.code && b(1) == 'I'.code && b(2) == 'F'.code && b(3) == '8'.code) {
            return "image/gif"
        }
        if (length >= 12 && b(0) == 'R'.code && b(1) == 'I'.code && b(2) == 'F'.code && b(3) == 'F'.code &&
            b(8) == 'W'.code && b(9) == 'E'.code && b(10) == 'B'.code && b(11) == 'P'.code
        ) return "image/webp"
        if (length >= 12 && b(0) == 'R'.code && b(1) == 'I'.code && b(2) == 'F'.code && b(3) == 'F'.code &&
            b(8) == 'W'.code && b(9) == 'A'.code && b(10) == 'V'.code && b(11) == 'E'.code
        ) return "audio/wav"
        if (b(0) == 'B'.code && b(1) == 'M'.code) return "image/bmp"
        if (b(0) == '%'.code && b(1) == 'P'.code && b(2) == 'D'.code && b(3) == 'F'.code) return "application/pdf"
        if (b(0) == 0x50 && b(1) == 0x4B && (b(2) == 0x03 || b(2) == 0x05 || b(2) == 0x07)) return "application/zip"
        if (b(0) == 0x1F && b(1) == 0x8B) return "application/gzip"
        if (length >= 6 && b(0) == 'R'.code && b(1) == 'a'.code && b(2) == 'r'.code && b(3) == '!'.code) {
            return "application/vnd.rar"
        }
        if (length >= 6 && b(0) == 0x37 && b(1) == 0x7A && b(2) == 0xBC && b(3) == 0xAF &&
            b(4) == 0x27 && b(5) == 0x1C
        ) return "application/x-7z-compressed"
        if (b(0) == 'f'.code && b(1) == 'L'.code && b(2) == 'a'.code && b(3) == 'C'.code) return "audio/flac"
        if (b(0) == 'O'.code && b(1) == 'g'.code && b(2) == 'g'.code && b(3) == 'S'.code) return "audio/ogg"
        if ((b(0) == 'I'.code && b(1) == 'D'.code && b(2) == '3'.code) ||
            (b(0) == 0xFF && (b(1) and 0xE0) == 0xE0)
        ) return "audio/mpeg"
        if (b(0) == 0x1A && b(1) == 0x45 && b(2) == 0xDF && b(3) == 0xA3) return "video/x-matroska"
        if (length >= 12 && b(4) == 'f'.code && b(5) == 't'.code && b(6) == 'y'.code && b(7) == 'p'.code) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII).lowercase()
            return when {
                brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("hevc") -> "image/heic"
                brand.startsWith("mif1") || brand.startsWith("msf1") -> "image/heif"
                brand.startsWith("avif") || brand.startsWith("avis") -> "image/avif"
                brand.startsWith("m4a") -> "audio/mp4"
                brand.startsWith("qt") -> "video/quicktime"
                brand.startsWith("3gp") -> "video/3gpp"
                else -> "video/mp4"
            }
        }
        val textPrefix = String(bytes, 0, minOf(length, SNIFF_BYTES), Charsets.UTF_8).trimStart().lowercase()
        return when {
            textPrefix.startsWith("<!doctype html") || textPrefix.startsWith("<html") -> "text/html"
            textPrefix.startsWith("<svg") -> "image/svg+xml"
            textPrefix.startsWith("<?xml") -> "application/xml"
            else -> null
        }
    }

    fun resolveEffectiveMimeType(
        fileName: String,
        localPath: String = "",
        resolverMime: String? = null,
        storedMime: String? = null,
        sniffedMime: String? = null,
        contentDisplayName: String? = null
    ): String {
        val extCandidates = listOfNotNull(
            extractExtension(fileName),
            contentDisplayName?.let(::extractExtension),
            extractExtension(localPath)
        )
        for (ext in extCandidates) {
            mimeFromExtension(ext)?.let { return it }
        }
        normalizeMime(sniffedMime).takeIf { !isGenericMime(it) }?.let { return it }
        normalizeMime(resolverMime).takeIf { !isGenericMime(it) }?.let { return it }
        normalizeMime(storedMime).takeIf { !isGenericMime(it) }?.let { return it }
        return GENERIC_MIME
    }

    fun ensureExtension(rawName: String, effectiveMime: String): String {
        val cleanName = rawName.trim().ifBlank { "download" }
        val existingExt = extractExtension(cleanName)
        if (existingExt.isNotBlank() && mimeFromExtension(existingExt) != null) return cleanName
        val inferredExt = extensionFromMime(effectiveMime) ?: return cleanName
        return "$cleanName.$inferredExt"
    }
}
