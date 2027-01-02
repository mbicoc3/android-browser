package com.example.feature.browser.viewmodel

import com.example.core.common.UrlUtils
import com.example.core.ui.theme.DEFAULT_TAB_GROUP_COLOR_HEX
import com.example.core.ui.theme.OrbitTabGroupColors
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.repository.BrowserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

internal class BrowserTabGroupHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val repository: BrowserRepository
) {

    fun createGroupForTab(
        tabId: String,
        title: String,
        colorHex: Long = nextGroupColorHex()
    ) = createGroupForTabs(setOf(tabId), title, colorHex)

    fun createGroupForTabs(
        tabIds: Set<String>,
        title: String,
        colorHex: Long = nextGroupColorHex()
    ) {
        val current = uiState.value
        val firstTab = current.tabs.firstOrNull { it.id in tabIds } ?: return
        val matchingTabs = current.tabs.filter { it.id in tabIds && it.isIncognito == firstTab.isIncognito }
        if (matchingTabs.isEmpty()) return
        val matchingIds = matchingTabs.map { it.id }.toSet()
        val cleanTitle = title.trim().ifBlank { suggestGroupTitle(firstTab.url) }
        val newGroup = TabGroupModel(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            colorHex = colorHex,
            isCollapsed = false,
            isIncognito = firstTab.isIncognito,
            position = (current.tabGroups.maxOfOrNull { it.position } ?: -1) + 1
        )
        uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id in matchingIds) tab.copy(groupId = newGroup.id) else tab
            }
            val activeGroupIds = updatedTabs.mapNotNull { it.groupId }.toSet()
            val updatedGroups = (state.tabGroups + newGroup).filter { it.id in activeGroupIds }
            state.copy(
                tabs = updatedTabs,
                tabGroups = updatedGroups,
                statusBanner = if (matchingIds.size == 1) {
                    "Moved to ${newGroup.title}"
                } else {
                    "Grouped ${matchingIds.size} tabs in ${newGroup.title}"
                }
            )
        }
        val updatedSnapshot = uiState.value
        scope.launch {
            if (!newGroup.isIncognito) {
                repository.saveTabGroup(newGroup)
                persistStandardTabOrder(updatedSnapshot)
            }
            syncPrunedStandardGroups()
        }
    }

    fun assignTabToGroup(tabId: String, groupId: String) =
        assignTabsToGroup(setOf(tabId), groupId)

    fun assignTabsToGroup(tabIds: Set<String>, groupId: String) {
        val current = uiState.value
        val targetGroup = current.tabGroups.firstOrNull { it.id == groupId } ?: return
        val eligibleTabs = current.tabs.filter {
            it.id in tabIds && it.isIncognito == targetGroup.isIncognito && it.groupId != groupId
        }
        if (eligibleTabs.isEmpty()) return
        val eligibleIds = eligibleTabs.map { it.id }.toSet()

        uiState.update { state ->
            val updatedTabs = state.tabs.map { t ->
                if (t.id in eligibleIds) t.copy(groupId = groupId) else t
            }
            val activeGroupIds = updatedTabs.mapNotNull { it.groupId }.toSet()
            val updatedGroups = state.tabGroups
                .map { g -> if (g.id == groupId) g.copy(isCollapsed = false) else g }
                .filter { it.id in activeGroupIds }
            state.copy(
                tabs = updatedTabs,
                tabGroups = updatedGroups,
                statusBanner = if (eligibleIds.size == 1) {
                    "Moved to ${targetGroup.title}"
                } else {
                    "Moved ${eligibleIds.size} tabs to ${targetGroup.title}"
                }
            )
        }
        val updatedSnapshot = uiState.value
        scope.launch {
            if (!targetGroup.isIncognito) {
                updatedSnapshot.tabGroups.firstOrNull { it.id == groupId }?.let {
                    repository.saveTabGroup(it)
                }
                persistStandardTabOrder(updatedSnapshot)
            }
            syncPrunedStandardGroups()
        }
    }

    fun removeTabFromGroup(tabId: String) =
        removeTabsFromGroups(setOf(tabId))

    fun removeTabsFromGroups(tabIds: Set<String>) {
        val affectedTabs = uiState.value.tabs.filter { it.id in tabIds && it.groupId != null }
        if (affectedTabs.isEmpty()) return
        val affectedIds = affectedTabs.map { it.id }.toSet()
        uiState.update { state ->
            val updatedTabs = state.tabs.map { t ->
                if (t.id in affectedIds) t.copy(groupId = null) else t
            }
            val activeGroupIds = updatedTabs.mapNotNull { it.groupId }.toSet()
            state.copy(
                tabs = updatedTabs,
                tabGroups = state.tabGroups.filter { it.id in activeGroupIds },
                statusBanner = if (affectedIds.size == 1) {
                    "Removed from group"
                } else {
                    "Removed ${affectedIds.size} tabs from groups"
                }
            )
        }
        val updatedSnapshot = uiState.value
        val hasStandard = affectedTabs.any { !it.isIncognito }
        scope.launch {
            if (hasStandard) {
                persistStandardTabOrder(updatedSnapshot)
            }
            syncPrunedStandardGroups()
        }
    }

    fun renameAndRecolorGroup(groupId: String, title: String, colorHex: Long) {
        val existing = uiState.value.tabGroups.firstOrNull { it.id == groupId } ?: return
        val updated = existing.copy(
            title = title.trim().ifBlank { existing.title },
            colorHex = colorHex
        )
        uiState.update { state ->
            state.copy(tabGroups = state.tabGroups.map { if (it.id == groupId) updated else it })
        }
        scope.launch {
            if (!updated.isIncognito) repository.saveTabGroup(updated)
        }
    }

    fun toggleGroupCollapsed(groupId: String) {
        val existing = uiState.value.tabGroups.firstOrNull { it.id == groupId } ?: return
        val updated = existing.copy(isCollapsed = !existing.isCollapsed)
        uiState.update { state ->
            state.copy(tabGroups = state.tabGroups.map { if (it.id == groupId) updated else it })
        }
        scope.launch {
            if (!updated.isIncognito) repository.saveTabGroup(updated)
        }
    }

    fun ungroupAllInGroup(groupId: String) {
        val affectedTabs = uiState.value.tabs.filter { it.groupId == groupId }
        val wasIncognito = uiState.value.tabGroups.firstOrNull { it.id == groupId }?.isIncognito == true
        uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.groupId == groupId) tab.copy(groupId = null) else tab
                },
                tabGroups = state.tabGroups.filterNot { it.id == groupId }
            )
        }
        if (!wasIncognito) {
            val updatedSnapshot = uiState.value
            scope.launch {
                if (affectedTabs.isNotEmpty()) {
                    persistStandardTabOrder(updatedSnapshot)
                }
                repository.deleteTabGroup(groupId)
            }
        }
    }

    fun closeGroupAndTabs(
        groupId: String,
        activationHistory: List<String> = emptyList(),
        onDestroyTab: (String) -> Unit
    ): Set<String> {
        val current = uiState.value
        val toClose = current.tabs.filter { it.groupId == groupId }
        val closedIds = toClose.map { it.id }.toSet()
        val wasIncognito = current.tabGroups.firstOrNull { it.id == groupId }?.isIncognito == true
        toClose.forEach { onDestroyTab(it.id) }

        val remaining = current.tabs.filterNot { it.id in closedIds }
        if (remaining.isEmpty()) {
            val replacement = BrowserTabModel(
                id = UUID.randomUUID().toString(),
                isDesktopMode = current.preferences.desktopModeDefault
            )
            uiState.update {
                it.copy(
                    tabs = listOf(replacement),
                    tabGroups = emptyList(),
                    activeTabId = replacement.id,
                    omniboxText = "",
                    blockedSiteHint = null
                )
            }
            scope.launch {
                if (!wasIncognito) repository.deleteTabGroup(groupId)
                repository.saveStandardTab(replacement, isActive = true, position = 0)
            }
        } else {
            val pickedNext = BrowserTabSelectionHelper.selectNextActiveAfterClose(
                originalTabs = current.tabs,
                closedIds = closedIds,
                previousActiveTabId = current.activeTabId,
                activationHistory = activationHistory
            ) ?: remaining.last()
            val now = System.currentTimeMillis()
            val wokenRemaining = remaining.map { tab ->
                if (tab.id == pickedNext.id) tab.copy(isSleeping = false, lastActiveAt = now) else tab
            }
            val nextActive = wokenRemaining.firstOrNull { it.id == pickedNext.id } ?: pickedNext
            val remainingGroupIds = wokenRemaining.mapNotNull { it.groupId }.toSet()
            uiState.update {
                it.copy(
                    tabs = wokenRemaining,
                    tabGroups = it.tabGroups.filter { g -> g.id != groupId && g.id in remainingGroupIds },
                    activeTabId = nextActive.id,
                    omniboxText = if (UrlUtils.isStartPage(nextActive.url)) "" else nextActive.url,
                    blockedSiteHint = it.blockedSiteHint?.takeIf { hint -> hint.tabId == nextActive.id }
                )
            }
            scope.launch {
                toClose.filter { !it.isIncognito }.forEach { repository.deleteStandardTab(it.id) }
                if (!wasIncognito) repository.deleteTabGroup(groupId)
                if (!nextActive.isIncognito) repository.setActiveStandardTab(nextActive.id)
            }
        }
        return closedIds
    }

    fun autoGroupTabsByDomain(isIncognitoMode: Boolean) {
        val current = uiState.value
        val modeTabs = current.tabs.filter { it.isIncognito == isIncognitoMode }
        val modeGroups = current.tabGroups.filter { it.isIncognito == isIncognitoMode }
        val existingDomainToGroupId = mutableMapOf<String, String>()
        modeGroups.forEach { group ->
            modeTabs.filter { it.groupId == group.id }.forEach { tab ->
                domainKeyForTab(tab)?.let { key ->
                    existingDomainToGroupId.putIfAbsent(key, group.id)
                }
            }
        }

        val ungroupedByDomain = linkedMapOf<String, MutableList<BrowserTabModel>>()
        val updatedGroupAssignments = mutableMapOf<String, String>()
        modeTabs.filter { it.groupId == null }.forEach { tab ->
            val key = domainKeyForTab(tab) ?: return@forEach
            val existingGroupId = existingDomainToGroupId[key]
            if (existingGroupId != null) {
                updatedGroupAssignments[tab.id] = existingGroupId
            } else {
                ungroupedByDomain.getOrPut(key) { mutableListOf() }.add(tab)
            }
        }

        val newGroups = mutableListOf<TabGroupModel>()
        var nextPos = (current.tabGroups.maxOfOrNull { it.position } ?: -1) + 1
        var colorIdx = current.tabGroups.size
        ungroupedByDomain.forEach { (key, matchingTabs) ->
            if (matchingTabs.size >= 2) {
                val color = OrbitTabGroupColors[colorIdx % OrbitTabGroupColors.size].second
                colorIdx++
                val group = TabGroupModel(
                    id = UUID.randomUUID().toString(),
                    title = formatDomainLabel(key),
                    colorHex = color,
                    isCollapsed = false,
                    isIncognito = isIncognitoMode,
                    position = nextPos++
                )
                newGroups += group
                matchingTabs.forEach { tab -> updatedGroupAssignments[tab.id] = group.id }
            }
        }

        if (updatedGroupAssignments.isEmpty()) {
            uiState.update { it.copy(statusBanner = "No matching domains to group") }
            return
        }

        uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    updatedGroupAssignments[tab.id]?.let { gid -> tab.copy(groupId = gid) } ?: tab
                },
                tabGroups = state.tabGroups + newGroups,
                statusBanner = "Grouped ${updatedGroupAssignments.size} tabs"
            )
        }
        if (!isIncognitoMode) {
            val updatedSnapshot = uiState.value
            scope.launch {
                newGroups.forEach { repository.saveTabGroup(it) }
                persistStandardTabOrder(updatedSnapshot)
            }
        }
    }

    private suspend fun persistStandardTabOrder(snapshot: BrowserUiState) {
        val activeStandardId = snapshot.tabs.firstOrNull {
            it.id == snapshot.activeTabId && !it.isIncognito
        }?.id
        repository.syncStandardTabOrder(snapshot.tabs, activeStandardId)
    }

    fun pruneEmptyGroupsAfterTabRemoval() {
        uiState.update { state ->
            val activeIds = state.tabs.mapNotNull { it.groupId }.toSet()
            state.copy(tabGroups = state.tabGroups.filter { it.id in activeIds })
        }
        scope.launch { syncPrunedStandardGroups() }
    }

    private suspend fun syncPrunedStandardGroups() {
        val state = uiState.value
        val activeIds = state.tabs.mapNotNull { it.groupId }.toSet()
        repository.loadTabGroups()
            .filter { it.id !in activeIds }
            .forEach { repository.deleteTabGroup(it.id) }
    }

    private fun nextGroupColorHex(): Long {
        val count = uiState.value.tabGroups.size
        return OrbitTabGroupColors.getOrNull(count % OrbitTabGroupColors.size)?.second
            ?: DEFAULT_TAB_GROUP_COLOR_HEX
    }

    companion object {
        fun suggestGroupTitle(url: String): String {
            if (UrlUtils.isStartPage(url) || url.startsWith("file://", ignoreCase = true)) {
                return "Group"
            }
            val key = extractBaseDomainKey(url) ?: return "Group"
            return formatDomainLabel(key)
        }

        private fun domainKeyForTab(tab: BrowserTabModel): String? {
            if (UrlUtils.isStartPage(tab.url) || tab.url.startsWith("file://", ignoreCase = true)) {
                return null
            }
            return extractBaseDomainKey(tab.url)
        }

        private fun extractBaseDomainKey(url: String): String? {
            val host = UrlUtils.extractHost(url)
                .lowercase(Locale.US)
                .removePrefix("www.")
                .removePrefix("m.")
                .removePrefix("mobile.")
                .trim()
            if (host.isBlank() || host == "localhost") return null
            val parts = host.split('.').filter { it.isNotBlank() }
            return when {
                parts.size >= 3 && parts[parts.size - 2].length <= 3 -> parts[parts.size - 3]
                parts.size >= 2 -> parts[parts.size - 2]
                else -> parts.firstOrNull()
            }?.takeIf { it.isNotBlank() }
        }

        private fun formatDomainLabel(key: String): String = when (key.lowercase(Locale.US)) {
            "github" -> "GitHub"
            "youtube" -> "YouTube"
            "stackoverflow" -> "StackOverflow"
            "linkedin" -> "LinkedIn"
            else -> key.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        }
    }
}
