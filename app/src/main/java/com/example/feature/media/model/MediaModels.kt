package com.example.feature.media.model

/**
 * Core data models for Orbit's standalone, swappable Media Detector & Downloader module.
 * Kept strictly in-memory per invocation so Private/Incognito tab media never touches disk.
 */
enum class MediaKind(val label: String) {
    VIDEO("Video"),
    IMAGE("Image"),
    AUDIO("Audio")
}

enum class MediaFormatType {
    DIRECT,
    HLS_M3U8,
    DASH_MPD
}

enum class MediaFilterMode(val label: String) {
    ALL("All"),
    VIDEOS("Videos"),
    IMAGES("Images")
}

data class MediaQualityOption(
    val id: String,
    val url: String,
    val audioUrl: String? = null,
    val label: String,
    val width: Int = 0,
    val height: Int = 0,
    val bitrateKbps: Int = 0,
    val mimeType: String = "application/octet-stream",
    val estimatedBytes: Long? = null,
    val formatType: MediaFormatType = MediaFormatType.DIRECT,
    val isBest: Boolean = false,
    val requiresMux: Boolean = false,
    val isAudioOnly: Boolean = false,
    val isDrmProtected: Boolean = false,
    val hasAudio: Boolean = true,
    val initSegmentUrl: String? = null,
    val audioInitSegmentUrl: String? = null,
    val audioMimeType: String? = null
) {
    val resolutionArea: Long
        get() = width.toLong() * height.toLong()
}

data class DetectedMediaItem(
    val id: String,
    val title: String,
    val kind: MediaKind,
    val thumbnailUrl: String? = null,
    val options: List<MediaQualityOption>,
    val selectedOptionId: String,
    val sourcePageUrl: String,
    val refererUrl: String? = null,
    val userAgent: String? = null,
    val platformLabel: String = "Web"
) {
    val selectedOption: MediaQualityOption
        get() = options.firstOrNull { it.id == selectedOptionId } ?: options.first()

    val bestOption: MediaQualityOption
        get() = options.firstOrNull { it.isBest } ?: options.first()
}

sealed class MediaDetectionState {
    data object Idle : MediaDetectionState()

    data class Scanning(
        val pageUrl: String,
        val platformLabel: String
    ) : MediaDetectionState()

    data class Ready(
        val pageUrl: String,
        val pageTitle: String,
        val platformLabel: String,
        val items: List<DetectedMediaItem>,
        val drmItemsSkipped: Int = 0
    ) : MediaDetectionState()

    data class Unsupported(
        val pageUrl: String,
        val reason: String
    ) : MediaDetectionState()

    data class Error(
        val pageUrl: String,
        val message: String
    ) : MediaDetectionState()
}

sealed class MediaTransferState {
    data object Idle : MediaTransferState()

    data class Preparing(val status: String) : MediaTransferState()

    data class Downloading(
        val progress: Float,
        val status: String
    ) : MediaTransferState()

    data class Muxing(
        val progress: Float,
        val status: String
    ) : MediaTransferState()

    data class Queued(val fileName: String) : MediaTransferState()

    data class Failed(val message: String) : MediaTransferState()
}

/**
 * Snapshot collected strictly on demand from the active tab's DOM + Resource Timing API.
 */
data class SnapshotImageEntry(
    val src: String,
    val currentSrc: String = "",
    val srcset: String = "",
    val alt: String = "",
    val naturalWidth: Int = 0,
    val naturalHeight: Int = 0
)

data class SnapshotVideoEntry(
    val src: String = "",
    val poster: String = "",
    val sources: List<String> = emptyList(),
    val width: Int = 0,
    val height: Int = 0
)

data class PageMediaSnapshot(
    val pageUrl: String,
    val title: String = "",
    val userAgent: String = "",
    val images: List<SnapshotImageEntry> = emptyList(),
    val videos: List<SnapshotVideoEntry> = emptyList(),
    val ogTags: Map<String, String> = emptyMap(),
    val resourceUrls: List<String> = emptyList(),
    val embeddedHints: List<String> = emptyList()
)
