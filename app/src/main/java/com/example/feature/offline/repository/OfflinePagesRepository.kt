package com.example.feature.offline.repository

import android.content.Context
import android.os.Environment
import com.example.core.common.UrlUtils
import com.example.core.database.dao.OfflinePageDao
import com.example.core.database.entity.OfflinePageEntity
import com.example.core.webengine.WebEngineSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

class OfflinePagesRepository(
    private val appContext: Context,
    private val offlinePageDao: OfflinePageDao
) {

    fun observeAll(): Flow<List<OfflinePageEntity>> = offlinePageDao.observeAll()

    suspend fun saveCurrentWebPage(
        session: WebEngineSession,
        title: String,
        url: String
    ): Result<OfflinePageEntity> {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || UrlUtils.isStartPage(cleanUrl) || UrlUtils.isOfflineArchiveUrl(cleanUrl)) {
            return Result.failure(IllegalArgumentException("Only live web pages can be saved offline"))
        }

        val archiveDir = withContext(Dispatchers.IO) { ensureArchiveDirectory() }
        val existing = withContext(Dispatchers.IO) { offlinePageDao.getByOriginalUrl(cleanUrl) }
        val safeTitle = title.trim().ifBlank { UrlUtils.extractHost(cleanUrl) }
        val targetFile = File(archiveDir, buildArchiveFileName(safeTitle, cleanUrl))

        val exportResult = withContext(Dispatchers.Main.immediate) {
            withTimeoutOrNull(15_000L) {
                suspendCancellableCoroutine<Result<File>> { continuation ->
                    session.saveAsPdf(targetFile) { result ->
                        if (continuation.isActive) {
                            continuation.resume(result)
                        }
                    }
                }
            }
        } ?: Result.failure(IllegalStateException("Timed out saving offline page"))

        return withContext(Dispatchers.IO) {
            val savedFile = exportResult.getOrElse { err ->
                runCatching { targetFile.delete() }
                return@withContext Result.failure(err)
            }
            if (!savedFile.exists() || savedFile.length() <= 0L) {
                runCatching { savedFile.delete() }
                return@withContext Result.failure(IllegalStateException("Saved offline file is empty"))
            }
            if (existing != null && existing.filePath != savedFile.absolutePath) {
                resolveSafeArchiveFile(existing.filePath, allowedArchiveDirectories())?.delete()
            }
            val entity = OfflinePageEntity(
                id = existing?.id ?: 0L,
                title = safeTitle,
                originalUrl = cleanUrl,
                filePath = savedFile.absolutePath,
                fileSizeBytes = savedFile.length(),
                savedAt = System.currentTimeMillis()
            )
            val rowId = offlinePageDao.insertOrReplace(entity)
            Result.success(entity.copy(id = if (entity.id != 0L) entity.id else rowId))
        }
    }

    suspend fun resolveOpenableFile(page: OfflinePageEntity): File? = withContext(Dispatchers.IO) {
        resolveSafeArchiveFile(page.filePath, allowedArchiveDirectories())
    }

    suspend fun deletePage(page: OfflinePageEntity) = withContext(Dispatchers.IO) {
        resolveSafeArchiveFile(page.filePath, allowedArchiveDirectories())?.let { safeFile ->
            runCatching { safeFile.delete() }
        }
        offlinePageDao.deleteById(page.id)
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        val dir = ensureArchiveDirectory()
        dir.listFiles()?.forEach { file -> runCatching { file.delete() } }
        offlinePageDao.clearAll()
    }

    private fun allowedArchiveDirectories(): List<File> = buildList {
        appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let {
            add(File(it, OFFLINE_DIR))
        }
        add(File(appContext.filesDir, OFFLINE_DIR))
    }

    private fun ensureArchiveDirectory(): File {
        val base = appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: appContext.filesDir
        return File(base, OFFLINE_DIR).apply { mkdirs() }
    }

    companion object {
        const val OFFLINE_DIR = "orbit_offline_pages"

        internal fun resolveSafeArchiveFile(
            filePath: String,
            allowedDirs: List<File>
        ): File? {
            if (filePath.isBlank()) return null
            val candidate = runCatching { File(filePath).canonicalFile }.getOrNull() ?: return null
            val isInsideAllowedDir = allowedDirs.any { dir ->
                val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return@any false
                val dirPath = canonicalDir.path
                val prefix = if (dirPath.endsWith(File.separator)) dirPath else dirPath + File.separator
                candidate.path.startsWith(prefix)
            }
            if (!isInsideAllowedDir) return null
            if (!candidate.exists() || !candidate.isFile) return null
            return candidate
        }

        fun buildArchiveFileName(
            title: String,
            url: String,
            timestampMs: Long = System.currentTimeMillis()
        ): String {
            val base = title.ifBlank { url }
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(40)
                .ifBlank { "orbit_page" }
            val hash = (url.hashCode().toUInt()).toString(16)
            return "${base}_${hash}_${timestampMs}.pdf"
        }
    }
}
