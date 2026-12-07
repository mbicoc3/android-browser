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
    private val probeClient by lazy { NetworkClientFactory.createDownloadOkHttpClient() }

    val preferencesFlow: Flow<BrowserPreferences> = preferencesDataStore.preferencesFlow

    fun observeDownloads(): Flow<List<DownloadEntity>> = downloadDao.observeDownloads()

    suspend fun probeRemoteFile(url: String, fallbackMime: String? = null): DownloadProbeResult =
        withContext(Dispatchers.IO) {
            DownloadFolderHelper.probeRemoteFile(probeClient, url, fallbackMime)
        }

    suspend fun enqueueDownload(
        url: String,
        suggestedFileName: String? = null,
        mimeType: String? = null,
        chunkCountOverride: Int? = null,
        targetFolderUriOverride: String? = null,
        targetFolderLabelOverride: String? = null,
        wifiOnlyOverride: Boolean? = null,
        isPrivateTab: Boolean = false
    ): Long {
        val prefs = preferencesDataStore.preferencesFlow.first()
        val rawName = suggestedFileName?.takeIf { it.isNotBlank() }
            ?: Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() }
            ?: "orbit_file_${System.currentTimeMillis()}.bin"
        val fileName = DownloadFolderHelper.sanitizeFileName(rawName)
        val chunks = (chunkCountOverride ?: prefs.downloadChunkCount).coerceIn(1, 8)
        val folderUri = targetFolderUriOverride ?: prefs.downloadFolderUri
        val folderLabel = targetFolderLabelOverride ?: prefs.downloadFolderLabel
        val wifiOnly = wifiOnlyOverride ?: prefs.downloadWifiOnly

        val id = downloadDao.insert(
            DownloadEntity(
                fileName = fileName,
                url = url,
                mimeType = mimeType?.substringBefore(';')?.trim()?.ifBlank { "application/octet-stream" }
                    ?: "application/octet-stream",
                chunkCount = chunks,
                targetFolderUri = folderUri,
                targetFolderLabel = folderLabel,
                wifiOnly = wifiOnly,
                status = DownloadStatus.QUEUED.name
            )
        )

        enqueueWorkForDownload(
            id = id,
            url = url,
            fileName = fileName,
            chunks = chunks,
            targetFolderUri = folderUri,
            wifiOnly = wifiOnly,
            isPrivateTab = isPrivateTab
        )
        return id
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
        downloadDao.updateProgress(
            id = latest.id,
            status = DownloadStatus.QUEUED.name,
            bytesDownloaded = latest.bytesDownloaded,
            totalBytes = latest.totalBytes,
            speedBytesPerSec = 0L,
            chunkCount = latest.chunkCount,
            supportsRanges = latest.supportsRanges,
            localPath = "",
            stagingPath = latest.stagingPath,
            mimeType = latest.mimeType,
            errorMessage = null
        )
        enqueueWorkForDownload(
            id = latest.id,
            url = latest.url,
            fileName = latest.fileName,
            chunks = latest.chunkCount.coerceIn(1, 8),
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
        isPrivateTab: Boolean = false
    ) {
        val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<FileDownloadWorker>()
            .setInputData(
                FileDownloadWorker.buildInputData(
                    downloadId = id,
                    url = url,
                    fileName = fileName,
                    chunkCount = chunks,
                    targetFolderUri = targetFolderUri,
                    isPrivateTab = isPrivateTab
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
