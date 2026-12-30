package com.example.feature.imageexport.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.R
import com.example.core.datastore.BrowserPreferences
import com.example.feature.downloads.engine.DownloadFolderHelper
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.imageexport.ImageExportFeature
import com.example.feature.imageexport.ImageExportRequest
import com.example.feature.imageexport.model.ImageExportConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Target payload describing an image selected for preset/custom convert & resize download.
 * Kept inside the standalone `feature/imageexport` package so removing the plugin stays effortless.
 */
data class ImageExportSheetTarget(
    val url: String,
    val fileName: String,
    val mimeType: String? = null,
    val stagedFilePath: String? = null,
    val requestHeaders: Map<String, String> = emptyMap(),
    val isPrivateTab: Boolean = false,
    val initialConfig: ImageExportConfig = ImageExportConfig(),
    val folderUriOverride: String? = null,
    val folderLabelOverride: String? = null,
    val wifiOnlyOverride: Boolean? = null
)

typealias ImageEnqueueCallback = (
    url: String,
    fileName: String,
    mimeType: String?,
    chunkCount: Int,
    folderUri: String,
    folderLabel: String,
    wifiOnly: Boolean,
    isPrivateTab: Boolean,
    stagedFilePath: String?,
    userAgent: String?,
    refererUrl: String?,
    cookieHeader: String?
) -> Unit

/**
 * Runs a single image convert & resize export job and hands the staged result off to Orbit Downloads.
 * Original (no-op) configs bypass re-encoding for speed and bit-exact fidelity.
 */
fun launchImageExportDownload(
    context: Context,
    feature: ImageExportFeature,
    target: ImageExportSheetTarget,
    fileName: String,
    config: ImageExportConfig,
    preferences: BrowserPreferences,
    coroutineScope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
    onEnqueueDownload: ImageEnqueueCallback,
    onStart: () -> Unit = {},
    onSuccess: () -> Unit = {},
    onFailure: (String) -> Unit = {},
    discardInputStagingOnError: Boolean = false
) {
    val effectiveFolderUri = target.folderUriOverride ?: preferences.downloadFolderUri
    val effectiveFolderLabel = target.folderLabelOverride ?: preferences.downloadFolderLabel
    val effectiveWifiOnly = target.wifiOnlyOverride ?: preferences.downloadWifiOnly

    if (!config.requiresProcessing) {
        onEnqueueDownload(
            target.url,
            fileName,
            target.mimeType,
            1,
            effectiveFolderUri,
            effectiveFolderLabel,
            effectiveWifiOnly,
            target.isPrivateTab,
            target.stagedFilePath,
            target.requestHeaders["User-Agent"],
            target.requestHeaders["Referer"],
            target.requestHeaders["Cookie"]
        )
        onSuccess()
        coroutineScope.launch {
            snackbarHostState.showSnackbar("Download queued: $fileName")
        }
        return
    }

    onStart()
    coroutineScope.launch {
        val result = feature.exportImage(
            ImageExportRequest(
                sourceUrl = target.url,
                suggestedFileName = fileName,
                sourceMimeType = target.mimeType,
                stagedFilePath = target.stagedFilePath,
                requestHeaders = target.requestHeaders,
                isPrivateTab = target.isPrivateTab,
                config = config
            )
        )
        result.onSuccess { exported ->
            val inputStaged = target.stagedFilePath
            if (!inputStaged.isNullOrBlank() && inputStaged != exported.stagedFile.absolutePath) {
                launch(Dispatchers.IO) { DownloadFolderHelper.deleteStagingFiles(inputStaged) }
            }
            val safeEnqueueUrl = if (DownloadUriHelper.isDataUrl(target.url)) {
                "${DownloadUriHelper.STAGED_DATA_URI_PREFIX}${exported.stagedFile.name}"
            } else {
                target.url
            }
            onEnqueueDownload(
                safeEnqueueUrl,
                exported.outputFileName,
                exported.mimeType,
                1,
                effectiveFolderUri,
                effectiveFolderLabel,
                effectiveWifiOnly,
                target.isPrivateTab,
                exported.stagedFile.absolutePath,
                target.requestHeaders["User-Agent"],
                target.requestHeaders["Referer"],
                target.requestHeaders["Cookie"]
            )
            onSuccess()
            snackbarHostState.showSnackbar(
                context.getString(
                    R.string.image_export_success,
                    exported.outputFileName,
                    exported.width,
                    exported.height
                )
            )
        }.onFailure { err ->
            val message = err.message?.takeIf { it.isNotBlank() } ?: "Image conversion failed"
            if (discardInputStagingOnError && !target.stagedFilePath.isNullOrBlank()) {
                launch(Dispatchers.IO) { DownloadFolderHelper.deleteStagingFiles(target.stagedFilePath) }
            }
            onFailure(message)
        }
    }
}

/**
 * Self-contained modal host for [ImageExportSheet], managing progress, error state,
 * and staging-file cleanup on cancellation.
 */
@Composable
fun ImageExportSheetHost(
    context: Context,
    feature: ImageExportFeature?,
    target: ImageExportSheetTarget?,
    preferences: BrowserPreferences,
    coroutineScope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
    onEnqueueDownload: ImageEnqueueCallback,
    onDismiss: () -> Unit
) {
    if (feature == null || target == null) return

    var isProcessing by remember(target) { mutableStateOf(false) }
    var errorMessage by remember(target) { mutableStateOf<String?>(null) }

    ImageExportSheet(
        imageUrl = target.url,
        initialFileName = target.fileName,
        sourceMimeType = target.mimeType,
        presets = feature.presets,
        initialConfig = target.initialConfig,
        isPrivateTab = target.isPrivateTab,
        isProcessing = isProcessing,
        errorMessage = errorMessage,
        onExportDownload = { outputFileName, config ->
            errorMessage = null
            launchImageExportDownload(
                context = context,
                feature = feature,
                target = target,
                fileName = outputFileName,
                config = config,
                preferences = preferences,
                coroutineScope = coroutineScope,
                snackbarHostState = snackbarHostState,
                onEnqueueDownload = onEnqueueDownload,
                onStart = { isProcessing = true },
                onSuccess = {
                    isProcessing = false
                    onDismiss()
                },
                onFailure = { msg ->
                    isProcessing = false
                    errorMessage = msg
                },
                discardInputStagingOnError = false
            )
        },
        onDismiss = {
            if (isProcessing) return@ImageExportSheet
            val staged = target.stagedFilePath
            if (!staged.isNullOrBlank()) {
                coroutineScope.launch(Dispatchers.IO) { DownloadFolderHelper.deleteStagingFiles(staged) }
            }
            onDismiss()
        }
    )
}
