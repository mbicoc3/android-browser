package com.example.feature.media

import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaDetectionState
import com.example.feature.media.model.MediaQualityOption
import com.example.feature.media.model.PageMediaSnapshot
import kotlinx.coroutines.CancellationException

/**
 * Request metadata for enqueueing a selected media quality option.
 */
data class MediaDownloadRequest(
    val item: DetectedMediaItem,
    val option: MediaQualityOption,
    val isPrivateTab: Boolean,
    val cookieHeader: String? = null
)

/**
 * Progress callback emitted during segment download / Android MediaMuxer track merge.
 */
sealed class MediaTransferEvent {
    data class Preparing(val status: String) : MediaTransferEvent()
    data class Downloading(val progress: Float, val status: String) : MediaTransferEvent()
    data class Muxing(val progress: Float, val status: String) : MediaTransferEvent()
    data class Queued(val fileName: String) : MediaTransferEvent()
    data class Failed(val message: String) : MediaTransferEvent()
}

/**
 * Swappable contract isolating the entire Media Detector + Downloader module from the browser shell.
 * Removing or replacing this module only requires swapping the instance registered in [MediaDownloaderRegistry].
 */
interface MediaDownloaderFeature {
    val isEnabled: Boolean get() = true

    suspend fun detectMedia(
        pageUrl: String,
        pageTitle: String,
        snapshot: PageMediaSnapshot?,
        isPrivateTab: Boolean,
        userAgent: String? = null,
        cookieHeader: String? = null
    ): MediaDetectionState

    suspend fun downloadMedia(
        request: MediaDownloadRequest,
        onEvent: (MediaTransferEvent) -> Unit
    ): Result<String>

    suspend fun downloadAllImages(
        items: List<DetectedMediaItem>,
        isPrivateTab: Boolean,
        cookieHeader: String? = null
    ): Result<Int>
}

/**
 * Single registry hook allowing Orbit to enable, swap, or completely remove the media downloader.
 */
object MediaDownloaderRegistry {
    @Volatile
    private var overrideFeature: MediaDownloaderFeature? = null

    fun setOverride(feature: MediaDownloaderFeature?) {
        overrideFeature = feature
    }

    fun resolve(defaultProvider: () -> MediaDownloaderFeature): MediaDownloaderFeature? {
        val candidate = overrideFeature ?: defaultProvider()
        return candidate.takeIf { it.isEnabled }
    }

    fun isCancellation(throwable: Throwable): Boolean = throwable is CancellationException
}
