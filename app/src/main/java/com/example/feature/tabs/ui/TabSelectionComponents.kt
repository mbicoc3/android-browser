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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RestorePage
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.ui.draw.clip
import com.example.core.datastore.TabViewMode
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitIncognitoPurple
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
                Icons.Rounded.CheckCircle
            } else {
                Icons.Rounded.RadioButtonUnchecked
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
                imageVector = Icons.Rounded.Close,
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
    onSleepSelected: () -> Unit = {}
) {
    val palette = rememberOrbitSurfacePalette()
    val hasSelection = selectedCount > 0

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyNavBarsPadding) Modifier.navigationBarsPadding() else Modifier)
            .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm)
            .testTag("tabs_selection_dock"),
        shape = RoundedCornerShape(OrbitControlTokens.PanelCornerRadius),
        color = palette.panel,
        border = BorderStroke(OrbitControlTokens.HairlineWidth, palette.hairline),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitPrimaryButton(
                text = stringResource(R.string.tabs_move_group),
                icon = Icons.Rounded.Folder,
                enabled = hasSelection,
                onClick = onMoveToGroup,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tabs_batch_move_group_button")
            )
            if (hasAwakeWebSelected) {
                Surface(
                    onClick = onSleepSelected,
                    enabled = hasSelection,
                    shape = CircleShape,
                    color = palette.tile,
                    border = BorderStroke(OrbitControlTokens.HairlineWidth, palette.hairline),
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("tabs_batch_sleep_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = stringResource(R.string.tabs_sleep_selected),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (hasGroupedSelected) {
                Surface(
                    onClick = onUngroupSelected,
                    enabled = hasSelection,
                    shape = CircleShape,
                    color = palette.tile,
                    border = BorderStroke(OrbitControlTokens.HairlineWidth, palette.hairline),
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("tabs_batch_ungroup_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.LinkOff,
                            contentDescription = stringResource(R.string.tabs_ungroup),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            OrbitSecondaryButton(
                text = if (hasSelection) "${stringResource(R.string.action_close)} ($selectedCount)" else stringResource(R.string.action_close),
                icon = Icons.Rounded.DeleteOutline,
                enabled = hasSelection,
                isDestructive = true,
                onClick = onCloseSelected,
                modifier = Modifier.testTag("tabs_batch_close_button")
            )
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
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabsSectionHeaderTab(
                    label = stringResource(R.string.tabs_title),
                    count = standardCount,
                    selected = !showPrivateSection,
                    accentColor = MaterialTheme.colorScheme.primary,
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

            Surface(
                onClick = onToggleSearch,
                shape = CircleShape,
                color = if (searchExpanded) palette.activeFill else palette.panel,
                modifier = Modifier
                    .size(38.dp)
                    .testTag("tabs_search_toggle")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (searchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.tabs_search_placeholder),
                        tint = if (searchExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            OrbitGhostButton(
                text = stringResource(R.string.tabs_close_all),
                icon = Icons.Rounded.DeleteSweep,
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
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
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
            .clip(RoundedCornerShape(8.dp))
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
    onOpenSandboxes: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = OrbitSpacing.md, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OrbitSegmentPill(
            label = stringResource(R.string.tabs_view_card),
            selected = selectedMode == TabViewMode.CARD,
            onClick = { onSelectMode(TabViewMode.CARD) },
            leadingIcon = Icons.Rounded.GridView,
            modifier = Modifier.testTag("tabs_view_mode_card")
        )
        OrbitSegmentPill(
            label = stringResource(R.string.tabs_view_list),
            selected = selectedMode == TabViewMode.LIST,
            onClick = { onSelectMode(TabViewMode.LIST) },
            leadingIcon = Icons.Rounded.ViewAgenda,
            modifier = Modifier.testTag("tabs_view_mode_list")
        )
        if (hasTabs) {
            OrbitSegmentPill(
                label = stringResource(R.string.tabs_select),
                selected = selectionMode,
                onClick = onToggleSelectionMode,
                leadingIcon = Icons.Rounded.Checklist,
                modifier = Modifier.testTag("tabs_select_mode_button")
            )
        }
        OrbitActionPill(
            label = "Auto-Group",
            leadingIcon = Icons.Rounded.AutoAwesome,
            onClick = onAutoGroup,
            modifier = Modifier.testTag("tabs_auto_group_button")
        )
        OrbitActionPill(
            label = "+ Group",
            leadingIcon = Icons.Rounded.CreateNewFolder,
            onClick = onNewGroup,
            modifier = Modifier.testTag("tabs_new_group_button")
        )
        OrbitActionPill(
            label = stringResource(R.string.snapshots_title),
            leadingIcon = Icons.Rounded.RestorePage,
            onClick = onOpenSnapshots,
            modifier = Modifier.testTag("tabs_snapshots_button")
        )
        OrbitActionPill(
            label = "Sandboxes",
            leadingIcon = Icons.Rounded.Layers,
            onClick = onOpenSandboxes,
            modifier = Modifier.testTag("tabs_sandboxes_button")
        )
    }
}
