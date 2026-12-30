package com.example.feature.downloads.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Downloading
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.database.entity.DownloadEntity
import com.example.core.database.entity.DownloadStatus
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.downloads.engine.DownloadOpenHelper

@Composable
fun DownloadItemCard(
    item: DownloadEntity,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val status = runCatching { DownloadStatus.valueOf(item.status) }.getOrDefault(DownloadStatus.QUEUED)

    OrbitSurfaceCard(
        onClick = if (status == DownloadStatus.COMPLETED) onOpen else null,
        modifier = Modifier.testTag("download_card_${item.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = resolveDownloadIcon(status, item.fileName, item.mimeType),
                    contentDescription = null,
                    tint = when (status) {
                        DownloadStatus.COMPLETED -> MaterialTheme.colorScheme.onSurface
                        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                        DownloadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildTelemetryLine(item, status),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status == DownloadStatus.FAILED && item.errorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                OrbitBadgeChip(text = status.name)
            }

            if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED || status == DownloadStatus.PAUSED) {
                if (item.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { (item.bytesDownloaded.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                    )
                } else if (status != DownloadStatus.PAUSED) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.targetFolderLabel.ifBlank { "Downloads (Default)" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (status) {
                        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> {
                            IconButton(
                                onClick = onPause,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_pause_${item.id}")
                            ) {
                                Icon(Icons.Outlined.Pause, contentDescription = stringResource(R.string.downloads_pause))
                            }
                            IconButton(
                                onClick = onCancel,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_cancel_${item.id}")
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_cancel))
                            }
                        }
                        DownloadStatus.PAUSED -> {
                            IconButton(
                                onClick = onResume,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_resume_${item.id}")
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = stringResource(R.string.downloads_resume))
                            }
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_delete_${item.id}")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.action_delete))
                            }
                        }
                        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                            IconButton(
                                onClick = onRetry,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_retry_${item.id}")
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.action_retry))
                            }
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_delete_${item.id}")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.action_delete))
                            }
                        }
                        DownloadStatus.COMPLETED -> {
                            IconButton(
                                onClick = onShare,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_share_${item.id}")
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.downloads_share))
                            }
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("download_delete_${item.id}")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.action_delete))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveDownloadIcon(status: DownloadStatus, fileName: String, mimeType: String): ImageVector {
    if (status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED) return Icons.Outlined.ErrorOutline
    if (status == DownloadStatus.PAUSED) return Icons.Outlined.PauseCircleOutline
    if (status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING) return Icons.Outlined.Downloading

    val effectiveMime = DownloadOpenHelper.resolveEffectiveMimeType(fileName = fileName, storedMime = mimeType)
    val ext = DownloadOpenHelper.extractExtension(fileName)
    return when {
        effectiveMime == DownloadOpenHelper.MIME_XPI || ext == "xpi" -> Icons.Outlined.Extension
        effectiveMime == DownloadOpenHelper.MIME_APK || ext == "apk" -> Icons.Outlined.Android
        effectiveMime.startsWith("image/") -> Icons.Outlined.Image
        effectiveMime.startsWith("video/") -> Icons.Outlined.VideoFile
        effectiveMime.startsWith("audio/") -> Icons.Outlined.AudioFile
        effectiveMime.contains("zip") || effectiveMime.contains("rar") ||
            effectiveMime.contains("7z") || effectiveMime.contains("gzip") ||
            effectiveMime.contains("tar") || effectiveMime.contains("bzip") ||
            effectiveMime.contains("xz") -> Icons.Outlined.FolderZip
        effectiveMime.contains("pdf") || effectiveMime.contains("epub") ||
            effectiveMime.startsWith("text/") || effectiveMime.contains("word") ||
            effectiveMime.contains("excel") || effectiveMime.contains("spreadsheet") ||
            effectiveMime.contains("powerpoint") || effectiveMime.contains("presentation") ||
            effectiveMime.contains("opendocument") || effectiveMime.contains("json") ||
            effectiveMime.contains("xml") || effectiveMime.contains("rtf") -> Icons.Outlined.Description
        else -> Icons.Outlined.DownloadDone
    }
}

private fun buildTelemetryLine(item: DownloadEntity, status: DownloadStatus): String {
    val sizePart = if (item.totalBytes > 0L) {
        "${FormatUtils.formatByteSize(item.bytesDownloaded)} / ${FormatUtils.formatByteSize(item.totalBytes)}"
    } else {
        FormatUtils.formatByteSize(item.bytesDownloaded)
    }

    return when (status) {
        DownloadStatus.DOWNLOADING -> {
            val parts = mutableListOf(sizePart)
            if (item.speedBytesPerSec > 0L) {
                parts.add("${FormatUtils.formatByteSize(item.speedBytesPerSec)}/s")
                if (item.totalBytes > item.bytesDownloaded) {
                    val remainingSec = (item.totalBytes - item.bytesDownloaded) / item.speedBytesPerSec
                    parts.add(formatEta(remainingSec))
                }
            }
            if (item.chunkCount > 1 && item.supportsRanges) {
                parts.add("${item.chunkCount}x chunks")
            }
            parts.joinToString(" · ")
        }
        DownloadStatus.QUEUED -> {
            val modeLabel = if (item.chunkCount > 1) "${item.chunkCount}x chunks" else "Direct"
            val prefix = if (item.wifiOnly) "Waiting for Wi-Fi" else "Queued"
            if (item.totalBytes > 0L) {
                "$prefix · ${FormatUtils.formatByteSize(item.totalBytes)} · $modeLabel"
            } else {
                "$prefix · $modeLabel"
            }
        }
        DownloadStatus.PAUSED -> "Paused · $sizePart"
        DownloadStatus.COMPLETED -> {
            val doneSize = FormatUtils.formatByteSize(
                item.totalBytes.takeIf { it > 0L } ?: item.bytesDownloaded
            )
            val chunkInfo = if (item.chunkCount > 1 && item.supportsRanges) " · ${item.chunkCount}x chunks" else ""
            "$doneSize$chunkInfo"
        }
        DownloadStatus.FAILED -> item.errorMessage ?: "Download failed"
        DownloadStatus.CANCELLED -> "Cancelled"
    }
}

private fun formatEta(seconds: Long): String = when {
    seconds < 60L -> "${seconds}s left"
    seconds < 3600L -> "${seconds / 60}m ${seconds % 60}s left"
    else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m left"
}
