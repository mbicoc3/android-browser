package com.example.feature.imageexport

import com.example.feature.imageexport.model.ImageExportConfig
import com.example.feature.imageexport.model.ImageExportPreset
import com.example.feature.imageexport.model.ImageOutputFormat
import java.io.File

data class ImageExportRequest(
    val sourceUrl: String,
    val suggestedFileName: String,
    val sourceMimeType: String? = null,
    val stagedFilePath: String? = null,
    val requestHeaders: Map<String, String> = emptyMap(),
    val isPrivateTab: Boolean = false,
    val config: ImageExportConfig
)

data class ImageExportResult(
    val stagedFile: File,
    val outputFileName: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long
)

/**
 * Standalone contract isolating image conversion & resizing from the rest of Orbit Browser.
 * Removing or replacing this plugin only requires clearing the registration in [ImageExportRegistry].
 */
interface ImageExportFeature {
    val isEnabled: Boolean get() = true
    val presets: List<ImageExportPreset>

    fun isImageDownload(url: String, mimeType: String?): Boolean

    fun suggestedOutputFileName(
        baseFileName: String,
        sourceMimeType: String?,
        format: ImageOutputFormat
    ): String

    suspend fun exportImage(request: ImageExportRequest): Result<ImageExportResult>
}

object ImageExportRegistry {
    @Volatile
    private var overrideFeature: ImageExportFeature? = null

    fun setOverride(feature: ImageExportFeature?) {
        overrideFeature = feature
    }

    fun resolve(defaultProvider: () -> ImageExportFeature): ImageExportFeature? {
        val candidate = overrideFeature ?: defaultProvider()
        return candidate.takeIf { it.isEnabled }
    }
}
