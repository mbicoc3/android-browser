package com.example.core.webengine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.example.feature.downloads.engine.DownloadUriHelper
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Stages chunked `blob:` download payloads streamed from Orbit's Companion WebExtension
 * into temporary cache files without blocking the Android main thread.
 */
internal class GeckoBlobStagingHelper(
    private val appContext: Context,
    private val onDownloadStaged: (EngineDownloadRequest) -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val activeTransfers = ConcurrentHashMap<String, ActiveBlobTransfer>()

    private data class ActiveBlobTransfer(
        val file: File,
        val output: BufferedOutputStream,
        val fileName: String,
        val mimeType: String,
        var bytesWritten: Long = 0L
    )

    fun handleChunk(chunk: OrbitCompanionBridge.ParsedBlobChunk) {
        val safeTransferId = sanitizeTransferId(chunk.transferId) ?: return
        ioExecutor.execute {
            runCatching {
                val transfer = if (chunk.chunkIndex == 0) {
                    activeTransfers.remove(safeTransferId)?.let { old ->
                        runCatching { old.output.close() }
                        runCatching { old.file.delete() }
                    }
                    val stagingDir = File(appContext.cacheDir, "download_staging").apply { mkdirs() }
                    val file = File(stagingDir, "orbit_blob_${safeTransferId}.part")
                    val created = ActiveBlobTransfer(
                        file = file,
                        output = BufferedOutputStream(FileOutputStream(file), 64 * 1024),
                        fileName = chunk.fileName,
                        mimeType = chunk.mimeType
                    )
                    activeTransfers[safeTransferId] = created
                    created
                } else {
                    activeTransfers[safeTransferId]
                } ?: return@execute

                if (chunk.base64Chunk.isNotEmpty()) {
                    val decoded = Base64.decode(chunk.base64Chunk, Base64.DEFAULT)
                    if (decoded.isNotEmpty()) {
                        transfer.output.write(decoded)
                        transfer.bytesWritten += decoded.size
                    }
                }
                if (chunk.isLastChunk) {
                    activeTransfers.remove(safeTransferId)
                    transfer.output.flush()
                    transfer.output.close()
                    val resolvedName = DownloadUriHelper.safeGuessFileName(
                        url = "${DownloadUriHelper.STAGED_BLOB_URI_PREFIX}$safeTransferId",
                        contentDisposition = null,
                        mimeType = transfer.mimeType.ifBlank { null },
                        preferredName = transfer.fileName.takeIf { it.isNotBlank() }
                    )
                    val request = EngineDownloadRequest(
                        url = "${DownloadUriHelper.STAGED_BLOB_URI_PREFIX}$safeTransferId",
                        mimeType = transfer.mimeType.ifBlank { null },
                        suggestedFileName = resolvedName,
                        stagedFilePath = transfer.file.absolutePath,
                        contentLength = transfer.bytesWritten
                    )
                    mainHandler.post { onDownloadStaged(request) }
                }
            }.onFailure { err ->
                activeTransfers.remove(safeTransferId)?.let { old ->
                    runCatching { old.output.close() }
                    runCatching { old.file.delete() }
                }
                mainHandler.post {
                    onError(err.localizedMessage ?: "Failed to read file from page")
                }
            }
        }
    }

    internal companion object {
        fun sanitizeTransferId(rawId: String?): String? =
            rawId?.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
                ?.takeIf { it.isNotBlank() }
    }

    fun executeIo(block: () -> Unit) {
        ioExecutor.execute(block)
    }

    fun release() {
        ioExecutor.execute {
            activeTransfers.values.forEach { transfer ->
                runCatching { transfer.output.close() }
                runCatching { transfer.file.delete() }
            }
            activeTransfers.clear()
        }
        ioExecutor.shutdown()
    }
}
