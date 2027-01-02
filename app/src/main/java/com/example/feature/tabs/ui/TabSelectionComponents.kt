package com.example.feature.tabs.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.RestorePage
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.ui.draw.clip
import com.example.core.datastore.TabViewMode
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitShapeTokens
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitSpacing

@Composable
internal fun TabSelectionIndicator(
    selected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.size(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (selected) {
                Icons.Outlined.CheckCircle
            } else {
                Icons.Outlined.RadioButtonUnchecked
            },
            contentDescription = if (selected) "Selected" else "Not selected",
            tint = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun TabSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onExit: () -> Unit,
    onToggleSelectAll: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .height(54.dp)
            .padding(start = 6.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onExit,
            modifier = Modifier.testTag("tabs_selection_close")
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.action_close),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.tabs_selected_count, selectedCount),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .testTag("tabs_selection_count")
        )
        OrbitGhostButton(
            text = if (allSelected) {
                stringResource(R.string.action_clear)
            } else {
                stringResource(R.string.tabs_select_all)
            },
            onClick = onToggleSelectAll,
            modifier = Modifier.testTag("tabs_selection_all_button")
        )
    }
}

@Composable
internal fun TabSelectionActionDock(
    selectedCount: Int,
    hasGroupedSelected: Boolean,
    onMoveToGroup: () -> Unit,
    onUngroupSelected: () -> Unit,
    onCloseSelected: () -> Unit,
    modifier: Modifier = Modifier,
    applyNavBarsPadding: Boolean = true,
    hasAwakeWebSelected: Boolean = false,
    onSleepSelected: () -> Unit = {},
    onDuplicateSelected: (() -> Unit)? = null
) {
    val palette = rememberOrbitSurfacePalette()
    val hasSelection = selectedCount > 0

    val showUtilityRow = onDuplicateSelected != null || hasAwakeWebSelected || hasGroupedSelected

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyNavBarsPadding) Modifier.navigationBarsPadding() else Modifier)
            .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm)
            .testTag("tabs_selection_dock"),
        shape = OrbitShapeTokens.Panel,
        color = palette.panel,
        border = BorderStroke(OrbitControlTokens.HairlineWidth, palette.hairline),
        shadowElevation = OrbitElevations.FabPressed
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showUtilityRow) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onDuplicateSelected != null) {
                        OrbitActionPill(
                            label = stringResource(R.string.tabs_duplicate),
                            leadingIcon = Icons.Outlined.ContentCopy,
                            enabled = hasSelection,
                            onClick = onDuplicateSelected,
                            modifier = Modifier.testTag("tabs_batch_duplicate_button")
                        )
                    }
                    if (hasAwakeWebSelected) {
                        OrbitActionPill(
                            label = stringResource(R.string.tabs_sleep_selected),
                            leadingIcon = Icons.Outlined.Bedtime,
                            enabled = hasSelection,
                            onClick = onSleepSelected,
                            modifier = Modifier.testTag("tabs_batch_sleep_button")
                        )
                    }
                    if (hasGroupedSelected) {
                        OrbitActionPill(
                            label = stringResource(R.string.tabs_ungroup),
                            leadingIcon = Icons.Outlined.LinkOff,
                            enabled = hasSelection,
                            onClick = onUngroupSelected,
                            modifier = Modifier.testTag("tabs_batch_ungroup_button")
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OrbitPrimaryButton(
                    text = stringResource(R.string.tabs_move_group),
                    icon = Icons.Outlined.Folder,
                    enabled = hasSelection,
                    onClick = onMoveToGroup,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("tabs_batch_move_group_button")
                )
                OrbitSecondaryButton(
                    text = if (hasSelection) "${stringResource(R.string.action_close)} ($selectedCount)" else stringResource(R.string.action_close),
                    icon = Icons.Outlined.DeleteOutline,
                    enabled = hasSelection,
                    isDestructive = true,
                    onClick = onCloseSelected,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("tabs_batch_close_button")
                )
            }
        }
    }
}

