package com.example.feature.snapshots.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddToQueue
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RestorePage
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitExtendedFloatingActionButton
import com.example.core.ui.components.OrbitFilterField
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.snapshots.model.SessionSnapshotCodec
import com.example.feature.snapshots.model.SessionSnapshotModel
import com.example.feature.snapshots.viewmodel.SessionSnapshotsViewModel
import kotlinx.coroutines.launch

@Composable
fun SessionSnapshotsScreen(
    viewModel: SessionSnapshotsViewModel,
    liveTabs: List<BrowserTabModel>,
    liveGroups: List<TabGroupModel>,
    liveActiveTabId: String,
    onRestoreSnapshot: (snapshot: SessionSnapshotModel, replaceCurrent: Boolean) -> Unit,
    onOpenSingleUrl: (String) -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val standardLiveTabsCount = remember(liveTabs) { liveTabs.count { !it.isIncognito } }

    var showCreateDialog by remember { mutableStateOf(false) }
    var renamingTarget by remember { mutableStateOf<SessionSnapshotModel?>(null) }
    var inspectingTarget by remember { mutableStateOf<SessionSnapshotModel?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.snapshots_title),
                subtitle = null,
                onBackClick = onBack,
                actions = {
                    if (state.totalCount > 0) {
                        IconButton(
                            onClick = { showClearAllDialog = true },
                            modifier = Modifier.testTag("snapshots_clear_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteSweep,
                                contentDescription = stringResource(R.string.snapshots_clear_all)
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (standardLiveTabsCount > 0) {
                OrbitExtendedFloatingActionButton(
                    text = stringResource(R.string.snapshots_save_current),
                    icon = Icons.Outlined.Add,
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.testTag("save_snapshot_fab")
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            OrbitFilterField(
                query = state.filterQuery,
                onQueryChange = viewModel::onQueryChange,
                placeholder = stringResource(R.string.snapshots_search),
                testTag = "snapshots_filter_input",
                modifier = Modifier.padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm)
            )

            if (state.items.isEmpty()) {
                val isSearchEmpty = state.totalCount > 0 && state.filterQuery.isNotBlank()
                OrbitEmptyState(
                    title = if (isSearchEmpty) {
                        stringResource(R.string.snapshots_search_empty_title)
                    } else {
                        stringResource(R.string.snapshots_empty_title)
                    },
                    subtitle = null,
                    actionLabel = when {
                        isSearchEmpty -> stringResource(R.string.action_clear)
                        standardLiveTabsCount > 0 -> stringResource(R.string.snapshots_save_current)
                        else -> null
                    },
                    onActionClick = when {
                        isSearchEmpty -> {
                            { viewModel.onQueryChange("") }
                        }
                        standardLiveTabsCount > 0 -> {
                            { showCreateDialog = true }
                        }
                        else -> null
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 72.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("snapshots_list"),
                    contentPadding = PaddingValues(
                        start = OrbitSpacing.md,
                        end = OrbitSpacing.md,
                        top = OrbitSpacing.xs,
                        bottom = 96.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    items(
                        items = state.items,
                        key = { it.id },
                        contentType = { "snapshot_card" }
                    ) { snapshot ->
                        SessionSnapshotCard(
                            snapshot = snapshot,
                            onInspect = { inspectingTarget = snapshot },
                            onReplace = { onRestoreSnapshot(snapshot, true) },
                            onMerge = { onRestoreSnapshot(snapshot, false) },
                            onRename = { renamingTarget = snapshot },
                            onDelete = { viewModel.deleteSnapshot(snapshot.id) }
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        val suggested = remember(liveTabs, liveGroups, liveActiveTabId) {
            SessionSnapshotCodec.suggestName(liveTabs, liveGroups, liveActiveTabId)
        }
        CreateOrRenameSnapshotDialog(
            title = stringResource(R.string.snapshots_save_current),
            initialName = suggested,
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { name ->
                showCreateDialog = false
                viewModel.saveSnapshot(name, liveTabs, liveGroups, liveActiveTabId)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.snapshots_saved_msg))
                }
            },
            onDismiss = { showCreateDialog = false }
        )
    }

    renamingTarget?.let { target ->
        CreateOrRenameSnapshotDialog(
            title = stringResource(R.string.snapshots_rename_title),
            initialName = target.name,
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { newName ->
                renamingTarget = null
                viewModel.renameSnapshot(target.id, newName)
            },
            onDismiss = { renamingTarget = null }
        )
    }

    inspectingTarget?.let { target ->
        SnapshotDetailSheet(
            snapshot = target,
            canUpdateFromLive = standardLiveTabsCount > 0,
            onRestoreReplace = {
                inspectingTarget = null
                onRestoreSnapshot(target, true)
            },
            onRestoreMerge = {
                inspectingTarget = null
                onRestoreSnapshot(target, false)
            },
            onUpdateWithCurrent = {
                inspectingTarget = null
                viewModel.overwriteSnapshot(target.id, liveTabs, liveGroups, liveActiveTabId)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.snapshots_updated_msg))
                }
            },
            onRename = {
                inspectingTarget = null
                renamingTarget = target
            },
            onDelete = {
                inspectingTarget = null
                viewModel.deleteSnapshot(target.id)
            },
            onOpenSingleTab = { url ->
                inspectingTarget = null
                onOpenSingleUrl(url)
            },
            onDismiss = { inspectingTarget = null }
        )
    }

    if (showClearAllDialog) {
        ClearSnapshotsConfirmDialog(
            onConfirm = {
                showClearAllDialog = false
                viewModel.clearAll()
            },
            onDismiss = { showClearAllDialog = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionSnapshotCard(
    snapshot: SessionSnapshotModel,
    onInspect: () -> Unit,
    onReplace: () -> Unit,
    onMerge: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val timeLabel = remember(snapshot.updatedAt) {
        "${FormatUtils.formatDateBucket(snapshot.updatedAt)} · ${FormatUtils.formatTimeShort(snapshot.updatedAt)}"
    }
    val previewHosts = remember(snapshot.id, snapshot.payload.tabs) {
        snapshot.payload.tabs
            .filter { !UrlUtils.isStartPage(it.url) }
            .mapNotNull { UrlUtils.extractHost(it.url).removePrefix("www.").takeIf { h -> h.isNotBlank() } }
            .distinct()
            .take(3)
    }

    OrbitSurfaceCard(
        onClick = onInspect,
        modifier = Modifier.testTag("snapshot_item_${snapshot.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.md, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.name,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRename,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("snapshot_rename_${snapshot.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = stringResource(R.string.action_rename),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("snapshot_delete_${snapshot.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OrbitBadgeChip(text = stringResource(R.string.snapshots_tabs_badge, snapshot.tabCount))
                if (snapshot.groupCount > 0) {
                    OrbitBadgeChip(text = stringResource(R.string.snapshots_groups_badge, snapshot.groupCount))
                }
                snapshot.payload.groups.take(3).forEach { group ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(Color(group.colorHex))
                        )
                        Text(
                            text = group.title,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                previewHosts.forEach { host ->
                    OrbitBadgeChip(text = host)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OrbitActionPill(
                    label = stringResource(R.string.snapshots_restore_replace),
                    leadingIcon = Icons.Outlined.RestorePage,
                    onClick = onReplace,
                    modifier = Modifier.testTag("snapshot_replace_${snapshot.id}")
                )
                OrbitActionPill(
                    label = stringResource(R.string.snapshots_restore_merge),
                    leadingIcon = Icons.Outlined.AddToQueue,
                    onClick = onMerge,
                    modifier = Modifier.testTag("snapshot_merge_${snapshot.id}")
                )
            }
        }
    }
}
