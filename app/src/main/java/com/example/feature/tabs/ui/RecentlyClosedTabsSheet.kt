package com.example.feature.tabs.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitGroupDivider
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.ClosedTabRecord
import com.example.feature.browser.model.ClosedTabUndoEvent

@Composable
internal fun ClosedTabUndoSnackbarEffect(
    event: ClosedTabUndoEvent?,
    snackbarHostState: SnackbarHostState,
    onUndo: () -> Unit,
    onDismiss: (Long) -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(event?.eventId) {
        val current = event ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        val message = if (current.count > 1) {
            context.getString(R.string.tabs_closed_undo_multiple, current.count)
        } else {
            context.getString(R.string.tabs_closed_undo_single, current.title)
        }
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = context.getString(R.string.action_undo),
            withDismissAction = true,
            duration = SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed) {
            onUndo()
        } else {
            onDismiss(current.eventId)
        }
    }
}

@Composable
internal fun RecentlyClosedTabsSheet(
    records: List<ClosedTabRecord>,
    onRestore: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("recently_closed_sheet")
    ) { _ ->
        OrbitSheetHeader(
            title = stringResource(R.string.tabs_recently_closed_title),
            subtitle = if (records.isNotEmpty()) {
                stringResource(R.string.tabs_recently_closed_subtitle, records.size)
            } else {
                stringResource(R.string.tabs_recently_closed_private_note)
            },
            icon = Icons.Outlined.History,
            trailing = {
                if (records.isNotEmpty()) {
                    OrbitGhostButton(
                        text = stringResource(R.string.action_clear),
                        onClick = onClearAll,
                        modifier = Modifier.testTag("recently_closed_clear_button")
                    )
                }
            }
        )

        if (records.isEmpty()) {
            OrbitEmptyState(
                title = stringResource(R.string.tabs_recently_closed_empty),
                subtitle = stringResource(R.string.tabs_recently_closed_private_note),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = OrbitSpacing.lg)
                    .testTag("recently_closed_empty_state")
            )
        } else {
            OrbitSheetPanel {
                Column(modifier = Modifier.fillMaxWidth()) {
                    records.forEachIndexed { index, record ->
                        RecentlyClosedTabRow(
                            record = record,
                            onRestore = {
                                onRestore(record.id)
                                onDismiss()
                            },
                            onRemove = { onRemove(record.id) }
                        )
                        if (index < records.lastIndex) {
                            OrbitGroupDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentlyClosedTabRow(
    record: ClosedTabRecord,
    onRestore: () -> Unit,
    onRemove: () -> Unit
) {
    val host = UrlUtils.extractHost(record.tab.url).ifBlank { record.tab.url }
    val title = record.tab.title.takeIf { it.isNotBlank() } ?: host
    val timeLabel = formatRelativeClosedTime(record.closedAt)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onRestore)
            .padding(start = OrbitSpacing.md, end = OrbitSpacing.xxs, top = 6.dp, bottom = 6.dp)
            .testTag("recently_closed_item_${record.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
    ) {
        Icon(
            imageVector = Icons.Outlined.Restore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$host · $timeLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.testTag("recently_closed_remove_${record.id}")
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.action_remove),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun formatRelativeClosedTime(closedAtMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - closedAtMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> stringResource(R.string.time_just_now)
        diffSec < 3_600L -> stringResource(R.string.time_minutes_ago, (diffSec / 60L).toInt())
        diffSec < 86_400L -> stringResource(R.string.time_hours_ago, (diffSec / 3_600L).toInt())
        else -> stringResource(R.string.time_days_ago, (diffSec / 86_400L).toInt())
    }
}
