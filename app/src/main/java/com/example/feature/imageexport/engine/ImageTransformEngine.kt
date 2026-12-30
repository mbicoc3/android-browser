package com.example.feature.imageexport.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import com.example.feature.imageexport.model.ImageExportConfig
import com.example.feature.imageexport.model.ImageOutputFormat
import com.example.feature.imageexport.model.ImageResizeMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin + Android Bitmap conversion & resize engine (0 paid/external dependencies).
 * Supports JPG, PNG, WebP (lossy/lossless), and a built-in 24-bit uncompressed BMP encoder.
 */
object ImageTransformEngine {

    const val MAX_DIMENSION_PX = 4096
    private const val MAX_DECODE_DIMENSION_PX = 4096
    private val KNOWN_STRIPPABLE_EXTENSIONS = setOf(
        "jpg", "jpeg", "jpe", "jfif", "png", "webp", "gif", "bmp",
        "avif", "heic", "heif", "tif", "tiff", "bin", "tmp", "part", "download"
    )

    data class OutputDimensions(val width: Int, val height: Int)

    data class CropBox(val left: Int, val top: Int, val width: Int, val height: Int)

    fun computeTargetDimensions(
        srcWidth: Int,
        srcHeight: Int,
        config: ImageExportConfig
    ): OutputDimensions {
        val safeSrcW = srcWidth.coerceAtLeast(1)
        val safeSrcH = srcHeight.coerceAtLeast(1)
        val targetW = config.targetWidth.coerceIn(0, MAX_DIMENSION_PX)
        val targetH = config.targetHeight.coerceIn(0, MAX_DIMENSION_PX)

        return when (config.resizeMode) {
            ImageResizeMode.ORIGINAL -> OutputDimensions(safeSrcW, safeSrcH)
            ImageResizeMode.SCALE_PERCENT -> {
                val factor = config.scalePercent.coerceIn(5, 200) / 100f
                OutputDimensions(
                    width = (safeSrcW * factor).roundToInt().coerceIn(1, MAX_DIMENSION_PX),
                    height = (safeSrcH * factor).roundToInt().coerceIn(1, MAX_DIMENSION_PX)
                )
            }
            ImageResizeMode.MAX_WIDTH -> {
                if (targetW <= 0 || safeSrcW <= targetW) {
                    OutputDimensions(safeSrcW, safeSrcH)
                } else {
                    val ratio = targetW.toFloat() / safeSrcW.toFloat()
                    OutputDimensions(
                        width = targetW,
                        height = (safeSrcH * ratio).roundToInt().coerceIn(1, MAX_DIMENSION_PX)
                    )
                }
            }
            ImageResizeMode.FIT_BOX -> {
                if (targetW <= 0 && targetH <= 0) return OutputDimensions(safeSrcW, safeSrcH)
                val boxW = if (targetW > 0) targetW else MAX_DIMENSION_PX
                val boxH = if (targetH > 0) targetH else MAX_DIMENSION_PX
                val scale = min(boxW.toFloat() / safeSrcW.toFloat(), boxH.toFloat() / safeSrcH.toFloat())
                    .coerceAtMost(1f)
                OutputDimensions(
                    width = (safeSrcW * scale).roundToInt().coerceIn(1, MAX_DIMENSION_PX),
                    height = (safeSrcH * scale).roundToInt().coerceIn(1, MAX_DIMENSION_PX)
                )
            }
            ImageResizeMode.CENTER_CROP -> {
                val outW = if (targetW > 0) targetW else safeSrcW
                val outH = if (targetH > 0) targetH else safeSrcH
                OutputDimensions(
                    width = outW.coerceIn(1, MAX_DIMENSION_PX),
                    height = outH.coerceIn(1, MAX_DIMENSION_PX)
                )
            }
        }
    }

    fun computeCenterCropBox(
        srcWidth: Int,
        srcHeight: Int,
        outWidth: Int,
        outHeight: Int
    ): CropBox {
        val safeSrcW = srcWidth.coerceAtLeast(1)
        val safeSrcH = srcHeight.coerceAtLeast(1)
        val targetAspect = outWidth.toFloat() / outHeight.coerceAtLeast(1).toFloat()
        val srcAspect = safeSrcW.toFloat() / safeSrcH.toFloat()

        return if (srcAspect > targetAspect) {
            val cropW = (safeSrcH * targetAspect).roundToInt().coerceIn(1, safeSrcW)
            CropBox(left = (safeSrcW - cropW) / 2, top = 0, width = cropW, height = safeSrcH)
        } else {
            val cropH = (safeSrcW / targetAspect).roundToInt().coerceIn(1, safeSrcH)
            CropBox(left = 0, top = (safeSrcH - cropH) / 2, width = safeSrcW, height = cropH)
        }
    }

