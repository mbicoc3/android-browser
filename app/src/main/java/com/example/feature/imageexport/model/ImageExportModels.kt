package com.example.feature.imageexport.model

/**
 * Core data models for Orbit's standalone, swappable Image Convert & Resize plugin.
 * Supports free, zero-dependency conversion across JPG, PNG, WebP (lossy/lossless), and BMP.
 */
enum class ImageOutputFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val supportsQuality: Boolean
) {
    ORIGINAL("Original", "", "", false),
    JPG("JPG", "jpg", "image/jpeg", true),
    PNG("PNG", "png", "image/png", false),
    WEBP_LOSSY("WebP", "webp", "image/webp", true),
    WEBP_LOSSLESS("WebP Lossless", "webp", "image/webp", false),
    BMP("BMP", "bmp", "image/bmp", false)
}

enum class ImageResizeMode(val label: String) {
    ORIGINAL("Original size"),
    FIT_BOX("Fit box"),
    CENTER_CROP("Center crop"),
    MAX_WIDTH("Max width"),
    SCALE_PERCENT("Scale %")
}

data class ImageExportPreset(
    val id: String,
    val label: String,
    val shortSummary: String,
    val format: ImageOutputFormat,
    val quality: Int = 90,
    val resizeMode: ImageResizeMode = ImageResizeMode.ORIGINAL,
    val targetWidth: Int = 0,
    val targetHeight: Int = 0,
    val scalePercent: Int = 100
) {
    fun toConfig(): ImageExportConfig = ImageExportConfig(
        selectedPresetId = id,
        format = format,
        quality = quality.coerceIn(10, 100),
        resizeMode = resizeMode,
        targetWidth = targetWidth,
        targetHeight = targetHeight,
        scalePercent = scalePercent.coerceIn(5, 200)
    )
}

data class ImageExportConfig(
    val selectedPresetId: String = ImageExportPresets.ORIGINAL_ID,
    val format: ImageOutputFormat = ImageOutputFormat.ORIGINAL,
    val quality: Int = 90,
    val resizeMode: ImageResizeMode = ImageResizeMode.ORIGINAL,
    val targetWidth: Int = 0,
    val targetHeight: Int = 0,
    val scalePercent: Int = 100
) {
    val requiresProcessing: Boolean
        get() = format != ImageOutputFormat.ORIGINAL || resizeMode != ImageResizeMode.ORIGINAL
}

object ImageExportPresets {
    const val ORIGINAL_ID = "original"

    val builtIn: List<ImageExportPreset> = listOf(
        ImageExportPreset(
            id = ORIGINAL_ID,
            label = "Original",
            shortSummary = "Keep as-is",
            format = ImageOutputFormat.ORIGINAL,
            resizeMode = ImageResizeMode.ORIGINAL
        ),
        ImageExportPreset(
            id = "webp_hd",
            label = "WebP HD",
            shortSummary = "WebP · 82% · 1600w",
            format = ImageOutputFormat.WEBP_LOSSY,
            quality = 82,
            resizeMode = ImageResizeMode.MAX_WIDTH,
            targetWidth = 1600
        ),
        ImageExportPreset(
            id = "jpg_hd",
            label = "JPG HD",
            shortSummary = "JPG · 90% · 1920w",
            format = ImageOutputFormat.JPG,
            quality = 90,
            resizeMode = ImageResizeMode.MAX_WIDTH,
            targetWidth = 1920
        ),
        ImageExportPreset(
            id = "png_crisp",
            label = "PNG",
            shortSummary = "Lossless PNG",
            format = ImageOutputFormat.PNG,
            quality = 100,
            resizeMode = ImageResizeMode.ORIGINAL
        ),
        ImageExportPreset(
            id = "webp_lossless",
            label = "WebP 100%",
            shortSummary = "Lossless WebP",
            format = ImageOutputFormat.WEBP_LOSSLESS,
            quality = 100,
            resizeMode = ImageResizeMode.ORIGINAL
        ),
        ImageExportPreset(
            id = "fhd_1080p",
            label = "1080p",
            shortSummary = "JPG · 1920×1080",
            format = ImageOutputFormat.JPG,
            quality = 88,
            resizeMode = ImageResizeMode.FIT_BOX,
            targetWidth = 1920,
            targetHeight = 1080
        ),
        ImageExportPreset(
            id = "square_1080",
            label = "Square 1:1",
            shortSummary = "JPG · 1080×1080",
            format = ImageOutputFormat.JPG,
            quality = 88,
            resizeMode = ImageResizeMode.CENTER_CROP,
            targetWidth = 1080,
            targetHeight = 1080
        ),
        ImageExportPreset(
            id = "story_9_16",
            label = "Story 9:16",
            shortSummary = "JPG · 1080×1920",
            format = ImageOutputFormat.JPG,
            quality = 88,
            resizeMode = ImageResizeMode.CENTER_CROP,
            targetWidth = 1080,
            targetHeight = 1920
        ),
        ImageExportPreset(
            id = "half_50",
            label = "50% Size",
            shortSummary = "WebP · 50%",
            format = ImageOutputFormat.WEBP_LOSSY,
            quality = 85,
            resizeMode = ImageResizeMode.SCALE_PERCENT,
            scalePercent = 50
        ),
        ImageExportPreset(
            id = "thumb_512",
            label = "Thumb",
            shortSummary = "JPG · 512×512",
            format = ImageOutputFormat.JPG,
            quality = 82,
            resizeMode = ImageResizeMode.CENTER_CROP,
            targetWidth = 512,
            targetHeight = 512
        ),
        ImageExportPreset(
            id = "bmp_raw",
            label = "BMP",
            shortSummary = "24-bit Bitmap",
            format = ImageOutputFormat.BMP,
            quality = 100,
            resizeMode = ImageResizeMode.ORIGINAL
        )
    )
}
