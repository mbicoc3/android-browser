package com.example.feature.qrcode.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.core.common.UrlUtils
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream
import java.util.EnumMap

enum class QrPayloadKind {
    URL,
    WIFI,
    MAILTO,
    TEL,
    TEXT
}

data class QrPayload(
    val raw: String,
    val kind: QrPayloadKind,
    val displayTitle: String,
    val openableUrl: String?
)

/**
 * 100% free & open-source offline QR engine backed by ZXing core (Apache 2.0).
 * No Google Play Services, no network calls, and no broad storage permissions required.
 */
object QrCodeEngine {

    private const val QR_CACHE_DIR = "qr_share"
    private const val MAX_CACHE_AGE_MS = 24L * 60L * 60L * 1000L
    private const val MAX_DECODE_DIMENSION = 1280

    private val decodeHints: Map<DecodeHintType, Any> = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
        put(DecodeHintType.TRY_HARDER, true)
        put(DecodeHintType.CHARACTER_SET, "UTF-8")
    }

    fun classifyPayload(raw: String): QrPayload {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        return when {
            lower.startsWith("http://") || lower.startsWith("https://") -> QrPayload(
                raw = trimmed,
                kind = QrPayloadKind.URL,
                displayTitle = UrlUtils.extractHost(trimmed).ifBlank { trimmed },
                openableUrl = trimmed
            )
            lower.startsWith("wifi:") -> {
                val ssid = Regex("S:([^;]+)", RegexOption.IGNORE_CASE)
                    .find(trimmed)?.groupValues?.getOrNull(1).orEmpty()
                QrPayload(
                    raw = trimmed,
                    kind = QrPayloadKind.WIFI,
                    displayTitle = if (ssid.isNotBlank()) "Wi-Fi: $ssid" else "Wi-Fi network",
                    openableUrl = null
                )
            }
            lower.startsWith("mailto:") -> QrPayload(
                raw = trimmed,
                kind = QrPayloadKind.MAILTO,
                displayTitle = trimmed.removePrefix("mailto:").substringBefore('?'),
                openableUrl = null
            )
            lower.startsWith("tel:") -> QrPayload(
                raw = trimmed,
                kind = QrPayloadKind.TEL,
                displayTitle = trimmed.removePrefix("tel:"),
                openableUrl = null
            )
            else -> QrPayload(
                raw = trimmed,
                kind = QrPayloadKind.TEXT,
                displayTitle = trimmed.take(80),
                openableUrl = null
            )
        }
    }

    fun generateQrBitmap(
        content: String,
        sizePx: Int = 512,
        fgColor: Int = Color.BLACK,
        bgColor: Int = Color.WHITE,
        margin: Int = 2
    ): Bitmap? {
        val normalized = content.trim()
        if (normalized.isEmpty()) return null
        val targetSize = sizePx.coerceIn(128, 2048)
        return runCatching {
            val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java).apply {
                put(EncodeHintType.CHARACTER_SET, "UTF-8")
                put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M)
                put(EncodeHintType.MARGIN, margin.coerceIn(0, 8))
            }
            val matrix = QRCodeWriter().encode(
                normalized,
                BarcodeFormat.QR_CODE,
                targetSize,
                targetSize,
                hints
            )
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val rowOffset = y * width
                for (x in 0 until width) {
                    pixels[rowOffset + x] = if (matrix.get(x, y)) fgColor else bgColor
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        }.getOrNull()
    }

    fun decodeQrFromBitmap(bitmap: Bitmap): String? {
        val working = ensureReadableSoftwareBitmap(bitmap) ?: return null
        val recycleWorking = working !== bitmap
        return try {
            val width = working.width
            val height = working.height
            if (width <= 0 || height <= 0) return null
            val pixels = IntArray(width * height)
            working.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            decodeLuminanceSource(source)
        } catch (_: Exception) {
            null
        } finally {
            if (recycleWorking && !working.isRecycled) {
                working.recycle()
            }
        }
    }

    fun decodeQrFromLuminance(
        data: ByteArray,
        width: Int,
        height: Int
    ): String? {
        if (data.isEmpty() || width <= 0 || height <= 0 || data.size < width * height) {
            return null
        }
        return runCatching {
            val source = PlanarYUVLuminanceSource(
                data,
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            decodeLuminanceSource(source)
        }.getOrNull()
    }

    fun decodeQrFromUri(context: Context, uri: Uri): String? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while (bounds.outWidth / sample > MAX_DECODE_DIMENSION ||
                bounds.outHeight / sample > MAX_DECODE_DIMENSION
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            } ?: return@runCatching null
            try {
                decodeQrFromBitmap(bitmap)
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }.getOrNull()
    }

    fun writeShareableQrPng(context: Context, bitmap: Bitmap): File? {
        return runCatching {
            val dir = File(context.cacheDir, QR_CACHE_DIR).apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - MAX_CACHE_AGE_MS
            dir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) file.delete()
            }
            val outFile = File(dir, "orbit_qr_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            outFile
        }.getOrNull()
    }

    fun shareQrBitmap(context: Context, bitmap: Bitmap, caption: String): Boolean {
        val pngFile = writeShareableQrPng(context, bitmap) ?: return false
        return runCatching {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, pngFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "Share QR code").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    fun saveQrPngToGallery(
        context: Context,
        bitmap: Bitmap,
        fileName: String = "orbit_qr_${System.currentTimeMillis()}.png"
    ): Result<String> = runCatching {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.endsWith(".png", ignoreCase = true)) it else "$it.png" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Orbit Browser")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create MediaStore entry")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        error("Failed to encode QR PNG")
                    }
                } ?: error("Failed to open output stream")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (err: Exception) {
                resolver.delete(uri, null, null)
                throw err
            }
            safeName
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Orbit Browser")
                .apply { mkdirs() }
            val outFile = File(dir, safeName)
            FileOutputStream(outFile).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    error("Failed to encode QR PNG")
                }
            }
            outFile.name
        }
    }

    private fun decodeLuminanceSource(source: com.google.zxing.LuminanceSource): String? {
        val reader = MultiFormatReader().apply { setHints(decodeHints) }
        val hybrid = runCatching {
            reader.decode(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrNull()
        if (!hybrid.isNullOrBlank()) return hybrid
        reader.reset()
        return runCatching {
            reader.decode(BinaryBitmap(GlobalHistogramBinarizer(source))).text
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun ensureReadableSoftwareBitmap(source: Bitmap): Bitmap? {
        if (source.isRecycled) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        return source
    }
}
