package com.example.feature.browser.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.core.webengine.EngineFileCaptureMode
import com.example.core.webengine.EngineFileChooserRequest
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal data class FileChooserIntentPlan(
    val launchIntent: Intent,
    val fallbackIntent: Intent,
    val cameraCaptureFile: File? = null,
    val cameraCaptureUri: Uri? = null,
    val needsCameraPermissionForDirectCapture: Boolean = false,
    val directCaptureIntent: Intent? = null
)

internal object BrowserFileChooserHelper {

    private const val CAMERA_CAPTURE_DIR = "camera_captures"
    private const val STALE_CAPTURE_AGE_MS = 2L * 60L * 60L * 1000L
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun needsCameraPermission(request: EngineFileChooserRequest): Boolean {
        if (request.isDirectory) return false
        if (!request.captureEnabled) return false
        val mimeFilter = normalizeAcceptTypesToMimeFilters(request.acceptTypes)
        val wantsImage = mimeFilter.isEmpty() || mimeFilter.any { it.startsWith("image/") }
        val wantsVideo = mimeFilter.isEmpty() || mimeFilter.any { it.startsWith("video/") }
        return wantsImage || wantsVideo
    }

    fun buildIntentPlan(
        context: Context,
        request: EngineFileChooserRequest,
        hasCameraPermission: Boolean
    ): FileChooserIntentPlan {
        if (request.isDirectory) {
            val treeIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
            }
            return FileChooserIntentPlan(
                launchIntent = treeIntent,
                fallbackIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    )
                }
            )
        }

        cleanupStaleCameraCaptures(context.cacheDir)

        val mimeFilter = normalizeAcceptTypesToMimeFilters(request.acceptTypes)
        val wantsImage = mimeFilter.isEmpty() || mimeFilter.any { it.startsWith("image/") }
        val wantsVideo = mimeFilter.isEmpty() || mimeFilter.any { it.startsWith("video/") }
        val wantsAudio = mimeFilter.any { it.startsWith("audio/") }
        val baseMime = resolvePrimaryMimeType(mimeFilter)

        val getContentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            type = baseMime
            if (mimeFilter.size > 1 && baseMime == "*/*") {
                putExtra(Intent.EXTRA_MIME_TYPES, mimeFilter.toTypedArray())
            }
            if (request.allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }

        val openDocumentIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // Keep DocumentsUI unfiltered on mixed/strict accept sets so mislabeled OEM files remain selectable.
            type = if (mimeFilter.size == 1) mimeFilter.first() else baseMime
            if (mimeFilter.size > 1 && baseMime == "*/*") {
                putExtra(Intent.EXTRA_MIME_TYPES, mimeFilter.toTypedArray())
            }
            if (request.allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }

        val wildcardFallback = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            type = "*/*"
            if (request.allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }

        var captureFile: File? = null
        var captureUri: Uri? = null
        val initialIntents = mutableListOf<Intent>()

        if (wantsImage && hasCameraPermission) {
            val photoTarget = createCameraOutputTarget(context, prefix = "photo_", extension = ".jpg")
            if (photoTarget != null) {
                val cameraIntent = buildImageCaptureIntent(photoTarget.second, request.captureMode)
                if (canResolveIntent(context, cameraIntent)) {
                    captureFile = photoTarget.first
                    captureUri = photoTarget.second
                    initialIntents.add(cameraIntent)
                } else {
                    runCatching { photoTarget.first.delete() }
                }
            }
        }

        if (wantsVideo && (mimeFilter.any { it.startsWith("video/") } || request.captureEnabled) && hasCameraPermission) {
            val videoIntent = buildVideoCaptureIntent(request.captureMode)
            if (canResolveIntent(context, videoIntent)) {
                initialIntents.add(videoIntent)
            }
        }

        if (wantsAudio) {
            val audioIntent = Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION)
            if (canResolveIntent(context, audioIntent)) {
                initialIntents.add(audioIntent)
            }
        }

        val directCaptureWanted = request.captureEnabled && (wantsImage || wantsVideo)
        if (directCaptureWanted && !hasCameraPermission) {
            val chooser = buildChooserIntent(
                primary = getContentIntent,
                extraIntents = (initialIntents + openDocumentIntent).filter { it !== getContentIntent }
            )
            return FileChooserIntentPlan(
                launchIntent = chooser,
                fallbackIntent = wildcardFallback,
                cameraCaptureFile = captureFile,
                cameraCaptureUri = captureUri,
                needsCameraPermissionForDirectCapture = true
            )
        }

        if (request.captureEnabled && !request.allowMultiple && initialIntents.isNotEmpty()) {
            val direct = initialIntents.first()
            val chooserWithFiles = buildChooserIntent(
                primary = getContentIntent,
                extraIntents = initialIntents + openDocumentIntent
            )
            return FileChooserIntentPlan(
                launchIntent = chooserWithFiles,
                fallbackIntent = wildcardFallback,
                cameraCaptureFile = captureFile,
                cameraCaptureUri = captureUri,
                directCaptureIntent = direct
            )
        }

        if (canResolveIntent(context, openDocumentIntent) && baseMime != "*/*") {
            initialIntents.add(openDocumentIntent)
        }

        val primaryPicker = if (canResolveIntent(context, getContentIntent)) getContentIntent else openDocumentIntent
        val extras = if (primaryPicker === openDocumentIntent) {
            initialIntents.filter { it !== openDocumentIntent }
        } else {
            initialIntents
        }

        return FileChooserIntentPlan(
            launchIntent = buildChooserIntent(primary = primaryPicker, extraIntents = extras),
            fallbackIntent = wildcardFallback,
            cameraCaptureFile = captureFile,
            cameraCaptureUri = captureUri
        )
    }

    fun extractPickedUris(
        data: Intent?,
        cameraCaptureFile: File?,
        cameraCaptureUri: Uri?
    ): Array<Uri>? {
        val uris = LinkedHashSet<Uri>()
        if (data != null) {
            val clip = data.clipData
            if (clip != null && clip.itemCount > 0) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            }
            data.data?.let { uris.add(it) }
        }
        if (uris.isEmpty() && cameraCaptureFile != null && cameraCaptureUri != null) {
            if (cameraCaptureFile.isFile && cameraCaptureFile.length() > 0L) {
                uris.add(cameraCaptureUri)
            }
        }
        if (uris.isEmpty() || (cameraCaptureUri != null && cameraCaptureUri !in uris)) {
            deleteCaptureFile(cameraCaptureFile)
        }
        return uris.takeIf { it.isNotEmpty() }?.toTypedArray()
    }

    fun deleteCaptureFile(file: File?) {
        if (file == null) return
        runCatching {
            if (file.exists()) file.delete()
        }
    }

    fun deleteCaptureFileAsync(file: File?) {
        if (file == null) return
        cleanupScope.launch {
            deleteCaptureFile(file)
        }
    }

    internal fun resolvePrimaryMimeType(mimeFilter: List<String>): String {
        if (mimeFilter.isEmpty()) return "*/*"
        if (mimeFilter.size == 1) return mimeFilter.first()
        return when {
            mimeFilter.all { it.startsWith("image/") } -> "image/*"
            mimeFilter.all { it.startsWith("video/") } -> "video/*"
            mimeFilter.all { it.startsWith("audio/") } -> "audio/*"
            else -> "*/*"
        }
    }

    private fun buildImageCaptureIntent(outputUri: Uri, captureMode: EngineFileCaptureMode): Intent {
        return Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, outputUri)
            clipData = ClipData.newRawUri("photo", outputUri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            applyCameraFacingHints(this, captureMode)
        }
    }

    private fun buildVideoCaptureIntent(captureMode: EngineFileCaptureMode): Intent {
        return Intent(MediaStore.ACTION_VIDEO_CAPTURE).apply {
            applyCameraFacingHints(this, captureMode)
        }
    }

    private fun applyCameraFacingHints(intent: Intent, captureMode: EngineFileCaptureMode) {
        when (captureMode) {
            EngineFileCaptureMode.USER -> {
                intent.putExtra("android.intent.extras.CAMERA_FACING", 1)
                intent.putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                intent.putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
            }
            EngineFileCaptureMode.ENVIRONMENT -> {
                intent.putExtra("android.intent.extras.CAMERA_FACING", 0)
                intent.putExtra("android.intent.extras.LENS_FACING_BACK", 1)
                intent.putExtra("android.intent.extra.USE_FRONT_CAMERA", false)
            }
            else -> Unit
        }
    }

    private fun buildChooserIntent(primary: Intent, extraIntents: List<Intent>): Intent {
        return Intent.createChooser(primary, null).apply {
            if (extraIntents.isNotEmpty()) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toTypedArray())
            }
            val captureClip = extraIntents.firstNotNullOfOrNull { it.clipData } ?: primary.clipData
            if (captureClip != null) {
                clipData = captureClip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
    }

    private fun createCameraOutputTarget(
        context: Context,
        prefix: String,
        extension: String
    ): Pair<File, Uri>? {
        return runCatching {
            val dir = File(context.cacheDir, CAMERA_CAPTURE_DIR)
            if (!dir.exists() && !dir.mkdirs()) return null
            val target = File(dir, "$prefix${UUID.randomUUID()}$extension")
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, target)
            target to uri
        }.getOrNull()
    }

    private fun canResolveIntent(context: Context, intent: Intent): Boolean {
        return runCatching {
            intent.resolveActivity(context.packageManager) != null
        }.getOrDefault(false)
    }

    private fun cleanupStaleCameraCaptures(cacheDir: File) {
        val dir = File(cacheDir, CAMERA_CAPTURE_DIR)
        if (!dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - STALE_CAPTURE_AGE_MS
        dir.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                runCatching { child.delete() }
            }
        }
    }
}

