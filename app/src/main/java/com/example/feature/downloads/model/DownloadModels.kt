package com.example.feature.downloads.model

data class PendingDownloadRequest(
    val url: String,
    val suggestedFileName: String,
    val mimeType: String? = null,
    val stagedFilePath: String? = null,
    val knownSizeBytes: Long = -1L,
    val userAgent: String? = null,
    val refererUrl: String? = null,
    val cookieHeader: String? = null
)

data class DownloadProbeResult(
    val url: String,
    val totalBytes: Long = -1L,
    val supportsRanges: Boolean = false,
    val mimeType: String = "application/octet-stream",
    val suggestedFileName: String? = null,
    val eTag: String? = null,
    val isProbing: Boolean = false,
    val probedSuccessfully: Boolean = false
)

enum class DownloadFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    PAUSED("Paused"),
    COMPLETED("Completed")
}
