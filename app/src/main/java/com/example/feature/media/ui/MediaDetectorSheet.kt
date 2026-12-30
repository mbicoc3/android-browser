package com.example.feature.media.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaDetectionState
import com.example.feature.media.model.MediaFilterMode
import com.example.feature.media.model.MediaKind
import com.example.feature.media.model.MediaTransferState

/**
 * Modular, theme-aware modal bottom sheet for detecting & downloading best-quality
 * videos and images from the active tab.
 */
@Composable
fun MediaDetectorSheet(
    state: MediaDetectionState,
    filterMode: MediaFilterMode,
    transferStates: Map<String, MediaTransferState>,
    isPrivateTab: Boolean,
    batchQueueing: Boolean,
    onSelectFilter: (MediaFilterMode) -> Unit,
    onSelectQuality: (itemId: String, optionId: String) -> Unit,
    onDownloadItem: (DetectedMediaItem) -> Unit,
    onCancelItem: (itemId: String) -> Unit,
    onDownloadAllImages: () -> Unit,
    onRescan: () -> Unit,
    onConvertImage: ((DetectedMediaItem) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = false,
        modifier = Modifier.testTag("media_detector_sheet")
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(R.string.media_detector_title),
                    style = OrbitTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val platformLabel = when (state) {
                    is MediaDetectionState.Scanning -> state.platformLabel
                    is MediaDetectionState.Ready -> state.platformLabel
                    else -> null
                }
                if (!platformLabel.isNullOrBlank()) {
                    OrbitBadgeChip(text = platformLabel, isSubtle = true)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onRescan,
                    enabled = state !is MediaDetectionState.Scanning,
                    modifier = Modifier.testTag("media_detector_rescan")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.media_detector_rescan),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("media_detector_close")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.media_detector_close_desc),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (isPrivateTab) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = stringResource(R.string.media_detector_private_note),
                    style = OrbitTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        when (state) {
            MediaDetectionState.Idle,
            is MediaDetectionState.Scanning -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .testTag("media_detector_scanning_view"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                        Text(
                            text = stringResource(R.string.media_detector_scanning),
                            style = OrbitTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is MediaDetectionState.Unsupported -> {
                OrbitEmptyState(
                    title = stringResource(R.string.media_detector_unsupported_title),
                    subtitle = state.reason,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("media_detector_unsupported_view")
                )
            }

            is MediaDetectionState.Error -> {
                OrbitEmptyState(
                    title = stringResource(R.string.media_detector_error_title),
                    subtitle = state.message,
                    actionLabel = stringResource(R.string.media_detector_rescan),
                    onActionClick = onRescan,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("media_detector_error_view")
                )
            }

            is MediaDetectionState.Ready -> {
                val videoCount = remember(state.items) { state.items.count { it.kind == MediaKind.VIDEO } }
                val imageCount = remember(state.items) { state.items.count { it.kind == MediaKind.IMAGE } }
                val filteredItems = remember(state.items, filterMode) {
                    when (filterMode) {
                        MediaFilterMode.ALL -> state.items
                        MediaFilterMode.VIDEOS -> state.items.filter { it.kind == MediaKind.VIDEO }
                        MediaFilterMode.IMAGES -> state.items.filter { it.kind == MediaKind.IMAGE }
                    }
                }

                if (state.drmItemsSkipped > 0) {
                    OrbitBadgeChip(
                        text = stringResource(R.string.media_detector_drm_skipped_note, state.drmItemsSkipped),
                        isSubtle = true
                    )
                }

                if (state.items.isEmpty()) {
                    OrbitEmptyState(
                        title = stringResource(R.string.media_detector_empty_title),
                        subtitle = stringResource(R.string.media_detector_empty_subtitle),
                        actionLabel = stringResource(R.string.media_detector_rescan),
                        onActionClick = onRescan,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("media_detector_empty_view")
                    )
                } else {
                    // Filter chips + optional batch download button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChipPill(
                            label = "${stringResource(R.string.media_detector_filter_all)} (${state.items.size})",
                            selected = filterMode == MediaFilterMode.ALL,
                            onClick = { onSelectFilter(MediaFilterMode.ALL) },
                            modifier = Modifier.testTag("media_filter_all")
                        )
                        if (videoCount > 0) {
                            FilterChipPill(
                                label = "${stringResource(R.string.media_detector_filter_videos)} ($videoCount)",
                                selected = filterMode == MediaFilterMode.VIDEOS,
                                onClick = { onSelectFilter(MediaFilterMode.VIDEOS) },
                                modifier = Modifier.testTag("media_filter_videos")
                            )
                        }
                        if (imageCount > 0) {
                            FilterChipPill(
                                label = "${stringResource(R.string.media_detector_filter_images)} ($imageCount)",
                                selected = filterMode == MediaFilterMode.IMAGES,
                                onClick = { onSelectFilter(MediaFilterMode.IMAGES) },
                                modifier = Modifier.testTag("media_filter_images")
                            )
                        }
                    }

                    if (imageCount >= 2 && filterMode != MediaFilterMode.VIDEOS) {
                        OrbitSecondaryButton(
                            text = stringResource(R.string.media_detector_download_all_images, imageCount),
                            icon = Icons.Outlined.DownloadForOffline,
                            isLoading = batchQueueing,
                            onClick = onDownloadAllImages,
                            contentPadding = PaddingValues(horizontal = OrbitSpacing.md),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("media_download_all_images")
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 420.dp)
                            .testTag("media_detector_list"),
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                        contentPadding = PaddingValues(bottom = OrbitSpacing.sm)
                    ) {
                        itemsIndexed(
                            items = filteredItems,
                            key = { _, item -> item.id }
                        ) { idx, item ->
                            MediaDetectorRow(
                                item = item,
                                index = idx,
                                transferState = transferStates[item.id] ?: MediaTransferState.Idle,
                                onSelectQuality = { optId -> onSelectQuality(item.id, optId) },
                                onDownloadClick = { onDownloadItem(item) },
                                onCancelClick = { onCancelItem(item.id) },
                                onConvertClick = if (onConvertImage != null) { { onConvertImage(item) } } else null
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(OrbitSpacing.xxs))
                }
            }
        }
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = OrbitTheme.palette
    Surface(
        shape = OrbitShapeTokens.Control,
        color = if (selected) palette.activeFill else palette.panel,
        border = BorderStroke(
            width = if (selected) OrbitBorders.SelectedCard else OrbitBorders.Divider,
            color = if (selected) MaterialTheme.colorScheme.primary else palette.hairline
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(OrbitShapeTokens.Control)
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = OrbitTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xs)
        )
    }
}
