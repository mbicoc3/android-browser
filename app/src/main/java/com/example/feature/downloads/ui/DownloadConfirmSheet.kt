package com.example.feature.downloads.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.network.NetworkClientFactory
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetHairlineDivider
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSheetPrimaryButton
import com.example.core.ui.components.OrbitSheetSecondaryButton
import com.example.core.ui.components.OrbitSheetSegmentPill
import com.example.core.ui.components.OrbitSheetStatusPill
import com.example.core.ui.components.OrbitSheetSwitchRow
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.feature.downloads.engine.ChunkedDownloadEngine
import com.example.feature.downloads.engine.DownloadFolderHelper
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.model.DownloadProbeResult
import com.example.feature.imageexport.ImageExportFeature
import com.example.feature.imageexport.model.ImageExportConfig
import com.example.feature.imageexport.ui.ImageExportPresetStrip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun DownloadConfirmSheet(
    initialUrl: String,
    initialFileName: String,
    initialMimeType: String?,
    preferences: BrowserPreferences,
    allowEditingUrl: Boolean = false,
    stagedFilePath: String? = null,
    knownSizeBytes: Long = -1L,
    requestHeaders: Map<String, String> = emptyMap(),
    onFolderPicked: (Uri) -> Unit,
    onConfirmBeforeDownloadChanged: (Boolean) -> Unit,
    onConfirmStart: (
        url: String,
        fileName: String,
        mimeType: String?,
        chunkCount: Int,
        folderUri: String,
        folderLabel: String,
        wifiOnly: Boolean
    ) -> Unit,
    imageExportFeature: ImageExportFeature? = null,
    selectedImageConfig: ImageExportConfig = ImageExportConfig(),
    onImageConfigChanged: (ImageExportConfig) -> Unit = {},
    onOpenCustomImageExport: ((
        url: String,
        fileName: String,
        mimeType: String?,
        config: ImageExportConfig,
        folderUri: String,
        folderLabel: String,
        wifiOnly: Boolean
    ) -> Unit)? = null,
    onConfirmImageExport: ((
        url: String,
        fileName: String,
        mimeType: String?,
        config: ImageExportConfig,
        folderUri: String,
        folderLabel: String,
        wifiOnly: Boolean
    ) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var urlText by remember(initialUrl) { mutableStateOf(initialUrl) }
    var fileNameText by remember(initialUrl, initialFileName) {
        mutableStateOf(
            if (initialFileName.isNotBlank()) {
                initialFileName
            } else if (initialUrl.isNotBlank()) {
                DownloadUriHelper.safeGuessFileName(initialUrl, null, initialMimeType)
            } else {
                ""
            }
        )
    }
    var userEditedName by remember { mutableStateOf(false) }
    var selectedChunks by remember(preferences.downloadChunkCount) {
        mutableIntStateOf(preferences.downloadChunkCount.coerceIn(1, 8))
    }
    var folderUri by remember(preferences.downloadFolderUri) { mutableStateOf(preferences.downloadFolderUri) }
    var folderLabel by remember(preferences.downloadFolderLabel) { mutableStateOf(preferences.downloadFolderLabel) }
    var wifiOnly by remember(preferences.downloadWifiOnly) { mutableStateOf(preferences.downloadWifiOnly) }
    var askBeforeDownload by remember(preferences.confirmBeforeDownload) {
        mutableStateOf(preferences.confirmBeforeDownload)
    }
    val latestImageConfig = rememberUpdatedState(selectedImageConfig)

    var probeResult by remember(initialUrl, stagedFilePath, knownSizeBytes) {
        mutableStateOf<DownloadProbeResult?>(null)
    }
    var isProbing by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { pickedUri ->
        if (pickedUri != null) {
            DownloadFolderHelper.persistTreePermission(context, pickedUri)
            folderUri = pickedUri.toString()
            folderLabel = DownloadFolderHelper.parseFolderDisplayName(pickedUri)
            onFolderPicked(pickedUri)
        }
    }

    LaunchedEffect(urlText, stagedFilePath, knownSizeBytes) {
        val trimmed = urlText.trim()
        if (!stagedFilePath.isNullOrBlank()) {
            val resolvedMime = initialMimeType?.substringBefore(';')?.trim()?.ifBlank { null }
                ?: "application/octet-stream"
            probeResult = DownloadProbeResult(
                url = trimmed,
                totalBytes = knownSizeBytes,
                supportsRanges = false,
                mimeType = resolvedMime,
                suggestedFileName = fileNameText.takeIf { it.isNotBlank() },
                probedSuccessfully = true
            )
            isProbing = false
            return@LaunchedEffect
        }
        if (DownloadUriHelper.isDataUrl(trimmed)) {
            val resolvedMime = initialMimeType?.substringBefore(';')?.trim()?.ifBlank { null }
                ?: DownloadUriHelper.extractDataUriMimeType(trimmed)
            probeResult = DownloadProbeResult(
                url = trimmed,
                totalBytes = knownSizeBytes,
                supportsRanges = false,
                mimeType = resolvedMime,
                suggestedFileName = fileNameText.takeIf { it.isNotBlank() },
                probedSuccessfully = true
            )
            isProbing = false
            return@LaunchedEffect
        }
        if (!DownloadUriHelper.isHttpUrl(trimmed)) {
            probeResult = null
            isProbing = false
            return@LaunchedEffect
        }
        if (allowEditingUrl) {
            delay(250L)
        }
        isProbing = true
        val result = withContext(Dispatchers.IO) {
            DownloadFolderHelper.probeRemoteFile(
                client = NetworkClientFactory.sharedProbeOkHttpClient,
                url = trimmed,
                fallbackMime = initialMimeType,
                headers = requestHeaders
            )
        }
        probeResult = result
        isProbing = false
        if (!userEditedName) {
            val resolved = result.suggestedFileName?.takeIf { it.isNotBlank() }
                ?: DownloadUriHelper.safeGuessFileName(trimmed, null, result.mimeType)
            if (resolved.isNotBlank()) {
                val activeFmt = latestImageConfig.value.format
                fileNameText = if (
                    imageExportFeature != null &&
                    imageExportFeature.isImageDownload(trimmed, result.mimeType) &&
                    activeFmt != com.example.feature.imageexport.model.ImageOutputFormat.ORIGINAL
                ) {
                    imageExportFeature.suggestedOutputFileName(
                        baseFileName = resolved,
                        sourceMimeType = result.mimeType,
                        format = activeFmt
                    )
                } else {
                    resolved
                }
            }
        }
    }

    val isValidUrl = DownloadUriHelper.isSupportedDownloadUrl(urlText) || !stagedFilePath.isNullOrBlank()
    val displayUrl = remember(urlText) { DownloadUriHelper.formatDisplayUrlForSheet(urlText) }
    val effectiveMime = probeResult?.mimeType ?: initialMimeType
    val isAnyImageTarget = remember(urlText, effectiveMime, fileNameText) {
        DownloadUriHelper.isImageDownloadTarget(urlText.trim(), effectiveMime, fileNameText.trim())
    }
    val isImageTarget = remember(imageExportFeature, urlText, effectiveMime) {
        imageExportFeature != null && imageExportFeature.isImageDownload(urlText.trim(), effectiveMime)
    }

    val currentProbe = probeResult
    val resolvedKnownBytes = currentProbe?.totalBytes?.takeIf { it > 0L } ?: knownSizeBytes
    val probeConfirmedDirect = currentProbe?.probedSuccessfully == true && (
        !currentProbe.supportsRanges ||
            currentProbe.totalBytes < ChunkedDownloadEngine.MIN_CHUNKED_SIZE_BYTES
        )
    val isDirectOnly = isAnyImageTarget ||
        (resolvedKnownBytes in 1L until ChunkedDownloadEngine.MIN_CHUNKED_SIZE_BYTES) ||
        probeConfirmedDirect
    val assumedSupportsRanges = if (currentProbe?.probedSuccessfully == true) {
        currentProbe.supportsRanges
    } else {
        true
    }
    val hasChunkableSize = !isDirectOnly && resolvedKnownBytes >= ChunkedDownloadEngine.MIN_CHUNKED_SIZE_BYTES
    val smartChunkCount = when {
        isDirectOnly -> 1
        hasChunkableSize -> ChunkedDownloadEngine.resolveSmartChunkCount(
            totalBytes = resolvedKnownBytes,
            requestedMaxChunks = selectedChunks,
            isImageTarget = isAnyImageTarget,
            supportsRanges = assumedSupportsRanges
        )
        else -> selectedChunks
    }

    OrbitModalBottomSheet(onDismissRequest = onDismiss) {
        OrbitSheetHeader(
            title = stringResource(R.string.downloads_confirm_title),
            subtitle = if (isValidUrl) buildProbeSummary(isProbing, probeResult).takeIf { it.isNotBlank() } else null,
            icon = Icons.Outlined.Download,
            trailing = {
                OrbitSheetStatusPill(
                    text = if (isDirectOnly || smartChunkCount <= 1) {
                        stringResource(R.string.downloads_direct_badge)
                    } else {
                        "${smartChunkCount}x"
                    }
                )
            }
        )

        if (allowEditingUrl) {
            OrbitTextField(
                value = urlText,
                onValueChange = { urlText = it },
                label = "Direct File URL (https://...)",
                singleLine = true,
                modifier = Modifier.testTag("download_confirm_url_input")
            )
        } else {
            OrbitSheetPanel {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = displayUrl,
                        style = OrbitMonoStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildProbeSummary(isProbing, probeResult),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        OrbitTextField(
            value = fileNameText,
            onValueChange = {
                userEditedName = true
                fileNameText = it
            },
            label = "File Name",
            singleLine = true,
            modifier = Modifier.testTag("download_confirm_filename_input")
        )

        if (isImageTarget && imageExportFeature != null) {
            ImageExportPresetStrip(
                presets = imageExportFeature.presets,
                selectedConfig = selectedImageConfig,
                onSelectPreset = { preset ->
                    val nextConfig = preset.toConfig()
                    onImageConfigChanged(nextConfig)
                    if (!userEditedName) {
                        val base = fileNameText.trim().ifBlank {
                            DownloadUriHelper.safeGuessFileName(urlText.trim(), null, effectiveMime)
                        }
                        fileNameText = imageExportFeature.suggestedOutputFileName(
                            baseFileName = base,
                            sourceMimeType = effectiveMime,
                            format = nextConfig.format
                        )
                    }
                },
                onOpenCustom = {
                    val base = fileNameText.trim().ifBlank {
                        DownloadUriHelper.safeGuessFileName(urlText.trim(), null, effectiveMime)
                    }
                    onOpenCustomImageExport?.invoke(
                        urlText.trim(),
                        base,
                        effectiveMime,
                        selectedImageConfig,
                        folderUri,
                        folderLabel,
                        wifiOnly
                    )
                }
            )
        }

        OrbitSheetPanel {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.downloads_folder_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium)
                        )
                        Text(
                            text = folderLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OrbitSheetSecondaryButton(
                    text = "Change",
                    onClick = { folderPicker.launch(null) },
                    modifier = Modifier.testTag("download_confirm_folder_button")
                )
            }
        }

        if (!isDirectOnly) {
            OrbitSheetPanel {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.downloads_chunks_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium)
                            )
                            Text(
                                text = if (hasChunkableSize && smartChunkCount < selectedChunks) {
                                    stringResource(
                                        R.string.downloads_chunks_smart_capped,
                                        smartChunkCount,
                                        selectedChunks
                                    )
                                } else {
                                    stringResource(R.string.downloads_chunks_smart_hint)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(1, 2, 4, 6, 8).forEach { count ->
                            OrbitSheetSegmentPill(
                                label = "${count}x",
                                selected = selectedChunks == count,
                                onClick = { selectedChunks = count },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("download_confirm_chunk_$count")
                            )
                        }
                    }
                }
            }
        }

        OrbitSheetPanel {
            OrbitSheetSwitchRow(
                title = stringResource(R.string.downloads_wifi_only),
                icon = Icons.Outlined.Wifi,
                checked = wifiOnly,
                onCheckedChange = { wifiOnly = it },
                testTag = "download_confirm_wifi_switch"
            )
            OrbitSheetHairlineDivider()
            OrbitSheetSwitchRow(
                title = stringResource(R.string.downloads_confirm_toggle),
                icon = Icons.Outlined.Download,
                checked = askBeforeDownload,
                onCheckedChange = {
                    askBeforeDownload = it
                    onConfirmBeforeDownloadChanged(it)
                },
                testTag = "download_confirm_ask_switch"
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitSheetPrimaryButton(
                text = if (isImageTarget && selectedImageConfig.requiresProcessing && onConfirmImageExport != null) {
                    stringResource(R.string.image_export_action_download)
                } else {
                    stringResource(R.string.downloads_confirm_start)
                },
                icon = Icons.Outlined.Download,
                enabled = isValidUrl,
                onClick = {
                    val finalUrl = urlText.trim()
                    val resolvedName = fileNameText.trim().ifBlank {
                        DownloadUriHelper.safeGuessFileName(
                            url = finalUrl,
                            contentDisposition = null,
                            mimeType = effectiveMime
                        )
                    }
                    if (isImageTarget && selectedImageConfig.requiresProcessing && onConfirmImageExport != null) {
                        onConfirmImageExport(
                            finalUrl,
                            resolvedName,
                            effectiveMime,
                            selectedImageConfig,
                            folderUri,
                            folderLabel,
                            wifiOnly
                        )
                    } else {
                        onConfirmStart(
                            finalUrl,
                            resolvedName,
                            effectiveMime,
                            smartChunkCount,
                            folderUri,
                            folderLabel,
                            wifiOnly
                        )
                    }
                },
                modifier = Modifier
                    .weight(2f)
                    .testTag("download_confirm_start_button")
            )
        }
    }
}

private fun buildProbeSummary(isProbing: Boolean, result: DownloadProbeResult?): String {
    if (isProbing) return "Checking..."
    if (result == null || !result.probedSuccessfully) return ""
    val sizeStr = if (result.totalBytes > 0L) FormatUtils.formatByteSize(result.totalBytes) else "Unknown size"
    return "$sizeStr · ${result.mimeType}"
}
