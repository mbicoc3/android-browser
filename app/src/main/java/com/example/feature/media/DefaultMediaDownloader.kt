package com.example.feature.media

import android.content.Context
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.media.engine.MediaStreamDownloader
import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaDetectionState
import com.example.feature.media.model.MediaKind
import com.example.feature.media.model.PageMediaSnapshot
import com.example.feature.media.resolver.SiteMediaExtractor
import okhttp3.OkHttpClient

/**
 * Default plug-in implementation of [MediaDownloaderFeature].
 * Pure Kotlin + OkHttp + Android MediaMuxer + existing Orbit [DownloadRepository].
 */
class DefaultMediaDownloader(
    appContext: Context,
    okHttpClient: OkHttpClient,
    private val downloadRepository: DownloadRepository
) : MediaDownloaderFeature {

    private val extractor = SiteMediaExtractor(okHttpClient)
    private val downloader = MediaStreamDownloader(appContext, okHttpClient, downloadRepository)

    override suspend fun detectMedia(
        pageUrl: String,
        pageTitle: String,
        snapshot: PageMediaSnapshot?,
        isPrivateTab: Boolean,
        userAgent: String?,
        cookieHeader: String?
    ): MediaDetectionState {
        // Private tabs run strictly in-memory with zero disk caching or logging.
        return extractor.extract(
            pageUrl = pageUrl,
            pageTitle = pageTitle,
            snapshot = snapshot,
            userAgent = userAgent,
            cookieHeader = cookieHeader
        )
    }

    override suspend fun downloadMedia(
        request: MediaDownloadRequest,
        onEvent: (MediaTransferEvent) -> Unit
    ): Result<String> = downloader.download(request, onEvent)

    override suspend fun downloadAllImages(
        items: List<DetectedMediaItem>,
        isPrivateTab: Boolean,
        cookieHeader: String?
    ): Result<Int> = runCatching {
        val images = items.filter { it.kind == MediaKind.IMAGE }
        var queued = 0
        images.forEachIndexed { idx, item ->
            val opt = item.bestOption
            val fileName = "${com.example.feature.media.resolver.MediaUrlUpgrader.buildSafeFileStem(item.title, item.platformLabel, "${idx + 1}")}.${
                when {
                    opt.mimeType.contains("png", true) -> "png"
                    opt.mimeType.contains("webp", true) -> "webp"
                    opt.mimeType.contains("gif", true) -> "gif"
                    opt.mimeType.contains("avif", true) -> "avif"
                    else -> "jpg"
                }
            }"
            downloadRepository.enqueueDownload(
                url = opt.url,
                suggestedFileName = fileName,
                mimeType = opt.mimeType,
                isPrivateTab = isPrivateTab,
                userAgent = item.userAgent,
                refererUrl = item.refererUrl,
                cookieHeader = cookieHeader
            )
            queued++
        }
        queued
    }
}
