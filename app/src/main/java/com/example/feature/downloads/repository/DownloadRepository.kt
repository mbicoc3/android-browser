package com.example.feature.downloads.repository

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.core.database.dao.DownloadDao
import com.example.core.database.entity.DownloadEntity
import com.example.core.database.entity.DownloadStatus
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.network.NetworkClientFactory
import com.example.core.worker.FileDownloadWorker
import com.example.feature.downloads.engine.DownloadFolderHelper
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.model.DownloadProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.UUID

class DownloadRepository(
    private val appContext: Context,
    private val downloadDao: DownloadDao,
    private val workManager: WorkManager,
    private val preferencesDataStore: BrowserPreferencesDataStore
) {
    private val probeClient get() = NetworkClientFactory.sharedProbeOkHttpClient

    val preferencesFlow: Flow<BrowserPreferences> = preferencesDataStore.preferencesFlow

    fun observeDownloads(): Flow<List<DownloadEntity>> = downloadDao.observeDownloads()

    suspend fun probeRemoteFile(
        url: String,
        fallbackMime: String? = null,
        headers: Map<String, String> = emptyMap()
    ): DownloadProbeResult =
        withContext(Dispatchers.IO) {
            DownloadFolderHelper.probeRemoteFile(probeClient, url, fallbackMime, headers)
        }

    suspend fun enqueueDownload(
        url: String,
        suggestedFileName: String? = null,
        mimeType: String? = null,
        chunkCountOverride: Int? = null,
        targetFolderUriOverride: String? = null,
        targetFolderLabelOverride: String? = null,
        wifiOnlyOverride: Boolean? = null,
        isPrivateTab: Boolean = false,
        stagedFilePath: String? = null,
        userAgent: String? = null,
        refererUrl: String? = null,
        cookieHeader: String? = null
    ): Long = withContext(Dispatchers.IO) {
        val prefs = preferencesDataStore.preferencesFlow.first()
        val fileName = DownloadUriHelper.safeGuessFileName(
            url = url,
            contentDisposition = null,
            mimeType = mimeType,
            preferredName = suggestedFileName
        )
        val isImageTarget = DownloadUriHelper.isImageDownloadTarget(url, mimeType, fileName)
        val chunks = if (isImageTarget) 1 else (chunkCountOverride ?: prefs.downloadChunkCount).coerceIn(1, 8)
        val folderUri = targetFolderUriOverride ?: prefs.downloadFolderUri
        val folderLabel = targetFolderLabelOverride ?: prefs.downloadFolderLabel
        val wifiOnly = wifiOnlyOverride ?: prefs.downloadWifiOnly

        var effectiveUrl = url.trim()
        var effectiveStagedPath = stagedFilePath?.trim()?.takeIf { it.isNotBlank() }
        var effectiveMime = mimeType?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() }
        if (effectiveMime == null && DownloadUriHelper.isDataUrl(effectiveUrl)) {
            effectiveMime = DownloadUriHelper.extractDataUriMimeType(effectiveUrl)
        }

        if (effectiveStagedPath == null && DownloadUriHelper.shouldPreStageDataUri(effectiveUrl)) {
            val (stagedFile, decodedMime) = DownloadUriHelper.writeDataUriToTempStagingFile(
                context = appContext,
                dataUrl = effectiveUrl,
                suggestedFileName = fileName
            )
            effectiveStagedPath = stagedFile.absolutePath
            effectiveUrl = "${DownloadUriHelper.STAGED_DATA_URI_PREFIX}${stagedFile.name}"
            if (effectiveMime == null) {
                effectiveMime = decodedMime
            }
        }

        val finalMime = effectiveMime ?: "application/octet-stream"
        val id = downloadDao.insert(
            DownloadEntity(
                fileName = fileName,
                url = effectiveUrl,
                mimeType = finalMime,
                chunkCount = chunks,
                targetFolderUri = folderUri,
                targetFolderLabel = folderLabel,
                stagingPath = effectiveStagedPath.orEmpty(),
                wifiOnly = wifiOnly,
                status = DownloadStatus.QUEUED.name
            )
        )

        enqueueWorkForDownload(
            id = id,
            url = effectiveUrl,
            fileName = fileName,
            chunks = chunks,
            targetFolderUri = folderUri,
            wifiOnly = wifiOnly,
            isPrivateTab = isPrivateTab,
            stagedFilePath = effectiveStagedPath,
            userAgent = userAgent,
            refererUrl = refererUrl,
            cookieHeader = cookieHeader
        )
        id
    }

    suspend fun pauseDownload(entity: DownloadEntity) {
        val latest = downloadDao.getById(entity.id) ?: entity
        downloadDao.markPausedIfActive(id = latest.id)
        val workId = latest.workRequestId.ifBlank { entity.workRequestId }
        if (workId.isNotBlank()) {
            runCatching {
                workManager.cancelWorkById(UUID.fromString(workId))
            }
        }
    }

    suspend fun resumeDownload(entity: DownloadEntity) {
        val latest = downloadDao.getById(entity.id) ?: entity
        if (latest.status == DownloadStatus.QUEUED.name ||
            latest.status == DownloadStatus.DOWNLOADING.name ||
            latest.status == DownloadStatus.COMPLETED.name
        ) {
            return
        }
        val isImageTarget = DownloadUriHelper.isImageDownloadTarget(latest.url, latest.mimeType, latest.fileName)
        val effectiveChunks = if (isImageTarget) 1 else latest.chunkCount.coerceIn(1, 8)
        downloadDao.updateProgress(
            id = latest.id,
            status = DownloadStatus.QUEUED.name,
            bytesDownloaded = latest.bytesDownloaded,
            totalBytes = latest.totalBytes,
            speedBytesPerSec = 0L,
            chunkCount = effectiveChunks,
            supportsRanges = if (isImageTarget) false else latest.supportsRanges,
            localPath = "",
            stagingPath = latest.stagingPath,
            mimeType = latest.mimeType,
            errorMessage = null
        )
        enqueueWorkForDownload(
            id = latest.id,
            url = latest.url,
            fileName = latest.fileName,
            chunks = effectiveChunks,
            targetFolderUri = latest.targetFolderUri,
            wifiOnly = latest.wifiOnly
        )
    }

    suspend fun retryDownload(entity: DownloadEntity) {
        val latest = downloadDao.getById(entity.id) ?: entity
        if (latest.stagingPath.isNotBlank() &&
            latest.supportsRanges &&
            java.io.File(latest.stagingPath).exists()
        ) {
            resumeDownload(latest)
        } else {
            DownloadFolderHelper.deleteDownloadedFiles(appContext, latest)
            downloadDao.deleteById(latest.id)
            enqueueDownload(
                url = latest.url,
                suggestedFileName = latest.fileName,
                mimeType = latest.mimeType,
                chunkCountOverride = latest.chunkCount,
                targetFolderUriOverride = latest.targetFolderUri,
                targetFolderLabelOverride = latest.targetFolderLabel,
                wifiOnlyOverride = latest.wifiOnly
            )
        }
    }

    suspend fun cancelDownload(entity: DownloadEntity) {
        val latest = downloadDao.getById(entity.id) ?: entity
        downloadDao.updateProgress(
            id = latest.id,
            status = DownloadStatus.CANCELLED.name,
            bytesDownloaded = latest.bytesDownloaded,
            totalBytes = latest.totalBytes,
            speedBytesPerSec = 0L,
            chunkCount = latest.chunkCount,
            supportsRanges = latest.supportsRanges,
            localPath = latest.localPath,
            stagingPath = "",
            mimeType = latest.mimeType,
            errorMessage = "Cancelled by user"
        )
        val workId = latest.workRequestId.ifBlank { entity.workRequestId }
        if (workId.isNotBlank()) {
            runCatching {
                workManager.cancelWorkById(UUID.fromString(workId))
            }
        }
        DownloadFolderHelper.deleteDownloadedFiles(appContext, latest)
    }

    suspend fun deleteDownload(entity: DownloadEntity) {
        val latest = downloadDao.getById(entity.id) ?: entity
        val workId = latest.workRequestId.ifBlank { entity.workRequestId }
        if (workId.isNotBlank()) {
            runCatching {
                workManager.cancelWorkById(UUID.fromString(workId))
            }
        }
        DownloadFolderHelper.deleteDownloadedFiles(appContext, latest)
        downloadDao.deleteById(latest.id)
    }

    suspend fun clearFinished() {
        val finished = downloadDao.getFinished()
        finished.forEach { entity ->
            DownloadFolderHelper.deleteStagingFiles(entity.stagingPath)
        }
        downloadDao.clearFinished()
    }

    suspend fun setDownloadFolder(uri: Uri) {
        DownloadFolderHelper.persistTreePermission(appContext, uri)
        val label = DownloadFolderHelper.parseFolderDisplayName(uri)
        preferencesDataStore.setDownloadFolder(uri.toString(), label)
    }

    suspend fun resetDownloadFolder() {
        preferencesDataStore.resetDownloadFolder()
    }

    suspend fun setConfirmBeforeDownload(enabled: Boolean) {
        preferencesDataStore.setConfirmBeforeDownload(enabled)
    }

    suspend fun setDownloadChunkCount(chunks: Int) {
        preferencesDataStore.setDownloadChunkCount(chunks)
    }

    suspend fun setDownloadWifiOnly(wifiOnly: Boolean) {
        preferencesDataStore.setDownloadWifiOnly(wifiOnly)
    }

    suspend fun setDownloadNotificationsEnabled(enabled: Boolean) {
        preferencesDataStore.setDownloadNotificationsEnabled(enabled)
    }

    private suspend fun enqueueWorkForDownload(
        id: Long,
        url: String,
        fileName: String,
        chunks: Int,
        targetFolderUri: String,
        wifiOnly: Boolean,
        isPrivateTab: Boolean = false,
        stagedFilePath: String? = null,
        userAgent: String? = null,
        refererUrl: String? = null,
        cookieHeader: String? = null
    ) {
        val requiresNetwork = stagedFilePath.isNullOrBlank() &&
            !DownloadUriHelper.isDataUrl(url) &&
            !DownloadUriHelper.isStagedDownloadUrl(url)
        val networkType = when {
            !requiresNetwork -> NetworkType.NOT_REQUIRED
            wifiOnly -> NetworkType.UNMETERED
            else -> NetworkType.CONNECTED
        }
        val request = OneTimeWorkRequestBuilder<FileDownloadWorker>()
            .setInputData(
                FileDownloadWorker.buildInputData(
                    downloadId = id,
                    url = url,
                    fileName = fileName,
                    chunkCount = chunks,
                    targetFolderUri = targetFolderUri,
                    isPrivateTab = isPrivateTab,
                    stagedFilePath = stagedFilePath,
                    userAgent = userAgent,
                    refererUrl = refererUrl,
                    cookieHeader = cookieHeader
                )
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(networkType)
                    .build()
            )
            .build()

        downloadDao.updateWorkRequestId(id, request.id.toString())
        workManager.enqueue(request)
    }
}
