package com.example.feature.tabs.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.TabViewMode
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitExtendedFloatingActionButton
import com.example.core.ui.components.OrbitFloatingActionButton
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitAdaptiveContainer
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.ClosedTabRecord
import com.example.feature.browser.model.ClosedTabUndoEvent
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.viewmodel.BrowserMemoryHandler
import kotlinx.coroutines.launch

@Composable
fun TabsScreen(
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    tabViewMode: TabViewMode,
    tabPreviewEnabled: Boolean,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    previewProvider: (tabId: String, url: String) -> Bitmap?,
    onChangeViewMode: (TabViewMode) -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: (Boolean) -> Unit,
    onCloseAll: () -> Unit,
    onOpenSandboxes: () -> Unit = {},
    onOpenSnapshots: () -> Unit = {},
    tabGroups: List<TabGroupModel> = emptyList(),
    onNewTabInGroup: (groupId: String, isIncognito: Boolean) -> Unit = { _, isInc -> onNewTab(isInc) },
    onCreateGroupForTab: (tabId: String, title: String, colorHex: Long) -> Unit = { _, _, _ -> },
    onAssignTabToGroup: (tabId: String, groupId: String) -> Unit = { _, _ -> },
    onRemoveTabFromGroup: (tabId: String) -> Unit = {},
    onRenameRecolorGroup: (groupId: String, title: String, colorHex: Long) -> Unit = { _, _, _ -> },
    onToggleGroupCollapsed: (groupId: String) -> Unit = {},
    onUngroupTabs: (groupId: String) -> Unit = {},
    onCloseGroup: (groupId: String) -> Unit = {},
    onAutoGroupTabs: (isIncognitoMode: Boolean) -> Unit = {},
    onCloseTabs: (Set<String>) -> Unit = { ids -> ids.forEach(onCloseTab) },
    onCreateGroupForTabs: (tabIds: Set<String>, title: String, colorHex: Long) -> Unit = { ids, title, color ->
        ids.firstOrNull()?.let { onCreateGroupForTab(it, title, color) }
    },
    onAssignTabsToGroup: (tabIds: Set<String>, groupId: String) -> Unit = { ids, gid ->
        ids.forEach { onAssignTabToGroup(it, gid) }
    },
    onRemoveTabsFromGroups: (tabIds: Set<String>) -> Unit = { ids ->
        ids.forEach(onRemoveTabFromGroup)
    },
    onSleepInactiveTabs: (isIncognitoMode: Boolean) -> Unit = {},
    onSleepTabs: (Set<String>) -> Unit = {},
    onCloseDuplicateTabs: (isIncognitoMode: Boolean) -> Unit = {},
    recentlyClosedTabs: List<ClosedTabRecord> = emptyList(),
    lastClosedUndoEvent: ClosedTabUndoEvent? = null,
    onUndoCloseTab: () -> Unit = {},
    onRestoreClosedTab: (String) -> Unit = {},
    onRemoveRecentlyClosedTab: (String) -> Unit = {},
    onClearRecentlyClosedTabs: () -> Unit = {},
    onDismissClosedUndoEvent: (Long) -> Unit = {},
    onDuplicateTabs: (Set<String>) -> Unit = {},
    onRestoreLastClosedTab: () -> Unit = {},
    statusBanner: String? = null,
    onDismissBanner: () -> Unit = {},
    onBack: () -> Unit
) {
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    var showPrivateSection by rememberSaveable {
        mutableStateOf(activeTab?.isIncognito == true)
    }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedTabIds by remember { mutableStateOf(emptySet<String>()) }

    val groupMap = remember(tabGroups) { tabGroups.associateBy { it.id } }
    val standardTabs = remember(tabs) { tabs.filter { !it.isIncognito } }
    val incognitoTabs = remember(tabs) { tabs.filter { it.isIncognito } }
    val visibleModeTabs = if (showPrivateSection) incognitoTabs else standardTabs
    val visibleTabIds = remember(visibleModeTabs) { visibleModeTabs.map { it.id }.toSet() }
    val activeSelectedIds = remember(selectedTabIds, visibleTabIds) {
        selectedTabIds.intersect(visibleTabIds)
    }
    val trimmedQuery = searchQuery.trim()
    val isFiltering = trimmedQuery.isNotBlank()

    var previousStandardCount by remember { mutableStateOf(standardTabs.size) }
    var previousIncognitoCount by remember { mutableStateOf(incognitoTabs.size) }

    LaunchedEffect(showPrivateSection) {
        selectionMode = false
        selectedTabIds = emptySet()
    }
    LaunchedEffect(standardTabs.size, incognitoTabs.size) {
        if (showPrivateSection && previousIncognitoCount > 0 && incognitoTabs.isEmpty() && standardTabs.isNotEmpty()) {
            showPrivateSection = false
        } else if (!showPrivateSection && previousStandardCount > 0 && standardTabs.isEmpty() && incognitoTabs.isNotEmpty()) {
            showPrivateSection = true
        }
        previousStandardCount = standardTabs.size
        previousIncognitoCount = incognitoTabs.size
    }
    LaunchedEffect(visibleModeTabs.size) {
        if (visibleModeTabs.isEmpty() && selectionMode) {
            selectionMode = false
            selectedTabIds = emptySet()
        }
    }

    BackHandler(enabled = selectionMode || searchExpanded) {
        if (selectionMode) {
            selectionMode = false
            selectedTabIds = emptySet()
        } else {
            searchExpanded = false
            searchQuery = ""
        }
    }

    val filteredTabs = remember(visibleModeTabs, trimmedQuery) {
        if (trimmedQuery.isBlank()) {
            visibleModeTabs
        } else {
            visibleModeTabs.filter { tab ->
                tab.title.contains(trimmedQuery, ignoreCase = true) ||
                    tab.url.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }
    val tabsByGroupId = remember(visibleModeTabs) {
        buildMap<String, MutableList<BrowserTabModel>> {
            visibleModeTabs.forEach { tab ->
                val gid = tab.groupId ?: return@forEach
                getOrPut(gid) { mutableListOf() }.add(tab)
            }
        }
    }
    val activeGroups = remember(tabGroups, tabsByGroupId, showPrivateSection) {
        tabGroups.filter { group ->
            group.isIncognito == showPrivateSection && !tabsByGroupId[group.id].isNullOrEmpty()
        }
    }
    val ungroupedVisibleTabs = remember(visibleModeTabs, groupMap) {
        visibleModeTabs.filter { it.groupId == null || groupMap[it.groupId] == null }
    }
    val tabCountsByGroupId = remember(tabs) {
        tabs.mapNotNull { it.groupId }.groupingBy { it }.eachCount()
    }
    val duplicateIds = remember(visibleModeTabs, activeTabId, showPrivateSection) {
        BrowserMemoryHandler.findDuplicateTabIds(visibleModeTabs, activeTabId, showPrivateSection)
    }
    val awakeBackgroundWebCount = remember(visibleModeTabs, activeTabId) {
        visibleModeTabs.count { it.id != activeTabId && !it.isSleeping && !UrlUtils.isStartPage(it.url) }
    }
    val sleepingCount = remember(visibleModeTabs) { visibleModeTabs.count { it.isSleeping } }
    val liveCount = remember(visibleModeTabs.size, sleepingCount) {
        (visibleModeTabs.size - sleepingCount).coerceAtLeast(0)
    }
    val hasAwakeWebSelected = remember(visibleModeTabs, activeSelectedIds, activeTabId) {
        visibleModeTabs.any {
            it.id in activeSelectedIds && it.id != activeTabId && !it.isSleeping && !UrlUtils.isStartPage(it.url)
        }
    }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var groupPickerTargets by remember { mutableStateOf<List<BrowserTabModel>>(emptyList()) }
    var editingGroup by remember { mutableStateOf<TabGroupModel?>(null) }
    var openedGroupId by remember { mutableStateOf<String?>(null) }
    var showRecentlyClosed by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(statusBanner) {
        val message = statusBanner
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            onDismissBanner()
        }
    }
    ClosedTabUndoSnackbarEffect(
        event = lastClosedUndoEvent,
        snackbarHostState = snackbarHostState,
        onUndo = onUndoCloseTab,
        onDismiss = onDismissClosedUndoEvent
    )
    val openedGroup = openedGroupId?.let { id -> tabGroups.firstOrNull { it.id == id } }
    val openedGroupTabs = remember(openedGroup, tabs) {
        if (openedGroup == null) emptyList() else tabs.filter { it.groupId == openedGroup.id }
    }
    LaunchedEffect(openedGroupId, openedGroup, openedGroupTabs.size) {
        if (openedGroupId != null && (openedGroup == null || openedGroupTabs.isEmpty())) {
            openedGroupId = null
        }
    }

    val toggleTabSelection: (String) -> Unit = { tabId ->
        selectedTabIds = if (tabId in activeSelectedIds) {
            activeSelectedIds - tabId
        } else {
            activeSelectedIds + tabId
        }
    }
    val toggleGroupSelection: (List<BrowserTabModel>) -> Unit = { groupTabs ->
        val ids = groupTabs.map { it.id }.toSet()
        val allGroupSelected = ids.isNotEmpty() && ids.all { it in activeSelectedIds }
        selectedTabIds = if (allGroupSelected) {
            activeSelectedIds - ids
        } else {
            activeSelectedIds + ids
        }
    }
    val enterSelectionWithTab: (BrowserTabModel) -> Unit = { tab ->
        selectionMode = true
        selectedTabIds = setOf(tab.id)
    }

    val palette = rememberOrbitSurfacePalette()

    Scaffold(
        contentWindowInsets = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (selectionMode) {
                TabSelectionTopBar(
                    selectedCount = activeSelectedIds.size,
                    allSelected = visibleModeTabs.isNotEmpty() && activeSelectedIds.size == visibleModeTabs.size,
                    onExit = {
                        selectionMode = false
                        selectedTabIds = emptySet()
                    },
                    onToggleSelectAll = {
                        selectedTabIds = if (activeSelectedIds.size == visibleModeTabs.size) {
                            emptySet()
                        } else {
                            visibleTabIds
                        }
                    }
                )
            } else {
                TabsMainTopBar(
                    standardCount = standardTabs.size,
                    incognitoCount = incognitoTabs.size,
                    showPrivateSection = showPrivateSection,
                    searchExpanded = searchExpanded,
                    searchQuery = searchQuery,
                    onBack = onBack,
                    onSelectMode = { showPrivateSection = it },
                    onToggleSearch = {
                        if (searchExpanded) searchQuery = ""
                        searchExpanded = !searchExpanded
                    },
                    onSearchQueryChange = { searchQuery = it },
                    onCloseAll = onCloseAll
                )
            }
        },
        bottomBar = {
            if (selectionMode) {
                TabSelectionActionDock(
                    selectedCount = activeSelectedIds.size,
                    hasGroupedSelected = visibleModeTabs.any { it.id in activeSelectedIds && it.groupId != null },
                    hasAwakeWebSelected = hasAwakeWebSelected,
                    onMoveToGroup = {
                        val chosen = visibleModeTabs.filter { it.id in activeSelectedIds }
                        if (chosen.isNotEmpty()) {
                            groupPickerTargets = chosen
                        }
                    },
                    onSleepSelected = {
                        onSleepTabs(activeSelectedIds)
                        selectionMode = false
                        selectedTabIds = emptySet()
                    },
                    onUngroupSelected = {
                        onRemoveTabsFromGroups(activeSelectedIds)
                        selectionMode = false
                        selectedTabIds = emptySet()
                    },
                    onCloseSelected = {
                        onCloseTabs(activeSelectedIds)
                        selectionMode = false
                        selectedTabIds = emptySet()
                    },
                    onDuplicateSelected = {
                        onDuplicateTabs(activeSelectedIds)
                        selectionMode = false
                        selectedTabIds = emptySet()
                    }
                )
            }
        },
        floatingActionButton = {
            if (!selectionMode) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrbitFloatingActionButton(
                        onClick = { onNewTab(true) },
                        icon = Icons.Outlined.Security,
                        contentDescription = stringResource(R.string.tabs_new_incognito),
                        containerColor = palette.panel,
                        contentColor = OrbitIncognitoPurple,
                        modifier = Modifier.testTag("new_incognito_tab_fab")
                    )
                    OrbitExtendedFloatingActionButton(
                        text = if (showPrivateSection) {
                            stringResource(R.string.tabs_new_incognito)
                        } else {
                            stringResource(R.string.tabs_new)
                        },
                        icon = Icons.Outlined.Add,
                        onClick = { onNewTab(showPrivateSection) },
                        containerColor = if (showPrivateSection) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("new_tab_fab")
                    )
                }
            }
        }
    ) { innerPadding ->
        OrbitAdaptiveContainer(
            modifier = Modifier
                .padding(innerPadding)
                .imePadding(),
            maxContentWidth = 1120.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
            TabViewModeSwitcherBar(
                selectedMode = tabViewMode,
                selectionMode = selectionMode,
                hasTabs = visibleModeTabs.isNotEmpty(),
                onSelectMode = onChangeViewMode,
                onToggleSelectionMode = {
                    selectionMode = !selectionMode
                    selectedTabIds = emptySet()
                },
                onAutoGroup = { onAutoGroupTabs(showPrivateSection) },
                onNewGroup = {
                    val chosen = if (selectionMode && activeSelectedIds.isNotEmpty()) {
                        visibleModeTabs.filter { it.id in activeSelectedIds }
                    } else {
                        listOfNotNull(
                            visibleModeTabs.firstOrNull { it.id == activeTabId }
                                ?: visibleModeTabs.firstOrNull()
                        )
                    }
                    if (chosen.isNotEmpty()) {
                        groupPickerTargets = chosen
                    }
                },
                onOpenSnapshots = onOpenSnapshots,
                onOpenSandboxes = onOpenSandboxes,
                recentlyClosedCount = recentlyClosedTabs.size,
                onOpenRecentlyClosed = { showRecentlyClosed = true },
                onRestoreLastClosed = if (showPrivateSection) null else onRestoreLastClosedTab
            )
            if (!selectionMode && visibleModeTabs.isNotEmpty()) {
                TabMemoryActionsBar(
                    totalCount = visibleModeTabs.size,
                    liveCount = liveCount,
                    sleepingCount = sleepingCount,
                    awakeBackgroundWebCount = awakeBackgroundWebCount,
                    duplicateCount = duplicateIds.size,
                    onSleepInactive = { onSleepInactiveTabs(showPrivateSection) },
                    onCleanDuplicates = { onCloseDuplicateTabs(showPrivateSection) },
                    onJumpToActive = {
                        val idx = computeActiveTabScrollIndex(
                            activeTabId, isFiltering, filteredTabs, activeGroups, tabsByGroupId, ungroupedVisibleTabs
                        )
                        if (idx >= 0) {
                            coroutineScope.launch {
                                if (tabViewMode == TabViewMode.CARD) gridState.animateScrollToItem(idx)
                                else listState.animateScrollToItem(idx)
                            }
                        }
                    }
                )
            }

            if (visibleModeTabs.isEmpty()) {
                OrbitEmptyState(
                    title = if (showPrivateSection) {
                        stringResource(R.string.tabs_private_empty_title)
                    } else {
                        stringResource(R.string.tabs_empty_title)
                    },
                    subtitle = null,
                    actionLabel = stringResource(R.string.tabs_new),
                    onActionClick = { onNewTab(showPrivateSection) },
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 72.dp)
                )
            } else if (isFiltering && filteredTabs.isEmpty()) {
                OrbitEmptyState(
                    title = stringResource(R.string.tabs_search_empty_title),
                    subtitle = null,
                    actionLabel = stringResource(R.string.action_clear),
                    onActionClick = { searchQuery = "" },
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 72.dp)
                )
            } else if (tabViewMode == TabViewMode.CARD) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 158.dp),
                    state = gridState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = OrbitSpacing.md,
                        end = OrbitSpacing.md,
                        top = 2.dp,
                        bottom = 96.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!isFiltering) {
                        items(activeGroups, key = { "group_${it.id}" }, contentType = { "tab_group" }) { group ->
                            val groupTabs = tabsByGroupId[group.id].orEmpty()
                            TabGroupGridCard(
                                group = group,
                                tabs = groupTabs,
                                activeTabId = activeTabId,
                                tabPreviewEnabled = tabPreviewEnabled,
                                themeMode = themeMode,
                                startBackgroundMode = startBackgroundMode,
                                startWallpaperUri = startWallpaperUri,
                                previewProvider = previewProvider,
                                onOpenGroup = { openedGroupId = group.id },
                                onEditGroup = { editingGroup = group },
                                onCloseGroup = { onCloseGroup(group.id) },
                                selectionMode = selectionMode,
                                selectedTabIds = activeSelectedIds,
                                onToggleGroupSelection = { toggleGroupSelection(groupTabs) }
                            )
                        }
                    }

                    val gridTabs = if (isFiltering) filteredTabs else ungroupedVisibleTabs
                    items(gridTabs, key = { it.id }, contentType = { "tab_item" }) { tab ->
                        TabGridCard(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            previewEnabled = tabPreviewEnabled,
                            previewBitmap = if (tabPreviewEnabled) previewProvider(tab.id, tab.url) else null,
                            themeMode = themeMode,
                            startBackgroundMode = startBackgroundMode,
                            startWallpaperUri = startWallpaperUri,
                            onSelect = { onSelectTab(tab.id) },
                            onClose = { onCloseTab(tab.id) },
                            onGroupAction = { groupPickerTargets = listOf(tab) },
                            selectionMode = selectionMode,
                            isSelected = tab.id in activeSelectedIds,
                            onToggleSelection = { toggleTabSelection(tab.id) },
                            onLongPress = { enterSelectionWithTab(tab) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = OrbitSpacing.md,
                        end = OrbitSpacing.md,
                        top = 2.dp,
                        bottom = 96.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    if (!isFiltering) {
                        items(activeGroups, key = { "group_${it.id}" }, contentType = { "tab_group" }) { group ->
                            val groupTabs = tabsByGroupId[group.id].orEmpty()
                            TabGroupSectionCard(
                                group = group,
                                tabs = groupTabs,
                                activeTabId = activeTabId,
                                tabViewMode = tabViewMode,
                                tabPreviewEnabled = tabPreviewEnabled,
                                themeMode = themeMode,
                                startBackgroundMode = startBackgroundMode,
                                startWallpaperUri = startWallpaperUri,
                                previewProvider = previewProvider,
                                onSelectTab = onSelectTab,
                                onCloseTab = onCloseTab,
                                onOpenGroupPickerForTab = { groupPickerTargets = listOf(it) },
                                onToggleCollapsed = { onToggleGroupCollapsed(group.id) },
                                onNewTabInGroup = { onNewTabInGroup(group.id, showPrivateSection) },
                                onEditGroup = { editingGroup = group },
                                onUngroup = { onUngroupTabs(group.id) },
                                onCloseGroup = { onCloseGroup(group.id) },
                                selectionMode = selectionMode,
                                selectedTabIds = activeSelectedIds,
                                onToggleTabSelection = toggleTabSelection,
                                onToggleGroupSelection = { toggleGroupSelection(groupTabs) },
                                onLongPressTab = enterSelectionWithTab
                            )
                        }
                    }

                    val listTabs = if (isFiltering) filteredTabs else ungroupedVisibleTabs
                    items(listTabs, key = { it.id }, contentType = { "tab_item" }) { tab ->
                        TabListRow(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            previewEnabled = tabPreviewEnabled,
                            previewBitmap = if (tabPreviewEnabled) previewProvider(tab.id, tab.url) else null,
                            themeMode = themeMode,
                            startBackgroundMode = startBackgroundMode,
                            startWallpaperUri = startWallpaperUri,
                            onSelect = { onSelectTab(tab.id) },
                            onClose = { onCloseTab(tab.id) },
                            onGroupAction = { groupPickerTargets = listOf(tab) },
                            selectionMode = selectionMode,
                            isSelected = tab.id in activeSelectedIds,
                            onToggleSelection = { toggleTabSelection(tab.id) },
                            onLongPress = { enterSelectionWithTab(tab) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
        }
    }

    TabsOverlays(
        openedGroup = openedGroup,
        openedGroupTabs = openedGroupTabs,
        groupPickerTargets = groupPickerTargets,
        editingGroup = editingGroup,
        tabGroups = tabGroups,
        tabCountsByGroupId = tabCountsByGroupId,
        activeTabId = activeTabId,
        tabPreviewEnabled = tabPreviewEnabled,
        themeMode = themeMode,
        startBackgroundMode = startBackgroundMode,
        startWallpaperUri = startWallpaperUri,
        previewProvider = previewProvider,
        onSelectTab = onSelectTab,
        onCloseTab = onCloseTab,
        onNewTabInGroup = onNewTabInGroup,
        onOpenGroupPicker = { groupPickerTargets = it },
        onClearGroupPicker = { groupPickerTargets = emptyList() },
        onEditGroup = { editingGroup = it },
        onClearEditingGroup = { editingGroup = null },
        onDismissOpenedGroup = { openedGroupId = null },
        onUngroupTabs = onUngroupTabs,
        onCloseGroup = onCloseGroup,
        onAssignTabsToGroup = onAssignTabsToGroup,
        onCreateGroupForTabs = onCreateGroupForTabs,
        onRemoveTabsFromGroups = onRemoveTabsFromGroups,
        onCloseTabs = onCloseTabs,
        onRenameRecolorGroup = onRenameRecolorGroup,
        onClearSelection = {
            selectionMode = false
            selectedTabIds = emptySet()
        },
        showRecentlyClosed = showRecentlyClosed,
        recentlyClosedTabs = recentlyClosedTabs,
        onRestoreClosedTab = onRestoreClosedTab,
        onRemoveRecentlyClosedTab = onRemoveRecentlyClosedTab,
        onClearRecentlyClosedTabs = onClearRecentlyClosedTabs,
        onDismissRecentlyClosed = { showRecentlyClosed = false },
        onDuplicateTabs = onDuplicateTabs
    )
}
