package com.example.feature.imageexport

import android.content.Context
import android.util.Base64
import com.example.feature.imageexport.engine.ImageTransformEngine
import com.example.feature.imageexport.model.ImageExportPreset
import com.example.feature.imageexport.model.ImageExportPresets
import com.example.feature.imageexport.model.ImageOutputFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Default plug-in implementation of [ImageExportFeature].
 * Decodes source images (HTTP/HTTPS, pre-staged local file, or data URI), applies preset/custom
 * format conversion and resizing in memory, and writes a staged output file ready for Orbit Downloads.
 */
class DefaultImageExportPlugin(
    private val appContext: Context,
    private val okHttpClient: OkHttpClient
) : ImageExportFeature {

    override val presets: List<ImageExportPreset> = ImageExportPresets.builtIn

    private val stagingDir: File
        get() = File(appContext.cacheDir, "download_staging").apply { mkdirs() }

    override fun isImageDownload(url: String, mimeType: String?): Boolean {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (mime.startsWith("image/") && !mime.contains("svg")) return true
        val lowerUrl = url.lowercase()
        if (lowerUrl.startsWith("data:image/") && !lowerUrl.startsWith("data:image/svg")) return true
        val pathOnly = lowerUrl.substringBefore('#').substringBefore('?')
        return IMAGE_EXTENSIONS.any { pathOnly.endsWith(".$it") } ||
            (lowerUrl.contains("pbs.twimg.com/media/") && !lowerUrl.contains(".mp4"))
    }

    override fun suggestedOutputFileName(
        baseFileName: String,
        sourceMimeType: String?,
        format: ImageOutputFormat
    ): String = ImageTransformEngine.buildOutputFileName(baseFileName, sourceMimeType, format)

    override suspend fun exportImage(request: ImageExportRequest): Result<ImageExportResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (rawBytes, detectedMime) = loadSourceBytes(request)
                val sniffedMime = ImageTransformEngine.sniffImageMimeType(rawBytes)
                val effectiveMime = sniffedMime
                    ?: detectedMime?.substringBefore(';')?.trim()?.takeIf { it.startsWith("image/") }
                    ?: request.sourceMimeType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("image/") }
                val willReencode = request.config.requiresProcessing
                val outName = ImageTransformEngine.buildOutputFileName(
                    baseFileName = request.suggestedFileName,
                    sourceMimeType = effectiveMime,
                    format = request.config.format,
                    willReencode = willReencode
                )
                val outExt = ImageTransformEngine.resolveOutputExtension(
                    sourceMimeType = effectiveMime,
                    format = request.config.format,
                    willReencode = willReencode
                )
                val outMime = ImageTransformEngine.resolveOutputMimeType(
                    sourceMimeType = effectiveMime,
                    format = request.config.format,
                    willReencode = willReencode
                )
                val stagedOut = File(stagingDir, "img_export_${UUID.randomUUID().toString().take(8)}.$outExt")

                try {
                    val (w, h, size) = ImageTransformEngine.transformAndEncode(
                        sourceBytes = rawBytes,
                        sourceMimeType = effectiveMime,
                        config = request.config,
                        outputFile = stagedOut
                    )
                    ImageExportResult(
                        stagedFile = stagedOut,
                        outputFileName = outName,
                        mimeType = outMime,
                        width = w,
                        height = h,
                        sizeBytes = size
                    )
                } catch (t: Throwable) {
                    runCatching { stagedOut.delete() }
                    throw t
                }
            }
        }

    private fun loadSourceBytes(request: ImageExportRequest): Pair<ByteArray, String?> {
        // 1. Pre-staged local file (e.g. blob/data URI already saved)
        val stagedPath = request.stagedFilePath?.trim()
        if (!stagedPath.isNullOrBlank()) {
            val file = File(stagedPath)
            if (file.exists() && file.length() in 1L..MAX_SOURCE_BYTES) {
                return file.readBytes() to request.sourceMimeType
            }
        }

        // 2. Data URI (`data:image/png;base64,...` or percent-encoded)
        if (request.sourceUrl.startsWith("data:", ignoreCase = true)) {
            val comma = request.sourceUrl.indexOf(',')
            require(comma > 0) { "Invalid data image URI" }
            val header = request.sourceUrl.substring(5, comma)
            val parts = header.split(';')
            val mime = parts.firstOrNull()?.trim()?.takeIf { it.contains('/') } ?: "image/png"
            val isBase64 = parts.any { it.equals("base64", ignoreCase = true) }
            val data = request.sourceUrl.substring(comma + 1)
            val bytes = if (isBase64) {
                Base64.decode(data, Base64.DEFAULT)
            } else {
                URLDecoder.decode(data, StandardCharsets.UTF_8.name()).toByteArray(StandardCharsets.ISO_8859_1)
            }
            require(bytes.size <= MAX_SOURCE_BYTES) { "Image exceeds 25 MB limit" }
            return bytes to mime
        }

        // Reject expired staged/blob URLs before calling OkHttp
        val lowerUrl = request.sourceUrl.lowercase()
        if (lowerUrl.startsWith("orbit-staged://") || lowerUrl.startsWith("blob:")) {
            error("Captured image data expired; please tap download again")
        }

        // 3. Remote HTTP/HTTPS image
        val req = Request.Builder().url(request.sourceUrl).apply {
            request.requestHeaders.forEach { (k, v) ->
                if (v.isNotBlank()) header(k, v)
            }
            header("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8")
        }.build()

        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} fetching image")
            val body = resp.body ?: error("Empty image response")
            val len = body.contentLength()
            require(len <= MAX_SOURCE_BYTES) { "Image exceeds 25 MB limit" }
            val mime = body.contentType()?.let { "${it.type}/${it.subtype}" }
            val source = body.source()
            source.request(MAX_SOURCE_BYTES + 1)
            val buffered = source.buffer
            require(buffered.size <= MAX_SOURCE_BYTES) { "Image exceeds 25 MB limit" }
            return buffered.readByteArray() to mime
        }
    }

    companion object {
        private const val MAX_SOURCE_BYTES = 25L * 1024L * 1024L
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif")
    }
}
