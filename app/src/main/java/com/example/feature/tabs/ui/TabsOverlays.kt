package com.example.feature.tabs.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.ClosedTabRecord
import com.example.feature.browser.model.TabGroupModel

@Composable
internal fun TabsOverlays(
    openedGroup: TabGroupModel?,
    openedGroupTabs: List<BrowserTabModel>,
    groupPickerTargets: List<BrowserTabModel>,
    editingGroup: TabGroupModel?,
    tabGroups: List<TabGroupModel>,
    tabCountsByGroupId: Map<String, Int>,
    activeTabId: String,
    tabPreviewEnabled: Boolean,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    previewProvider: (tabId: String, url: String) -> Bitmap?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTabInGroup: (groupId: String, isIncognito: Boolean) -> Unit,
    onOpenGroupPicker: (List<BrowserTabModel>) -> Unit,
    onClearGroupPicker: () -> Unit,
    onEditGroup: (TabGroupModel) -> Unit,
    onClearEditingGroup: () -> Unit,
    onDismissOpenedGroup: () -> Unit,
    onUngroupTabs: (String) -> Unit,
    onCloseGroup: (String) -> Unit,
    onAssignTabsToGroup: (Set<String>, String) -> Unit,
    onCreateGroupForTabs: (Set<String>, String, Long) -> Unit,
    onRemoveTabsFromGroups: (Set<String>) -> Unit,
    onCloseTabs: (Set<String>) -> Unit,
    onRenameRecolorGroup: (String, String, Long) -> Unit,
    onClearSelection: () -> Unit,
    showRecentlyClosed: Boolean = false,
    recentlyClosedTabs: List<ClosedTabRecord> = emptyList(),
    onRestoreClosedTab: (String) -> Unit = {},
    onRemoveRecentlyClosedTab: (String) -> Unit = {},
    onClearRecentlyClosedTabs: () -> Unit = {},
    onDismissRecentlyClosed: () -> Unit = {},
    onDuplicateTabs: ((Set<String>) -> Unit)? = null
) {
    if (openedGroup != null && openedGroupTabs.isNotEmpty()) {
        TabGroupDetailSheet(
            group = openedGroup,
            tabs = openedGroupTabs,
            activeTabId = activeTabId,
            tabPreviewEnabled = tabPreviewEnabled,
            themeMode = themeMode,
            startBackgroundMode = startBackgroundMode,
            startWallpaperUri = startWallpaperUri,
            previewProvider = previewProvider,
            onSelectTab = onSelectTab,
            onCloseTab = onCloseTab,
            onOpenGroupPickerForTab = { onOpenGroupPicker(listOf(it)) },
            onNewTabInGroup = { onNewTabInGroup(openedGroup.id, openedGroup.isIncognito) },
            onEditGroup = { onEditGroup(openedGroup) },
            onUngroup = { onUngroupTabs(openedGroup.id) },
            onCloseGroup = { onCloseGroup(openedGroup.id) },
            onDismiss = onDismissOpenedGroup,
            onOpenBatchGroupPicker = onOpenGroupPicker,
            onRemoveTabsFromGroups = onRemoveTabsFromGroups,
            onCloseTabs = onCloseTabs,
            onDuplicateTabs = onDuplicateTabs
        )
    }

    if (groupPickerTargets.isNotEmpty()) {
        val sameMode = groupPickerTargets.first().isIncognito
        val sameModeGroups = tabGroups.filter { it.isIncognito == sameMode }
        TabGroupPickerSheet(
            targetTabs = groupPickerTargets,
            sameModeGroups = sameModeGroups,
            tabCountsByGroupId = tabCountsByGroupId,
            onAssignToGroup = { tabIds, groupId ->
                onAssignTabsToGroup(tabIds, groupId)
                onClearSelection()
            },
            onCreateNewGroup = { tabIds, title, colorHex ->
                onCreateGroupForTabs(tabIds, title, colorHex)
                onClearSelection()
            },
            onRemoveFromGroup = { tabIds ->
                onRemoveTabsFromGroups(tabIds)
                onClearSelection()
            },
            onDismiss = onClearGroupPicker
        )
    }

    editingGroup?.let { group ->
        TabGroupEditorDialog(
            group = group,
            onConfirm = { newTitle, newColor ->
                onRenameRecolorGroup(group.id, newTitle, newColor)
            },
            onDismiss = onClearEditingGroup
        )
    }

    if (showRecentlyClosed) {
        RecentlyClosedTabsSheet(
            records = recentlyClosedTabs,
            onRestore = onRestoreClosedTab,
            onRemove = onRemoveRecentlyClosedTab,
            onClearAll = onClearRecentlyClosedTabs,
            onDismiss = onDismissRecentlyClosed
        )
    }
}
