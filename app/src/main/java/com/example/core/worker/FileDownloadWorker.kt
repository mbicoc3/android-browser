package com.example.core.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import com.example.core.database.OrbitDatabase
import com.example.core.database.entity.DownloadStatus
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.network.NetworkClientFactory
import com.example.core.notifications.OrbitNotificationManager
import com.example.feature.downloads.engine.ChunkedDownloadEngine
import com.example.feature.downloads.engine.DownloadFolderHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/**
 * WorkManager background worker that executes high-speed multi-chunk downloads via
 * [ChunkedDownloadEngine] and publishes completed files into SAF/MediaStore/App storage.
 */
class FileDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val downloadId = inputData.getLong(KEY_DOWNLOAD_ID, -1L)
        val url = inputData.getString(KEY_URL).orEmpty()
        val fileName = inputData.getString(KEY_FILE_NAME).orEmpty().ifBlank { "download.bin" }
        val requestedChunks = inputData.getInt(KEY_CHUNK_COUNT, 4).coerceIn(1, 8)
        val targetFolderUri = inputData.getString(KEY_TARGET_FOLDER_URI).orEmpty()
        val isPrivateTab = inputData.getBoolean(KEY_IS_PRIVATE_TAB, false)
        val preStagedFilePath = inputData.getString(KEY_STAGED_FILE_PATH).orEmpty()
        val userAgent = inputData.getString(KEY_USER_AGENT).orEmpty()
        val refererUrl = inputData.getString(KEY_REFERER_URL).orEmpty()
        val cookieHeader = inputData.getString(KEY_COOKIE_HEADER).orEmpty()

        if (downloadId <= 0L || url.isBlank()) {
            return Result.failure()
        }

        val downloadDao = OrbitDatabase.getInstance(applicationContext).downloadDao()
        val existingEntity = downloadDao.getById(downloadId)
        if (existingEntity == null ||
            existingEntity.status == DownloadStatus.PAUSED.name ||
            existingEntity.status == DownloadStatus.CANCELLED.name ||
            existingEntity.status == DownloadStatus.COMPLETED.name
        ) {
            return Result.success()
        }
        val existingStaging = existingEntity.stagingPath
        val latestStagingPath = java.util.concurrent.atomic.AtomicReference(
            existingStaging.ifBlank { preStagedFilePath }
        )
        val latestSnapshot = java.util.concurrent.atomic.AtomicReference<com.example.feature.downloads.engine.DownloadProgressSnapshot?>(null)
        val abortedByStatus = java.util.concurrent.atomic.AtomicBoolean(false)

        runCatching {
            val prefs = BrowserPreferencesDataStore(applicationContext).preferencesFlow.first()
            NetworkClientFactory.setDohProvider(prefs.dohProvider)
        }
        val engine = ChunkedDownloadEngine(NetworkClientFactory.sharedDownloadOkHttpClient)
        val requestHeaders = buildMap {
            if (userAgent.isNotBlank()) put("User-Agent", userAgent)
            if (refererUrl.isNotBlank()) put("Referer", refererUrl)
            if (cookieHeader.isNotBlank()) put("Cookie", cookieHeader)
            if (existingEntity.mimeType.isNotBlank()) put("X-Orbit-Mime", existingEntity.mimeType)
        }

        val isLocalPayload = preStagedFilePath.isNotBlank() ||
            com.example.feature.downloads.engine.DownloadUriHelper.isStagedDownloadUrl(url) ||
            com.example.feature.downloads.engine.DownloadUriHelper.isDataUrl(url)
        val isImageDirectHint = com.example.feature.downloads.engine.DownloadUriHelper.isImageDownloadTarget(
            url,
            existingEntity.mimeType,
            fileName
        )
        val httpHeaders = requestHeaders.filterKeys { !it.equals("X-Orbit-Mime", ignoreCase = true) }
        val hintMime = existingEntity.mimeType.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        val coordinator = com.example.feature.downloads.engine.DownloadConcurrencyCoordinator.shared

        val onProgressCallback: suspend (com.example.feature.downloads.engine.DownloadProgressSnapshot) -> Unit = { snapshot ->
            latestStagingPath.set(snapshot.stagingPath)
            latestSnapshot.set(snapshot)
            val updatedRows = downloadDao.updateActiveProgress(
                id = downloadId,
                status = DownloadStatus.DOWNLOADING.name,
                bytesDownloaded = snapshot.bytesDownloaded,
                totalBytes = snapshot.totalBytes,
                speedBytesPerSec = snapshot.speedBytesPerSec,
                chunkCount = snapshot.chunkCount,
                supportsRanges = snapshot.supportsRanges,
                localPath = "",
                stagingPath = snapshot.stagingPath,
                mimeType = snapshot.mimeType,
                errorMessage = null
            )
            if (updatedRows == 0) {
                abortedByStatus.set(true)
                throw CancellationException("Download is no longer active")
            }
        }

        return try {
            val stagedResult = if (isLocalPayload) {
                engine.downloadToStaging(
                    context = applicationContext,
                    downloadId = downloadId,
                    url = url,
                    fileName = fileName,
                    requestedChunks = 1,
                    existingStagingPath = existingStaging,
                    preStagedFilePath = preStagedFilePath,
                    requestHeaders = requestHeaders,
                    isStopped = { isStopped || abortedByStatus.get() },
                    onProgress = onProgressCallback
                )
            } else {
                val probe = if (isImageDirectHint) {
                    null
                } else {
                    DownloadFolderHelper.probeRemoteFile(
                        client = NetworkClientFactory.sharedDownloadOkHttpClient,
                        url = url,
                        fallbackMime = hintMime,
                        headers = httpHeaders
                    )
                }
                if (isStopped || abortedByStatus.get()) {
                    throw CancellationException("Download stopped before queuing")
                }
                val isImageTarget = isImageDirectHint || (
                    probe != null && com.example.feature.downloads.engine.DownloadUriHelper.isImageDownloadTarget(
                        url,
                        probe.mimeType,
                        probe.suggestedFileName ?: fileName
                    )
                    )
                val knownTotalBytes = probe?.totalBytes ?: -1L
                val knownSupportsRanges = probe?.supportsRanges ?: false
                val knownMime = probe?.mimeType ?: hintMime

                coordinator.withSlot(
                    downloadId = downloadId,
                    url = url,
                    totalBytes = knownTotalBytes,
                    requestedMaxChunks = requestedChunks,
                    isImageTarget = isImageTarget,
                    supportsRanges = knownSupportsRanges,
                    isStopped = { isStopped || abortedByStatus.get() },
                    onWaiting = {
                        downloadDao.updateActiveProgress(
                            id = downloadId,
                            status = DownloadStatus.QUEUED.name,
                            bytesDownloaded = existingEntity.bytesDownloaded,
                            totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else existingEntity.totalBytes,
                            speedBytesPerSec = 0L,
                            chunkCount = ChunkedDownloadEngine.resolveSmartChunkCount(
                                totalBytes = knownTotalBytes,
                                requestedMaxChunks = requestedChunks,
                                isImageTarget = isImageTarget,
                                supportsRanges = knownSupportsRanges
                            ),
                            supportsRanges = knownSupportsRanges,
                            localPath = "",
                            stagingPath = existingStaging,
                            mimeType = knownMime,
                            errorMessage = null
                        )
                    }
                ) { lease ->
                    engine.downloadToStaging(
                        context = applicationContext,
                        downloadId = downloadId,
                        url = url,
                        fileName = fileName,
                        requestedChunks = lease.effectiveChunks,
                        existingStagingPath = existingStaging,
                        preStagedFilePath = preStagedFilePath,
                        requestHeaders = requestHeaders,
                        preProbedResult = probe,
                        isStopped = { isStopped || abortedByStatus.get() },
                        onProgress = onProgressCallback
                    )
                }
            }

            latestStagingPath.set(stagedResult.stagingFile.absolutePath)
            val prePublishEntity = downloadDao.getById(downloadId)
            if (prePublishEntity == null ||
                prePublishEntity.status == DownloadStatus.CANCELLED.name ||
                prePublishEntity.status == DownloadStatus.PAUSED.name
            ) {
                throw CancellationException("Download stopped before publishing")
            }

            val publishedLocation = DownloadFolderHelper.publishStagedFileToDestination(
                context = applicationContext,
                stagingFile = stagedResult.stagingFile,
                fileName = fileName,
                mimeType = stagedResult.mimeType,
                targetFolderUri = targetFolderUri
            )
            DownloadFolderHelper.deleteStagingFiles(stagedResult.stagingFile.absolutePath)
            if (preStagedFilePath.isNotBlank() && preStagedFilePath != stagedResult.stagingFile.absolutePath) {
                DownloadFolderHelper.deleteStagingFiles(preStagedFilePath)
            }

            downloadDao.updateActiveProgress(
                id = downloadId,
                status = DownloadStatus.COMPLETED.name,
                bytesDownloaded = stagedResult.bytesDownloaded,
                totalBytes = stagedResult.totalBytes,
                speedBytesPerSec = 0L,
                chunkCount = stagedResult.chunkCount,
                supportsRanges = stagedResult.supportsRanges,
                localPath = publishedLocation,
                stagingPath = "",
                mimeType = stagedResult.mimeType,
                errorMessage = null
            )
            notifyDownloadOutcome(
                downloadId = downloadId,
                fileName = fileName,
                totalBytes = stagedResult.bytesDownloaded,
                isPrivateTab = isPrivateTab,
                succeeded = true
            )
            Result.success()
        } catch (_: CancellationException) {
            withContext(NonCancellable) {
                val latest = downloadDao.getById(downloadId)
                val deterministicFallback = File(
                    File(applicationContext.cacheDir, "download_staging"),
                    "orbit_${downloadId}_${DownloadFolderHelper.sanitizeFileName(fileName)}.part"
                ).absolutePath
                val activeStaging = latestStagingPath.get()

                when (latest?.status) {
                    DownloadStatus.PAUSED.name -> {
                        val snap = latestSnapshot.get()
                        val preservedStaging = latest.stagingPath
                            .ifBlank { activeStaging }
                            .ifBlank {
                                if (File(deterministicFallback).exists()) deterministicFallback else ""
                            }
                        downloadDao.markPausedPreservingProgress(
                            id = downloadId,
                            bytesDownloaded = maxOf(latest.bytesDownloaded, snap?.bytesDownloaded ?: 0L),
                            totalBytes = if (latest.totalBytes > 0L) latest.totalBytes else (snap?.totalBytes ?: -1L),
                            chunkCount = snap?.chunkCount ?: latest.chunkCount,
                            supportsRanges = snap?.supportsRanges ?: latest.supportsRanges,
                            stagingPath = preservedStaging,
                            mimeType = snap?.mimeType ?: latest.mimeType
                        )
                        Result.failure()
                    }
                    DownloadStatus.DOWNLOADING.name,
                    DownloadStatus.QUEUED.name -> {
                        val snap = latestSnapshot.get()
                        val preservedStaging = latest.stagingPath
                            .ifBlank { activeStaging }
                            .ifBlank {
                                if (File(deterministicFallback).exists()) deterministicFallback else ""
                            }
                        downloadDao.updateActiveProgress(
                            id = downloadId,
                            status = DownloadStatus.QUEUED.name,
                            bytesDownloaded = maxOf(latest.bytesDownloaded, snap?.bytesDownloaded ?: 0L),
                            totalBytes = if (latest.totalBytes > 0L) latest.totalBytes else (snap?.totalBytes ?: -1L),
                            speedBytesPerSec = 0L,
                            chunkCount = snap?.chunkCount ?: latest.chunkCount,
                            supportsRanges = snap?.supportsRanges ?: latest.supportsRanges,
                            localPath = "",
                            stagingPath = preservedStaging,
                            mimeType = snap?.mimeType ?: latest.mimeType,
                            errorMessage = null
                        )
                        Result.retry()
                    }
                    else -> {
                        DownloadFolderHelper.deleteStagingFiles(latest?.stagingPath.orEmpty())
                        DownloadFolderHelper.deleteStagingFiles(activeStaging)
                        DownloadFolderHelper.deleteStagingFiles(deterministicFallback)
                        if (latest != null && latest.status != DownloadStatus.COMPLETED.name) {
                            downloadDao.updateProgress(
                                id = downloadId,
                                status = DownloadStatus.CANCELLED.name,
                                bytesDownloaded = latest.bytesDownloaded,
                                totalBytes = latest.totalBytes,
                                speedBytesPerSec = 0L,
                                chunkCount = latest.chunkCount,
                                supportsRanges = latest.supportsRanges,
                                localPath = "",
                                stagingPath = "",
                                mimeType = latest.mimeType,
                                errorMessage = latest.errorMessage ?: "Cancelled"
                            )
                        }
                        Result.failure()
                    }
                }
            }
        } catch (error: Throwable) {
            val latest = downloadDao.getById(downloadId)
            if (latest != null && latest.status != DownloadStatus.CANCELLED.name && latest.status != DownloadStatus.PAUSED.name) {
                downloadDao.updateProgress(
                    id = downloadId,
                    status = DownloadStatus.FAILED.name,
                    bytesDownloaded = maxOf(latest.bytesDownloaded, latestSnapshot.get()?.bytesDownloaded ?: 0L),
                    totalBytes = if (latest.totalBytes > 0L) latest.totalBytes else (latestSnapshot.get()?.totalBytes ?: -1L),
                    speedBytesPerSec = 0L,
                    chunkCount = latestSnapshot.get()?.chunkCount ?: latest.chunkCount,
                    supportsRanges = latestSnapshot.get()?.supportsRanges ?: latest.supportsRanges,
                    localPath = "",
                    stagingPath = latest.stagingPath.ifBlank { latestStagingPath.get() },
                    mimeType = latestSnapshot.get()?.mimeType ?: latest.mimeType,
                    errorMessage = error.localizedMessage ?: "Download failed"
                )
                notifyDownloadOutcome(
                    downloadId = downloadId,
                    fileName = fileName,
                    totalBytes = 0L,
                    isPrivateTab = isPrivateTab,
                    succeeded = false
                )
            }
            Result.failure()
        }
    }

    private suspend fun notifyDownloadOutcome(
        downloadId: Long,
        fileName: String,
        totalBytes: Long,
        isPrivateTab: Boolean,
        succeeded: Boolean
    ) {
        val prefs = runCatching {
            BrowserPreferencesDataStore(applicationContext).preferencesFlow.first()
        }.getOrNull() ?: return
        if (!prefs.notificationsEnabled || !prefs.downloadNotificationsEnabled) return
        if (isPrivateTab && !prefs.privateDownloadNotificationsEnabled) return

        if (succeeded) {
            OrbitNotificationManager.postDownloadCompletedNotification(
                context = applicationContext,
                downloadId = downloadId,
                fileName = fileName,
                totalBytes = totalBytes,
                isPrivateTab = isPrivateTab
            )
        } else {
            OrbitNotificationManager.postDownloadFailedNotification(
                context = applicationContext,
                downloadId = downloadId,
                fileName = fileName,
                isPrivateTab = isPrivateTab
            )
        }
    }

    companion object {
        const val KEY_DOWNLOAD_ID = "download_id"
        const val KEY_URL = "download_url"
        const val KEY_FILE_NAME = "download_file_name"
        const val KEY_CHUNK_COUNT = "download_chunk_count"
        const val KEY_TARGET_FOLDER_URI = "download_target_folder_uri"
        const val KEY_IS_PRIVATE_TAB = "download_is_private_tab"
        const val KEY_STAGED_FILE_PATH = "download_staged_file_path"
        const val KEY_USER_AGENT = "download_user_agent"
        const val KEY_REFERER_URL = "download_referer_url"
        const val KEY_COOKIE_HEADER = "download_cookie_header"

        fun buildInputData(
            downloadId: Long,
            url: String,
            fileName: String,
            chunkCount: Int,
            targetFolderUri: String,
            isPrivateTab: Boolean = false,
            stagedFilePath: String? = null,
            userAgent: String? = null,
            refererUrl: String? = null,
            cookieHeader: String? = null
        ): Data {
            val builder = Data.Builder()
                .putLong(KEY_DOWNLOAD_ID, downloadId)
                .putString(KEY_URL, if (url.length > 4096) url.take(4096) else url)
                .putString(KEY_FILE_NAME, fileName)
                .putInt(KEY_CHUNK_COUNT, chunkCount.coerceIn(1, 8))
                .putString(KEY_TARGET_FOLDER_URI, targetFolderUri)
                .putBoolean(KEY_IS_PRIVATE_TAB, isPrivateTab)
            if (!stagedFilePath.isNullOrBlank()) {
                builder.putString(KEY_STAGED_FILE_PATH, stagedFilePath)
            }
            if (!userAgent.isNullOrBlank()) {
                builder.putString(KEY_USER_AGENT, userAgent.take(512))
            }
            if (!refererUrl.isNullOrBlank()) {
                builder.putString(KEY_REFERER_URL, refererUrl.take(1024))
            }
            if (!cookieHeader.isNullOrBlank() && cookieHeader.length <= 3500) {
                builder.putString(KEY_COOKIE_HEADER, cookieHeader)
            }
            return builder.build()
        }
    }
}