    fun resolveOutputExtension(
        sourceMimeType: String?,
        format: ImageOutputFormat,
        willReencode: Boolean = false
    ): String {
        if (format != ImageOutputFormat.ORIGINAL) return format.extension
        if (willReencode) return mapMimeToFormat(sourceMimeType).extension
        val lower = sourceMimeType.orEmpty().lowercase()
        return when {
            lower.contains("png") -> "png"
            lower.contains("webp") -> "webp"
            lower.contains("gif") -> "gif"
            lower.contains("bmp") -> "bmp"
            lower.contains("avif") -> "avif"
            else -> "jpg"
        }
    }

    fun resolveOutputMimeType(
        sourceMimeType: String?,
        format: ImageOutputFormat,
        willReencode: Boolean = false
    ): String {
        if (format != ImageOutputFormat.ORIGINAL) return format.mimeType
        if (willReencode) return mapMimeToFormat(sourceMimeType).mimeType
        return sourceMimeType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("image/") }
            ?: "image/jpeg"
    }

    fun stripKnownImageExtension(fileName: String): String {
        val trimmed = fileName.trim()
        val dot = trimmed.lastIndexOf('.')
        if (dot <= 0 || dot >= trimmed.length - 1) return trimmed
        val ext = trimmed.substring(dot + 1).lowercase()
        return if (ext in KNOWN_STRIPPABLE_EXTENSIONS) trimmed.substring(0, dot) else trimmed
    }

    fun buildOutputFileName(
        baseFileName: String,
        sourceMimeType: String?,
        format: ImageOutputFormat,
        willReencode: Boolean = false
    ): String {
        val trimmed = baseFileName.trim().ifBlank { "orbit_image_${System.currentTimeMillis()}" }
        val ext = resolveOutputExtension(sourceMimeType, format, willReencode)
        val stem = stripKnownImageExtension(trimmed).ifBlank { "orbit_image_${System.currentTimeMillis()}" }
        return if (ext.isBlank()) trimmed else "$stem.$ext"
    }

    /**
     * Sniffs the real MIME type from encoded image bytes via magic bytes first,
     * falling back to BitmapFactory bounds sniffing without allocating a full bitmap.
     */
    fun sniffImageMimeType(sourceBytes: ByteArray): String? {
        if (sourceBytes.isEmpty()) return null
        if (sourceBytes.size >= 8 &&
            sourceBytes[0] == 0x89.toByte() && sourceBytes[1] == 0x50.toByte() &&
            sourceBytes[2] == 0x4E.toByte() && sourceBytes[3] == 0x47.toByte()
        ) return "image/png"
        if (sourceBytes.size >= 3 &&
            sourceBytes[0] == 0xFF.toByte() && sourceBytes[1] == 0xD8.toByte() &&
            sourceBytes[2] == 0xFF.toByte()
        ) return "image/jpeg"
        if (sourceBytes.size >= 12 &&
            sourceBytes[0] == 'R'.code.toByte() && sourceBytes[1] == 'I'.code.toByte() &&
            sourceBytes[2] == 'F'.code.toByte() && sourceBytes[3] == 'F'.code.toByte() &&
            sourceBytes[8] == 'W'.code.toByte() && sourceBytes[9] == 'E'.code.toByte() &&
            sourceBytes[10] == 'B'.code.toByte() && sourceBytes[11] == 'P'.code.toByte()
        ) return "image/webp"
        if (sourceBytes.size >= 6 &&
            sourceBytes[0] == 'G'.code.toByte() && sourceBytes[1] == 'I'.code.toByte() &&
            sourceBytes[2] == 'F'.code.toByte()
        ) return "image/gif"
        if (sourceBytes.size >= 2 &&
            sourceBytes[0] == 'B'.code.toByte() && sourceBytes[1] == 'M'.code.toByte()
        ) return "image/bmp"

        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, opts)
        return opts.outMimeType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("image/") }
    }

    fun transformAndEncode(
        sourceBytes: ByteArray,
        sourceMimeType: String?,
        config: ImageExportConfig,
        outputFile: File
    ): Triple<Int, Int, Long> {
        require(sourceBytes.isNotEmpty()) { "Image data is empty" }
        outputFile.parentFile?.mkdirs()

        // Bounds pass to guard against extreme-megapixel OOMs
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, boundsOpts)
        require(boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
            "Unsupported or corrupted image format"
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, MAX_DECODE_DIMENSION_PX)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawDecoded = BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, decodeOpts)
            ?: error("Could not decode image")
        val decoded = applyExifOrientation(sourceBytes, rawDecoded)
        val sniffedMime = sniffImageMimeType(sourceBytes)
            ?: boundsOpts.outMimeType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("image/") }
            ?: sourceMimeType

        var workingBitmap: Bitmap = decoded
        try {
            val outDims = computeTargetDimensions(decoded.width, decoded.height, config)
            if (config.resizeMode == ImageResizeMode.CENTER_CROP) {
                val box = computeCenterCropBox(decoded.width, decoded.height, outDims.width, outDims.height)
                val outBmp = Bitmap.createBitmap(outDims.width, outDims.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(outBmp)
                val srcRect = Rect(box.left, box.top, box.left + box.width, box.top + box.height)
                val dstRect = Rect(0, 0, outDims.width, outDims.height)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(decoded, srcRect, dstRect, paint)
                workingBitmap = outBmp
            } else if (outDims.width != decoded.width || outDims.height != decoded.height) {
                workingBitmap = Bitmap.createScaledBitmap(decoded, outDims.width, outDims.height, true)
            }

            val effectiveFormat = if (config.format == ImageOutputFormat.ORIGINAL) {
                mapMimeToFormat(sniffedMime)
            } else {
                config.format
            }

            val quality = config.quality.coerceIn(10, 100)
            // Flatten alpha onto white when exporting opaque formats (JPG / BMP)
            val bitmapForEncode = if (
                (effectiveFormat == ImageOutputFormat.JPG || effectiveFormat == ImageOutputFormat.BMP) &&
                workingBitmap.hasAlpha()
            ) {
                flattenAlphaOnWhite(workingBitmap)
            } else {
                workingBitmap
            }

            try {
                FileOutputStream(outputFile).use { out ->
                    when (effectiveFormat) {
                        ImageOutputFormat.JPG -> {
                            check(bitmapForEncode.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                                "JPEG encoding failed"
                            }
                        }
                        ImageOutputFormat.PNG -> {
                            check(bitmapForEncode.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                                "PNG encoding failed"
                            }
                        }
                        ImageOutputFormat.WEBP_LOSSY -> {
                            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                Bitmap.CompressFormat.WEBP_LOSSY
                            } else {
                                @Suppress("DEPRECATION")
                                Bitmap.CompressFormat.WEBP
                            }
                            check(bitmapForEncode.compress(fmt, quality, out)) {
                                "WebP encoding failed"
                            }
                        }
                        ImageOutputFormat.WEBP_LOSSLESS -> {
                            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                Bitmap.CompressFormat.WEBP_LOSSLESS
                            } else {
                                @Suppress("DEPRECATION")
                                Bitmap.CompressFormat.WEBP
                            }
                            check(bitmapForEncode.compress(fmt, 100, out)) {
                                "WebP encoding failed"
                            }
                        }
                        ImageOutputFormat.BMP -> {
                            out.write(encodeBmp24(bitmapForEncode))
                        }
                        ImageOutputFormat.ORIGINAL -> {
                            check(bitmapForEncode.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                                "Image encoding failed"
                            }
                        }
                    }
                }
            } finally {
                if (bitmapForEncode !== workingBitmap && bitmapForEncode !== decoded) {
                    bitmapForEncode.recycle()
                }
            }

            return Triple(workingBitmap.width, workingBitmap.height, outputFile.length())
        } finally {
            if (workingBitmap !== decoded) {
                runCatching { workingBitmap.recycle() }
            }
            runCatching { decoded.recycle() }
        }
    }

    /**
     * Encodes an ARGB bitmap as a standard 24-bit uncompressed Windows BMP (BGR bottom-up rows).
     */
    internal fun encodeBmp24(bitmap: Bitmap): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val rowStride = ((width * 3 + 3) / 4) * 4
        val pixelArraySize = rowStride * height
        val fileSize = 54 + pixelArraySize

        val header = ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('B'.code.toByte())
            put('M'.code.toByte())
            putInt(fileSize)
            putShort(0)
            putShort(0)
            putInt(54) // pixel data offset
            putInt(40) // BITMAPINFOHEADER size
            putInt(width)
            putInt(height) // positive = bottom-up
            putShort(1) // color planes
            putShort(24) // bits per pixel
            putInt(0) // BI_RGB uncompressed
            putInt(pixelArraySize)
            putInt(2835) // ~72 DPI X
            putInt(2835) // ~72 DPI Y
            putInt(0)
            putInt(0)
        }.array()

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val out = ByteArrayOutputStream(fileSize)
        out.write(header)
        val rowBuf = ByteArray(rowStride)
        for (y in height - 1 downTo 0) {
            val rowOffset = y * width
            var idx = 0
            for (x in 0 until width) {
                val c = pixels[rowOffset + x]
                rowBuf[idx++] = Color.blue(c).toByte()
                rowBuf[idx++] = Color.green(c).toByte()
                rowBuf[idx++] = Color.red(c).toByte()
            }
            while (idx < rowStride) {
                rowBuf[idx++] = 0
            }
            out.write(rowBuf)
        }
        return out.toByteArray()
    }

    private fun flattenAlphaOnWhite(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        return out
    }

    private fun computeInSampleSize(srcW: Int, srcH: Int, maxDim: Int): Int {
        var sample = 1
        val largest = max(srcW, srcH)
        while ((largest / sample) > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    private fun applyExifOrientation(sourceBytes: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(sourceBytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                bitmap.recycle()
            }
            rotated
        }.getOrDefault(bitmap)
    }

    private fun mapMimeToFormat(mime: String?): ImageOutputFormat {
        val lower = mime.orEmpty().lowercase()
        return when {
            lower.contains("png") -> ImageOutputFormat.PNG
            lower.contains("webp") -> ImageOutputFormat.WEBP_LOSSY
            lower.contains("bmp") -> ImageOutputFormat.BMP
            else -> ImageOutputFormat.JPG
        }
    }
}