internal fun normalizeAcceptTypesToMimeFilters(acceptTypes: List<String>): List<String> {
    if (acceptTypes.isEmpty()) return emptyList()
    val mimeMap = MimeTypeMap.getSingleton()
    return acceptTypes
        .flatMap { it.split(',') }
        .map { it.trim().lowercase() }
        .mapNotNull { token ->
            when {
                token.isBlank() || token == "*/*" -> null
                token.contains('/') -> token
                token.startsWith('.') && token.length > 1 -> {
                    val ext = token.removePrefix(".")
                    val mapped = mimeMap.getMimeTypeFromExtension(ext)
                    if (mapped == "text/comma-separated-values") "text/csv" else mapped ?: when (ext) {
                        "jpg", "jpeg", "jfif" -> "image/jpeg"
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "gif" -> "image/gif"
                        "bmp" -> "image/bmp"
                        "svg" -> "image/svg+xml"
                        "heic" -> "image/heic"
                        "heif" -> "image/heif"
                        "avif" -> "image/avif"
                        "pdf" -> "application/pdf"
                        "doc" -> "application/msword"
                        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                        "xls" -> "application/vnd.ms-excel"
                        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        "ppt" -> "application/vnd.ms-powerpoint"
                        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                        "csv" -> "text/csv"
                        "txt", "log" -> "text/plain"
                        "md" -> "text/markdown"
                        "json" -> "application/json"
                        "xml" -> "application/xml"
                        "zip" -> "application/zip"
                        "rar" -> "application/vnd.rar"
                        "7z" -> "application/x-7z-compressed"
                        "tar" -> "application/x-tar"
                        "gz" -> "application/gzip"
                        "apk" -> "application/vnd.android.package-archive"
                        "mp3" -> "audio/mpeg"
                        "m4a" -> "audio/mp4"
                        "aac" -> "audio/aac"
                        "ogg" -> "audio/ogg"
                        "wav" -> "audio/wav"
                        "flac" -> "audio/flac"
                        "mp4" -> "video/mp4"
                        "webm" -> "video/webm"
                        "mkv" -> "video/x-matroska"
                        "mov" -> "video/quicktime"
                        "avi" -> "video/x-msvideo"
                        else -> null
                    }
                }
                else -> null
            }
        }
        .distinct()
}
