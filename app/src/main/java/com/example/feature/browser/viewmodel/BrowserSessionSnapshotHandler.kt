package com.example.feature.browser.viewmodel

import com.example.core.common.UrlUtils
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.sandbox.model.SandboxModel
import com.example.feature.snapshots.model.SessionSnapshotModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class BrowserSessionSnapshotHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val repository: BrowserRepository,
    private val pendingLoadUrls: ConcurrentHashMap<String, String>,
    private val onClearTabTracking: (String) -> Unit,
    private val onEmitWebCommand: (WebCommand) -> Unit
) {
    fun restoreSnapshot(
        snapshot: SessionSnapshotModel,
        replaceCurrent: Boolean
    ) {
        val entries = snapshot.payload.tabs
        if (entries.isEmpty()) return

        val current = uiState.value
        val sandboxMap: Map<String, SandboxModel> = current.sandboxes.associateBy { it.id }

        val existingStandardGroups = current.tabGroups.filter { !it.isIncognito }
        val baseGroupPosition = if (replaceCurrent) 0 else {
            (existingStandardGroups.maxOfOrNull { it.position } ?: -1) + 1
        }

        val groupIdMap = mutableMapOf<String, String>()
        val restoredGroups = snapshot.payload.groups.mapIndexed { idx, groupEntry ->
            val newId = UUID.randomUUID().toString()
            groupIdMap[groupEntry.groupKey] = newId
            TabGroupModel(
                id = newId,
                title = groupEntry.title,
                colorHex = groupEntry.colorHex,
                isCollapsed = groupEntry.isCollapsed,
                isIncognito = false,
                position = baseGroupPosition + idx
            )
        }

        var chosenActiveId: String? = null
        val restoredTabs = entries.map { entry ->
            val newId = UUID.randomUUID().toString()
            if (entry.isActive && chosenActiveId == null) {
                chosenActiveId = newId
            }
            val sb = entry.sandboxId?.let { sandboxMap[it] }
            val isStart = UrlUtils.isStartPage(entry.url)
            BrowserTabModel(
                id = newId,
                title = entry.title.ifBlank {
                    if (isStart) "Start Page" else UrlUtils.extractHost(entry.url)
                },
                url = entry.url.ifBlank { UrlUtils.START_PAGE_URL },
                isIncognito = false,
                isDesktopMode = entry.isDesktopMode,
                isLoading = false,
                progress = if (isStart) 0 else 100,
                sandboxId = sb?.id,
                sandboxName = sb?.name,
                sandboxProfileName = sb?.profileName,
                sandboxColorHex = sb?.colorHex,
                groupId = entry.groupKey?.let { groupIdMap[it] }
            )
        }

        val targetActiveTab = restoredTabs.firstOrNull { it.id == chosenActiveId } ?: restoredTabs.first()

        if (replaceCurrent) {
            val oldStandardTabs = current.tabs.filter { !it.isIncognito }
            oldStandardTabs.forEach { oldTab ->
                pendingLoadUrls.remove(oldTab.id)
                onClearTabTracking(oldTab.id)
                onEmitWebCommand(WebCommand.DestroyTab(oldTab.id))
            }
            val preservedIncognitoTabs = current.tabs.filter { it.isIncognito }
            val preservedIncognitoGroups = current.tabGroups.filter { it.isIncognito }
            val mergedTabs = restoredTabs + preservedIncognitoTabs
            val mergedGroups = restoredGroups + preservedIncognitoGroups

            uiState.update { state ->
                state.copy(
                    tabs = mergedTabs,
                    tabGroups = mergedGroups,
                    activeTabId = targetActiveTab.id,
                    isOmniboxFocused = false,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    findInPageVisible = false,
                    omniboxText = if (UrlUtils.isStartPage(targetActiveTab.url)) "" else targetActiveTab.url,
                    statusBanner = "Restored \"${snapshot.name}\""
                )
            }
            if (!UrlUtils.isStartPage(targetActiveTab.url)) {
                pendingLoadUrls[targetActiveTab.id] = targetActiveTab.url
                onEmitWebCommand(WebCommand.LoadUrl(targetActiveTab.id, targetActiveTab.url))
            }
            scope.launch {
                repository.replaceStandardSession(
                    tabs = restoredTabs,
                    activeTabId = targetActiveTab.id,
                    groups = restoredGroups
                )
            }
        } else {
            val existingStandardTabsCount = current.tabs.count { !it.isIncognito }
            val mergedTabs = current.tabs + restoredTabs
            val mergedGroups = current.tabGroups + restoredGroups

            uiState.update { state ->
                state.copy(
                    tabs = mergedTabs,
                    tabGroups = mergedGroups,
                    activeTabId = targetActiveTab.id,
                    isOmniboxFocused = false,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    findInPageVisible = false,
                    omniboxText = if (UrlUtils.isStartPage(targetActiveTab.url)) "" else targetActiveTab.url,
                    statusBanner = "Added ${restoredTabs.size} tabs from \"${snapshot.name}\""
                )
            }
            if (!UrlUtils.isStartPage(targetActiveTab.url)) {
                pendingLoadUrls[targetActiveTab.id] = targetActiveTab.url
                onEmitWebCommand(WebCommand.LoadUrl(targetActiveTab.id, targetActiveTab.url))
            }
            scope.launch {
                repository.appendStandardSession(
                    tabs = restoredTabs,
                    startPosition = existingStandardTabsCount,
                    activeTabId = targetActiveTab.id,
                    groups = restoredGroups
                )
            }
        }
    }
}
