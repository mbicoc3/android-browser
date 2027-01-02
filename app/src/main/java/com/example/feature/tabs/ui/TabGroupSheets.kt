package com.example.feature.tabs.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitPopupMenu
import com.example.core.ui.components.OrbitPopupMenuDivider
import com.example.core.ui.components.OrbitPopupMenuItem
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTabGroupColors
import com.example.core.ui.theme.orbitContrastInkFor
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.viewmodel.BrowserTabGroupHandler

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.ui.res.stringResource
import com.example.R

@Composable
internal fun TabGroupDetailSheet(
    group: TabGroupModel,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    tabPreviewEnabled: Boolean,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    previewProvider: (tabId: String, url: String) -> Bitmap?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onOpenGroupPickerForTab: (BrowserTabModel) -> Unit,
    onNewTabInGroup: () -> Unit,
    onEditGroup: () -> Unit,
    onUngroup: () -> Unit,
    onCloseGroup: () -> Unit,
    onDismiss: () -> Unit,
    onOpenBatchGroupPicker: (List<BrowserTabModel>) -> Unit = { list -> list.firstOrNull()?.let(onOpenGroupPickerForTab) },
    onRemoveTabsFromGroups: (Set<String>) -> Unit = {},
    onCloseTabs: (Set<String>) -> Unit = { ids -> ids.forEach(onCloseTab) },
    onDuplicateTabs: ((Set<String>) -> Unit)? = null
) {
    val accentColor = Color(group.colorHex)
    val badgeInk = orbitContrastInkFor(accentColor)
    var menuExpanded by remember { mutableStateOf(false) }
    var sheetSelectionMode by remember(group.id) { mutableStateOf(false) }
    var sheetSelectedIds by remember(group.id) { mutableStateOf(emptySet<String>()) }
    val validIds = remember(tabs) { tabs.map { it.id }.toSet() }
    val activeSelectedIds = remember(sheetSelectedIds, validIds) { sheetSelectedIds.intersect(validIds) }

    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("tab_group_detail_sheet_${group.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(OrbitSizes.GroupSheetBadgeSize)
                    .clip(CircleShape)
                    .background(accentColor),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tabs.size.toString(),
                    style = OrbitTextStyles.CountBadge,
                    color = badgeInk
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (sheetSelectionMode) {
                    stringResource(R.string.tabs_selected_count, activeSelectedIds.size)
                } else {
                    group.title
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    sheetSelectionMode = !sheetSelectionMode
                    sheetSelectedIds = emptySet()
                },
                modifier = Modifier.testTag("tabs_sheet_select_${group.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Checklist,
                    contentDescription = stringResource(R.string.tabs_select),
                    tint = if (sheetSelectionMode) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!sheetSelectionMode) {
                IconButton(
                    onClick = {
                        onNewTabInGroup()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("tab_group_add_${group.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "New tab in group",
                        tint = accentColor
                    )
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("tab_group_menu_${group.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Group options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OrbitPopupMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        OrbitPopupMenuItem(
                            text = "Rename & Color",
                            icon = Icons.Outlined.Palette,
                            onClick = {
                                menuExpanded = false
                                onEditGroup()
                            },
                            modifier = Modifier.testTag("tab_group_edit_${group.id}")
                        )
                        OrbitPopupMenuItem(
                            text = "Ungroup",
                            icon = Icons.Outlined.LinkOff,
                            onClick = {
                                menuExpanded = false
                                onUngroup()
                                onDismiss()
                            },
                            modifier = Modifier.testTag("tab_group_ungroup_${group.id}")
                        )
                        OrbitPopupMenuDivider()
                        OrbitPopupMenuItem(
                            text = "Close Group",
                            icon = Icons.Outlined.Close,
                            iconTint = MaterialTheme.colorScheme.error,
                            onClick = {
                                menuExpanded = false
                                onCloseGroup()
                                onDismiss()
                            },
                            modifier = Modifier.testTag("tab_group_sheet_close_${group.id}")
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            tabs.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { tab ->
                        val tabSelected = tab.id in activeSelectedIds
                        TabGridCard(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            previewEnabled = tabPreviewEnabled,
                            previewBitmap = if (tabPreviewEnabled) previewProvider(tab.id, tab.url) else null,
                            themeMode = themeMode,
                            startBackgroundMode = startBackgroundMode,
                            startWallpaperUri = startWallpaperUri,
                            onSelect = {
                                onSelectTab(tab.id)
                                onDismiss()
                            },
                            onClose = { onCloseTab(tab.id) },
                            onGroupAction = { onOpenGroupPickerForTab(tab) },
                            selectionMode = sheetSelectionMode,
                            isSelected = tabSelected,
                            onToggleSelection = {
                                sheetSelectedIds = if (tabSelected) {
                                    activeSelectedIds - tab.id
                                } else {
                                    activeSelectedIds + tab.id
                                }
                            },
                            onLongPress = {
                                sheetSelectionMode = true
                                sheetSelectedIds = setOf(tab.id)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        AnimatedVisibility(visible = sheetSelectionMode) {
            TabSelectionActionDock(
                selectedCount = activeSelectedIds.size,
                hasGroupedSelected = activeSelectedIds.isNotEmpty(),
                onMoveToGroup = {
                    val chosen = tabs.filter { it.id in activeSelectedIds }
                    if (chosen.isNotEmpty()) {
                        onOpenBatchGroupPicker(chosen)
                        sheetSelectionMode = false
                        sheetSelectedIds = emptySet()
                    }
                },
                onUngroupSelected = {
                    onRemoveTabsFromGroups(activeSelectedIds)
                    sheetSelectionMode = false
                    sheetSelectedIds = emptySet()
                },
                onCloseSelected = {
                    onCloseTabs(activeSelectedIds)
                    sheetSelectionMode = false
                    sheetSelectedIds = emptySet()
                },
                onDuplicateSelected = onDuplicateTabs?.let { dupAction ->
                    {
                        dupAction(activeSelectedIds)
                        sheetSelectionMode = false
                        sheetSelectedIds = emptySet()
                    }
                },
                applyNavBarsPadding = false
            )
        }
    }
}

@Composable
internal fun TabGroupColorPickerRow(
    selectedColorHex: Long,
    onSelectColor: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        OrbitTabGroupColors.forEachIndexed { idx, (label, colorHex) ->
            val isSelected = selectedColorHex == colorHex
            val swatchColor = Color(colorHex)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton, onClick = { onSelectColor(colorHex) })
                    .testTag("tab_group_color_$idx")
            ) {
                Surface(
                    shape = CircleShape,
                    color = swatchColor,
                    border = if (isSelected) {
                        BorderStroke(2.5.dp, MaterialTheme.colorScheme.onSurface)
                    } else null,
                    modifier = Modifier.size(34.dp)
                ) {
                    if (isSelected) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = label,
                                tint = orbitContrastInkFor(swatchColor),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TabGroupPickerSheet(
    targetTabs: List<BrowserTabModel>,
    sameModeGroups: List<TabGroupModel>,
    tabCountsByGroupId: Map<String, Int>,
    onAssignToGroup: (tabIds: Set<String>, groupId: String) -> Unit,
    onCreateNewGroup: (tabIds: Set<String>, title: String, colorHex: Long) -> Unit,
    onRemoveFromGroup: (tabIds: Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    if (targetTabs.isEmpty()) return
    val targetIds = remember(targetTabs) { targetTabs.map { it.id }.toSet() }
    val primaryTab = targetTabs.first()
    val defaultColor = remember(sameModeGroups.size) {
        OrbitTabGroupColors[sameModeGroups.size % OrbitTabGroupColors.size].second
    }
    val selectionKey = remember(targetTabs) { targetTabs.joinToString(",") { it.id } }
    var newTitle by remember(selectionKey) {
        mutableStateOf(BrowserTabGroupHandler.suggestGroupTitle(primaryTab.url))
    }
    var selectedColorHex by remember(selectionKey) { mutableLongStateOf(defaultColor) }
    val sheetTitle = if (targetTabs.size == 1) {
        stringResource(R.string.tabs_move_single_title)
    } else {
        stringResource(R.string.tabs_move_batch_title, targetTabs.size)
    }

    OrbitModalBottomSheet(onDismissRequest = onDismiss) {
        OrbitSheetHeader(
            title = sheetTitle,
            icon = Icons.Outlined.Folder
        )

        if (sameModeGroups.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sameModeGroups.forEach { group ->
                    val isMember = targetTabs.all { it.groupId == group.id }
                    OrbitSheetPanel(
                        selected = isMember,
                        accentColor = Color(group.colorHex),
                        onClick = {
                            onAssignToGroup(targetIds, group.id)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("tab_group_pick_${group.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(Color(group.colorHex))
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = group.title,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            OrbitBadgeChip(text = "${tabCountsByGroupId[group.id] ?: 0}")
                            if (isMember) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = "Selected",
                                    tint = Color(group.colorHex),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (targetTabs.any { it.groupId != null }) {
            OrbitSecondaryButton(
                text = "Remove from Group",
                icon = Icons.Outlined.LinkOff,
                onClick = {
                    onRemoveFromGroup(targetIds)
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tab_group_remove_btn")
            )
        }

        OrbitSheetPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "New Group",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                OrbitTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = "Group name",
                    modifier = Modifier.testTag("tab_group_name_input")
                )
                TabGroupColorPickerRow(
                    selectedColorHex = selectedColorHex,
                    onSelectColor = { selectedColorHex = it }
                )
                OrbitPrimaryButton(
                    text = "Create Group",
                    icon = Icons.Outlined.CreateNewFolder,
                    enabled = newTitle.isNotBlank(),
                    onClick = {
                        onCreateNewGroup(targetIds, newTitle, selectedColorHex)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tab_group_create_confirm")
                )
            }
        }
    }
}

@Composable
internal fun TabGroupEditorDialog(
    group: TabGroupModel,
    onConfirm: (title: String, colorHex: Long) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember(group.id) { mutableStateOf(group.title) }
    var colorHex by remember(group.id) { mutableLongStateOf(group.colorHex) }

    OrbitDialog(
        onDismissRequest = onDismiss,
        title = "Edit Group",
        icon = Icons.Outlined.Edit,
        iconTint = Color(colorHex),
        actions = {
            OrbitSecondaryButton(
                text = "Cancel",
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = "Save",
                enabled = title.isNotBlank(),
                onClick = {
                    onConfirm(title, colorHex)
                    onDismiss()
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_group_edit_save")
            )
        }
    ) {
        OrbitTextField(
            value = title,
            onValueChange = { title = it },
            label = "Group name",
            modifier = Modifier.testTag("tab_group_edit_input")
        )
        TabGroupColorPickerRow(
            selectedColorHex = colorHex,
            onSelectColor = { colorHex = it }
        )
    }
}
