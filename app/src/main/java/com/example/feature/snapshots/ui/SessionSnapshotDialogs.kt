package com.example.feature.snapshots.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AddToQueue
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RestorePage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetActionRow
import com.example.core.ui.components.OrbitSheetHairlineDivider
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.snapshots.model.SessionSnapshotModel

@Composable
internal fun CreateOrRenameSnapshotDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var nameInput by remember(initialName) { mutableStateOf(initialName) }

    OrbitDialog(
        onDismissRequest = onDismiss,
        title = title,
        icon = Icons.Rounded.BookmarkAdd,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = confirmLabel,
                enabled = nameInput.isNotBlank(),
                onClick = { onConfirm(nameInput.trim()) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("snapshot_dialog_confirm")
            )
        }
    ) {
        OrbitTextField(
            value = nameInput,
            onValueChange = { nameInput = it },
            label = stringResource(R.string.snapshots_field_name),
            modifier = Modifier.testTag("snapshot_name_input")
        )
    }
}

@Composable
internal fun ClearSnapshotsConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    OrbitDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.snapshots_clear_all_title),
        icon = Icons.Rounded.DeleteOutline,
        isDestructive = true,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.action_clear),
                isDestructive = true,
                onClick = onConfirm,
                modifier = Modifier
                    .weight(1f)
                    .testTag("snapshots_clear_all_confirm")
            )
        }
    ) {}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SnapshotDetailSheet(
    snapshot: SessionSnapshotModel,
    canUpdateFromLive: Boolean,
    onRestoreReplace: () -> Unit,
    onRestoreMerge: () -> Unit,
    onUpdateWithCurrent: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onOpenSingleTab: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val groupByKey = remember(snapshot.id, snapshot.payload.groups) {
        snapshot.payload.groups.associateBy { it.groupKey }
    }

    OrbitModalBottomSheet(onDismissRequest = onDismiss) {
        OrbitSheetHeader(
            title = snapshot.name,
            icon = Icons.Rounded.RestorePage
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OrbitBadgeChip(text = stringResource(R.string.snapshots_tabs_badge, snapshot.tabCount))
            if (snapshot.groupCount > 0) {
                OrbitBadgeChip(text = stringResource(R.string.snapshots_groups_badge, snapshot.groupCount))
            }
            snapshot.payload.groups.forEach { group ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(group.colorHex))
                    )
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        OrbitSheetPanel {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp, max = 230.dp)
                    .testTag("snapshot_detail_tabs_list")
            ) {
                items(
                    items = snapshot.payload.tabs,
                    key = { "${it.url}_${it.title}_${it.groupKey.orEmpty()}" }
                ) { tabEntry ->
                    val group = tabEntry.groupKey?.let { groupByKey[it] }
                    val hostLabel = remember(tabEntry.url) {
                        if (UrlUtils.isStartPage(tabEntry.url)) "Start Page"
                        else UrlUtils.extractHost(tabEntry.url).ifBlank { tabEntry.url }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (group != null) Color(group.colorHex).copy(alpha = 0.22f)
                                    else MaterialTheme.colorScheme.surfaceVariant
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (UrlUtils.isStartPage(tabEntry.url)) Icons.Rounded.Tab else Icons.Rounded.Public,
                                contentDescription = null,
                                tint = if (group != null) Color(group.colorHex) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tabEntry.title,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = hostLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OrbitActionPill(
                            label = stringResource(R.string.action_open),
                            leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                            onClick = { onOpenSingleTab(tabEntry.url) }
                        )
                    }
                    OrbitSheetHairlineDivider(insetStart = false)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            OrbitSecondaryButton(
                text = stringResource(R.string.snapshots_restore_merge),
                icon = Icons.Rounded.AddToQueue,
                onClick = onRestoreMerge,
                modifier = Modifier
                    .weight(1f)
                    .testTag("snapshot_detail_merge")
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.snapshots_restore_replace),
                icon = Icons.Rounded.RestorePage,
                onClick = onRestoreReplace,
                modifier = Modifier
                    .weight(1f)
                    .testTag("snapshot_detail_replace")
            )
        }

        OrbitSheetPanel {
            if (canUpdateFromLive) {
                OrbitSheetActionRow(
                    title = stringResource(R.string.snapshots_update_current),
                    icon = Icons.Rounded.Sync,
                    onClick = onUpdateWithCurrent,
                    modifier = Modifier.testTag("snapshot_detail_update")
                )
                OrbitSheetHairlineDivider()
            }
            OrbitSheetActionRow(
                title = stringResource(R.string.action_rename),
                icon = Icons.Rounded.Edit,
                onClick = onRename,
                modifier = Modifier.testTag("snapshot_detail_rename")
            )
            OrbitSheetHairlineDivider()
            OrbitSheetActionRow(
                title = stringResource(R.string.action_delete),
                icon = Icons.Rounded.DeleteOutline,
                iconTint = MaterialTheme.colorScheme.error,
                onClick = onDelete,
                modifier = Modifier.testTag("snapshot_detail_delete")
            )
        }
    }
}
