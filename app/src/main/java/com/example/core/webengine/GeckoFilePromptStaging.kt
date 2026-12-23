package com.example.core.webengine

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Stages `content://` URIs returned from Android's file/photo pickers into app-private local cache
 * files (`file://`) before passing them to GeckoView's `FilePrompt.confirm(context, uris)`.
 *
 * This guarantees GeckoView's content process always receives seekable, properly named files with
 * accurate byte sizes and MIME extensions—fixing empty/broken local image previews (e.g., `blob:`
 * or `FileReader` previews) caused by transient Activity URI grants or OEM gallery providers.
 */
internal object GeckoFilePromptStaging {

    private const val STAGING_DIR_NAME = "upload_staging"
    private const val MAX_STAGED_FILE_BYTES = 128L * 1024L * 1024L
    private const val STALE_STAGE_AGE_MS = 2L * 60L * 60L * 1000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val stagingExecutor: ExecutorService by lazy {
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "orbit-file-prompt-stage").apply { isDaemon = true }
        }
    }

    fun stageAsync(
        context: Context,
        uris: Array<Uri>,
        onComplete: (Array<Uri>) -> Unit
    ) {
        val appContext = context.applicationContext
        stagingExecutor.execute {
            val staged = runCatching {
                pruneExpiredStages(appContext)
                uris.map { uri -> stageSingleUri(appContext, uri) }.toTypedArray()
            }.getOrElse { uris }
            mainHandler.post { onComplete(staged) }
        }
    }

    internal fun stageSingleUri(context: Context, uri: Uri): Uri {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            return uri
        }
        if (!uri.scheme.equals("content", ignoreCase = true)) {
            return uri
        }
        if (runCatching { DocumentsContract.isTreeUri(uri) }.getOrDefault(false)) {
            return uri
        }

        val resolver = context.contentResolver
        val metadata = queryOpenableMetadata(resolver, uri)
        if (metadata.sizeBytes in 1L..Long.MAX_VALUE && metadata.sizeBytes > MAX_STAGED_FILE_BYTES) {
            return uri
        }

        val fileName = resolveSafeFileName(resolver, uri, metadata.displayName)
        val stageBucket = File(File(context.cacheDir, STAGING_DIR_NAME), UUID.randomUUID().toString())
        if (!stageBucket.mkdirs() && !stageBucket.isDirectory) {
            return uri
        }
        val targetFile = File(stageBucket, fileName)

        val copied = openInputStreamWithFallback(resolver, uri)?.use { input ->
            copyBounded(input, targetFile, MAX_STAGED_FILE_BYTES)
        } ?: false

        if (copied && targetFile.isFile) {
            return Uri.fromFile(targetFile)
        }
        runCatching {
            targetFile.delete()
            stageBucket.delete()
        }
        return uri
    }

    internal data class OpenableMetadata(
        val displayName: String? = null,
        val sizeBytes: Long = -1L
    )

    private fun queryOpenableMetadata(resolver: ContentResolver, uri: Uri): OpenableMetadata {
        return runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use OpenableMetadata()
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                OpenableMetadata(displayName = name, sizeBytes = size)
            } ?: OpenableMetadata()
        }.getOrDefault(OpenableMetadata())
    }

    private fun openInputStreamWithFallback(resolver: ContentResolver, uri: Uri): InputStream? {
        runCatching { resolver.openInputStream(uri) }.getOrNull()?.let { return it }
        return runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.createInputStream()
        }.getOrNull()
    }

    private fun copyBounded(input: InputStream, targetFile: File, maxBytes: Long): Boolean {
        return runCatching {
            FileOutputStream(targetFile).use { output ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (read > 0) {
                        total += read
                        if (total > maxBytes) {
                            return false
                        }
                        output.write(buffer, 0, read)
                    }
                }
                output.flush()
                true
            }
        }.getOrDefault(false)
    }

    internal fun resolveSafeFileName(
        resolver: ContentResolver,
        uri: Uri,
        rawDisplayName: String?
    ): String {
        val base = rawDisplayName
            ?.trim()
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.replace(Regex("[^\\p{L}\\p{M}\\p{N}._-]"), "_")
            ?.trim('_', '.')
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
            ?: "upload_${System.currentTimeMillis()}"

        if (base.contains('.') && base.substringAfterLast('.').length in 1..8) {
            return base
        }

        val mime = runCatching { resolver.getType(uri) }.getOrNull()?.lowercase()
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            ?: when (mime) {
                "image/webp" -> "webp"
                "image/avif" -> "avif"
                "image/heic" -> "heic"
                "image/svg+xml" -> "svg"
                "application/pdf" -> "pdf"
                "text/csv", "text/comma-separated-values" -> "csv"
                "application/json" -> "json"
                "text/markdown" -> "md"
                "text/plain" -> "txt"
                "application/zip", "application/x-zip-compressed" -> "zip"
                "application/msword" -> "doc"
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
                "application/vnd.ms-excel" -> "xls"
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
                "application/vnd.ms-powerpoint" -> "ppt"
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
                "audio/mpeg" -> "mp3"
                "audio/mp4", "audio/x-m4a" -> "m4a"
                "audio/ogg" -> "ogg"
                "audio/wav" -> "wav"
                "video/mp4" -> "mp4"
                "video/webm" -> "webm"
                "video/quicktime" -> "mov"
                else -> null
            }
        return if (!ext.isNullOrBlank()) "$base.$ext" else base
    }

    private fun pruneExpiredStages(context: Context) {
        val dir = File(context.cacheDir, STAGING_DIR_NAME)
        if (!dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - STALE_STAGE_AGE_MS
        dir.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                child.deleteRecursively()
            }
        }
    }
}