@Composable
internal fun TabsMainTopBar(
    standardCount: Int,
    incognitoCount: Int,
    showPrivateSection: Boolean,
    searchExpanded: Boolean,
    searchQuery: String,
    onBack: () -> Unit,
    onSelectMode: (Boolean) -> Unit,
    onToggleSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCloseAll: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(start = 6.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("tabs_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabsSectionHeaderTab(
                    label = stringResource(R.string.tabs_title),
                    count = standardCount,
                    selected = !showPrivateSection,
                    accentColor = MaterialTheme.colorScheme.onSurface,
                    onClick = { onSelectMode(false) },
                    modifier = Modifier.testTag("tabs_mode_standard")
                )
                TabsSectionHeaderTab(
                    label = stringResource(R.string.tabs_incognito_section),
                    count = incognitoCount,
                    selected = showPrivateSection,
                    accentColor = OrbitIncognitoPurple,
                    onClick = { onSelectMode(true) },
                    modifier = Modifier.testTag("tabs_mode_private")
                )
            }

            IconButton(
                onClick = onToggleSearch,
                modifier = Modifier.testTag("tabs_search_toggle")
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (searchExpanded) palette.activeFill else palette.panel,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (searchExpanded) Icons.Outlined.Close else Icons.Outlined.Search,
                            contentDescription = stringResource(R.string.tabs_search_placeholder),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            OrbitGhostButton(
                text = stringResource(R.string.tabs_close_all),
                icon = Icons.Outlined.DeleteSweep,
                isDestructive = true,
                onClick = onCloseAll,
                modifier = Modifier.testTag("tabs_close_all_button")
            )
        }

        AnimatedVisibility(visible = searchExpanded) {
            OrbitTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = stringResource(R.string.tabs_search_placeholder),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_clear),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else null,
                modifier = Modifier
                    .padding(horizontal = OrbitSpacing.md, vertical = 4.dp)
                    .testTag("tabs_search_input")
            )
        }
    }
}

@Composable
internal fun TabsSectionHeaderTab(
    label: String,
    count: Int,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(OrbitShapeTokens.Chip)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (count > 0) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .width(if (selected) 36.dp else 0.dp)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(if (selected) accentColor else Color.Transparent)
        )
    }
}

@Composable
internal fun TabViewModeSwitcherBar(
    selectedMode: TabViewMode,
    selectionMode: Boolean,
    hasTabs: Boolean,
    onSelectMode: (TabViewMode) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onAutoGroup: () -> Unit,
    onNewGroup: () -> Unit,
    onOpenSnapshots: () -> Unit,
    onOpenSandboxes: () -> Unit,
    recentlyClosedCount: Int = 0,
    onOpenRecentlyClosed: () -> Unit = {},
    onRestoreLastClosed: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = OrbitSpacing.md, end = OrbitSpacing.md, top = 0.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OrbitSegmentPill(
            label = stringResource(R.string.tabs_view_card),
            selected = selectedMode == TabViewMode.CARD,
            onClick = { onSelectMode(TabViewMode.CARD) },
            leadingIcon = Icons.Outlined.GridView,
            modifier = Modifier.testTag("tabs_view_mode_card")
        )
        OrbitSegmentPill(
            label = stringResource(R.string.tabs_view_list),
            selected = selectedMode == TabViewMode.LIST,
            onClick = { onSelectMode(TabViewMode.LIST) },
            leadingIcon = Icons.Outlined.ViewAgenda,
            modifier = Modifier.testTag("tabs_view_mode_list")
        )
        if (hasTabs) {
            OrbitSegmentPill(
                label = stringResource(R.string.tabs_select),
                selected = selectionMode,
                onClick = onToggleSelectionMode,
                leadingIcon = Icons.Outlined.Checklist,
                modifier = Modifier.testTag("tabs_select_mode_button")
            )
        }
        OrbitActionPill(
            label = "Auto-Group",
            leadingIcon = Icons.Outlined.AutoAwesome,
            onClick = onAutoGroup,
            modifier = Modifier.testTag("tabs_auto_group_button")
        )
        OrbitActionPill(
            label = "+ Group",
            leadingIcon = Icons.Outlined.CreateNewFolder,
            onClick = onNewGroup,
            modifier = Modifier.testTag("tabs_new_group_button")
        )
        OrbitActionPill(
            label = if (recentlyClosedCount > 0) {
                stringResource(R.string.tabs_recently_closed_pill_count, recentlyClosedCount)
            } else {
                stringResource(R.string.tabs_recently_closed_pill)
            },
            leadingIcon = Icons.Outlined.History,
            onClick = onOpenRecentlyClosed,
            modifier = Modifier.testTag("tabs_recently_closed_button")
        )
        if (recentlyClosedCount > 0 && onRestoreLastClosed != null) {
            OrbitActionPill(
                label = stringResource(R.string.tabs_restore_closed),
                leadingIcon = Icons.Outlined.Restore,
                onClick = onRestoreLastClosed,
                modifier = Modifier.testTag("tabs_restore_last_closed_button")
            )
        }
        OrbitActionPill(
            label = stringResource(R.string.snapshots_title),
            leadingIcon = Icons.Outlined.RestorePage,
            onClick = onOpenSnapshots,
            modifier = Modifier.testTag("tabs_snapshots_button")
        )
        OrbitActionPill(
            label = "Sandboxes",
            leadingIcon = Icons.Outlined.Layers,
            onClick = onOpenSandboxes,
            modifier = Modifier.testTag("tabs_sandboxes_button")
        )
    }
}
