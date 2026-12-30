package com.example.feature.media.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaKind
import com.example.feature.media.model.MediaQualityOption
import com.example.feature.media.model.MediaTransferState

@Composable
internal fun MediaDetectorRow(
    item: DetectedMediaItem,
    index: Int,
    transferState: MediaTransferState,
    onSelectQuality: (String) -> Unit,
    onDownloadClick: () -> Unit,
    onCancelClick: () -> Unit,
    onConvertClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = OrbitTheme.palette
    val selected = item.selectedOption
    val isVideo = item.kind == MediaKind.VIDEO

    OrbitSurfaceCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("media_item_card_$index")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm),
                verticalAlignment = Alignment.Top
            ) {
                // Thumbnail preview
                Box(
                    modifier = Modifier
                        .size(width = 84.dp, height = 64.dp)
                        .clip(OrbitShapeTokens.Control)
                        .background(palette.tile),
                    contentAlignment = Alignment.Center
                ) {
                    if (!item.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = stringResource(R.string.media_detector_thumbnail_desc),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (isVideo) Icons.Outlined.Movie else Icons.Outlined.Image,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Title + metadata badges
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                ) {
                    Text(
                        text = item.title,
                        style = OrbitTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        OrbitBadgeChip(
                            text = if (isVideo) MediaKind.VIDEO.label else MediaKind.IMAGE.label,
                            isSubtle = true
                        )
                        if (selected.isBest) {
                            OrbitBadgeChip(
                                text = stringResource(R.string.media_detector_best_badge),
                                accentColor = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (selected.requiresMux) {
                            OrbitBadgeChip(
                                text = stringResource(R.string.media_detector_audio_video_badge),
                                accentColor = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        OrbitBadgeChip(
                            text = selected.label,
                            isSubtle = true
                        )
                    }
                }
            }

            // Quality option chips when multiple resolutions/formats are available
            if (item.options.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item.options.forEachIndexed { optIdx, option ->
                        QualityChoiceChip(
                            option = option,
                            selected = option.id == selected.id,
                            onClick = { onSelectQuality(option.id) },
                            modifier = Modifier.testTag("media_quality_chip_${index}_$optIdx")
                        )
                    }
                }
            }

            // Transfer status or primary action row
            when (transferState) {
                is MediaTransferState.Preparing -> {
                    ProgressStatusRow(
                        status = transferState.status,
                        progress = null,
                        onCancelClick = onCancelClick,
                        index = index
                    )
                }
                is MediaTransferState.Downloading -> {
                    ProgressStatusRow(
                        status = transferState.status,
                        progress = transferState.progress,
                        onCancelClick = onCancelClick,
                        index = index
                    )
                }
                is MediaTransferState.Muxing -> {
                    ProgressStatusRow(
                        status = transferState.status,
                        progress = transferState.progress,
                        onCancelClick = onCancelClick,
                        index = index
                    )
                }
                is MediaTransferState.Queued -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "${stringResource(R.string.media_detector_queued_label)}: ${transferState.fileName}",
                                style = OrbitTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                is MediaTransferState.Failed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = transferState.message,
                            style = OrbitTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = OrbitSpacing.xs)
                        )
                        OrbitSecondaryButton(
                            text = stringResource(R.string.media_detector_retry),
                            icon = Icons.Outlined.Refresh,
                            onClick = onDownloadClick,
                            contentPadding = PaddingValues(horizontal = OrbitSpacing.sm),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("media_retry_button_$index")
                        )
                    }
                }
                MediaTransferState.Idle -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (item.kind == MediaKind.IMAGE && onConvertClick != null) {
                            OrbitSecondaryButton(
                                text = stringResource(R.string.image_export_media_action),
                                icon = Icons.Outlined.AutoFixHigh,
                                onClick = onConvertClick,
                                contentPadding = PaddingValues(horizontal = OrbitSpacing.sm),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("media_convert_button_$index")
                            )
                        }
                        OrbitPrimaryButton(
                            text = stringResource(R.string.media_detector_download_action),
                            icon = Icons.Outlined.Download,
                            onClick = onDownloadClick,
                            contentPadding = PaddingValues(horizontal = OrbitSpacing.md),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("media_download_button_$index")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QualityChoiceChip(
    option: MediaQualityOption,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = OrbitTheme.palette
    val container = if (selected) palette.activeFill else palette.canvas
    val border = BorderStroke(
        width = if (selected) OrbitBorders.SelectedCard else OrbitBorders.Divider,
        color = if (selected) MaterialTheme.colorScheme.primary else palette.hairline
    )
    val contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = OrbitShapeTokens.Control,
        color = container,
        border = border,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(OrbitShapeTokens.Control)
            .clickable(onClick = onClick)
    ) {
        Text(
            text = if (option.isBest) "${option.label} ★" else option.label,
            style = OrbitTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xs)
        )
    }
}

@Composable
private fun ProgressStatusRow(
    status: String,
    progress: Float?,
    onCancelClick: () -> Unit,
    index: Int
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = status,
                style = OrbitTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(OrbitSpacing.xs))
        IconButton(
            onClick = onCancelClick,
            modifier = Modifier.testTag("media_cancel_button_$index")
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.media_detector_cancel),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
