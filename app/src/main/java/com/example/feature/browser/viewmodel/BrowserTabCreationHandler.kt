package com.example.feature.browser.viewmodel

import com.example.core.common.UrlUtils
import com.example.core.database.entity.BrowserTabEntity
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.sandbox.model.SandboxModel
import com.example.feature.sandbox.repository.SandboxRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles initial tab restoration, new tab / extension tab / sandbox tab creation,
 * incognito start-page toggling, and sandbox lifecycle hooks.
 */
internal class BrowserTabCreationHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val hasPreferencesLoaded: MutableStateFlow<Boolean>,
    private val repository: BrowserRepository,
    private val sandboxRepository: SandboxRepository?,
    private val pendingLoadUrls: ConcurrentHashMap<String, String>,
    private val discardSavedStateTabs: MutableSet<String>,
    private val historyTracker: BrowserTabHistoryTracker,
    private val onClearTabTracking: (String) -> Unit,
    private val onEmitWebCommand: (WebCommand) -> Unit,
    private val onSelectTab: (String) -> Unit,
    private val onCloseTabs: (Set<String>, Boolean) -> Unit
) {

    private var initialRestoreJob: Job? = null

    fun cancelInitialRestore() {
        initialRestoreJob?.cancel()
    }

    fun restoreInitialTabs() {
        initialRestoreJob = scope.launch {
            val (saved, savedGroups, sandboxMap, prefsSnapshot) = withContext(Dispatchers.IO) {
                val tabs = repository.loadSavedTabs()
                val groups = repository.loadTabGroups()
                val sandboxes = sandboxRepository?.getAllSnapshot()?.associateBy { it.id }.orEmpty()
                val prefs = if (tabs.isNotEmpty()) repository.preferencesFlow.first() else null
                InitialRestoreData(tabs, groups, sandboxes, prefs)
            }
            val savedGroupIds = savedGroups.map { it.id }.toSet()
            val earlyTabs = uiState.value.tabs
            val earlyActiveId = uiState.value.activeTabId
            if (saved.isEmpty()) {
                if (earlyTabs.isNotEmpty()) return@launch
                val firstTab = BrowserTabModel(
                    id = UUID.randomUUID().toString(),
                    isDesktopMode = uiState.value.preferences.desktopModeDefault
                )
                uiState.update {
                    it.copy(
                        tabs = listOf(firstTab),
                        tabGroups = emptyList(),
                        activeTabId = firstTab.id,
                        omniboxText = ""
                    )
                }
                historyTracker.recordActiveTab(null, firstTab.id)
                withContext(Dispatchers.IO) {
                    repository.clearAllTabGroups()
                    if (uiState.value.tabs.any { it.id == firstTab.id }) {
                        repository.saveStandardTab(firstTab, isActive = true, position = 0)
                    }
                }
            } else {
                val resolvedPrefs = prefsSnapshot ?: uiState.value.preferences
                val activeIdHint = saved.firstOrNull { it.isActive }?.id ?: saved.first().id
                val mapped = saved.map { entity ->
                    val sb = entity.sandboxId?.let { sandboxMap[it] }
                    val isStart = UrlUtils.isStartPage(entity.url)
                    val isColdSleeping = resolvedPrefs.ramSaverEnabled && !isStart && entity.id != activeIdHint
                    BrowserTabModel(
                        id = entity.id,
                        title = entity.title,
                        url = entity.url,
                        isIncognito = false,
                        isDesktopMode = entity.isDesktopMode,
                        sandboxId = sb?.id ?: entity.sandboxId,
                        sandboxName = sb?.name,
                        sandboxProfileName = sb?.profileName,
                        sandboxColorHex = sb?.colorHex,
                        groupId = entity.groupId?.takeIf { it in savedGroupIds },
                        isSleeping = isColdSleeping,
                        lastActiveAt = entity.updatedAt
                    )
                }
                val savedIds = mapped.map { it.id }.toSet()
                val preservedEarlyTabs = earlyTabs.filter { it.id !in savedIds }
                val mergedTabs = mapped + preservedEarlyTabs
                val activeTabGroupIds = mergedTabs.mapNotNull { it.groupId }.toSet()
                val mergedGroups = (savedGroups + uiState.value.tabGroups)
                    .distinctBy { it.id }
                    .filter { it.id in activeTabGroupIds }
                val activeId = preservedEarlyTabs.firstOrNull { it.id == earlyActiveId }?.id
                    ?: preservedEarlyTabs.lastOrNull()?.id
                    ?: activeIdHint
                val activeUrl = mergedTabs.firstOrNull { it.id == activeId }?.url.orEmpty()
                val finalTabs = mergedTabs.map { tab ->
                    if (tab.id == activeId && tab.isSleeping) {
                        tab.copy(isSleeping = false, lastActiveAt = System.currentTimeMillis())
                    } else tab
                }
                val shouldApplyPrefsSnapshot = prefsSnapshot != null && !hasPreferencesLoaded.value
                uiState.update {
                    it.copy(
                        preferences = if (shouldApplyPrefsSnapshot) prefsSnapshot else it.preferences,
                        tabs = finalTabs,
                        tabGroups = mergedGroups,
                        activeTabId = activeId,
                        omniboxText = if (UrlUtils.isStartPage(activeUrl)) "" else activeUrl
                    )
                }
                if (shouldApplyPrefsSnapshot) {
                    hasPreferencesLoaded.value = true
                }
                historyTracker.seedHistory(finalTabs, activeId)
                val orphanGroups = savedGroups.filter { it.id !in activeTabGroupIds }
                if (orphanGroups.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        orphanGroups.forEach { repository.deleteTabGroup(it.id) }
                    }
                }
            }
        }
    }

    fun toggleStartIncognito() {
        val current = uiState.value
        val activeIsIncognito = current.activeTab?.isIncognito == true
        if (activeIsIncognito) {
            val standardTab = current.tabs
                .filter { !it.isIncognito }
                .maxByOrNull { it.lastActiveAt }
            if (standardTab != null) {
                onSelectTab(standardTab.id)
            } else {
                openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = false)
            }
        } else {
            val existingIncognitoStart = current.tabs
                .filter { it.isIncognito && UrlUtils.isStartPage(it.url) }
                .maxByOrNull { it.lastActiveAt }
            if (existingIncognitoStart != null) {
                onSelectTab(existingIncognitoStart.id)
            } else {
                openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = true)
            }
        }
    }

    fun openUrlInNewTab(
        url: String,
        isIncognito: Boolean = false,
        groupId: String? = null,
        sandboxId: String? = null,
        sandboxName: String? = null,
        sandboxProfileName: String? = null,
        sandboxColorHex: Long? = null,
        isDesktopMode: Boolean? = null
    ) {
        val now = System.currentTimeMillis()
        val effectiveSandboxId = if (isIncognito) null else sandboxId?.takeIf { it.isNotBlank() }
        val effectiveSandboxName = if (isIncognito) null else sandboxName?.takeIf { it.isNotBlank() }
        val effectiveSandboxProfile = if (isIncognito) null else sandboxProfileName?.takeIf { it.isNotBlank() }
        val effectiveSandboxColor = if (isIncognito || effectiveSandboxId == null && effectiveSandboxProfile == null) {
            null
        } else {
            sandboxColorHex
        }
        val validGroupId = groupId?.takeIf { gid ->
            uiState.value.tabGroups.any { it.id == gid && it.isIncognito == isIncognito }
        }
        val newTab = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            title = if (UrlUtils.isStartPage(url)) "Start Page" else UrlUtils.extractHost(url),
            url = url,
            isIncognito = isIncognito,
            isDesktopMode = isDesktopMode ?: uiState.value.preferences.desktopModeDefault,
            sandboxId = effectiveSandboxId,
            sandboxName = effectiveSandboxName,
            sandboxProfileName = effectiveSandboxProfile,
            sandboxColorHex = effectiveSandboxColor,
            isLoading = !UrlUtils.isStartPage(url),
            progress = if (UrlUtils.isStartPage(url)) 0 else 10,
            groupId = validGroupId,
            lastActiveAt = now
        )
        var previousTabId = ""
        uiState.update { state ->
            val prevId = state.activeTabId
            previousTabId = prevId
            val updatedExisting = state.tabs.map { tab ->
                if (tab.id == prevId) tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L)) else tab
            }
            state.copy(
                tabs = updatedExisting + newTab,
                activeTabId = newTab.id,
                isOmniboxFocused = false,
                suggestions = emptyList(),
                omniboxText = if (UrlUtils.isStartPage(url)) "" else url
            )
        }
        historyTracker.recordActiveTab(previousTabId, newTab.id)
        scope.launch {
            val idx = uiState.value.tabs.indexOfFirst { it.id == newTab.id }.coerceAtLeast(0)
            repository.saveStandardTab(newTab, isActive = true, position = idx)
            if (!newTab.isIncognito) repository.setActiveStandardTab(newTab.id)
        }
        if (!UrlUtils.isStartPage(url)) {
            pendingLoadUrls[newTab.id] = url
            onEmitWebCommand(WebCommand.LoadUrl(newTab.id, url))
        }
    }

    fun openExtensionCreatedTab(
        url: String,
        selectTab: Boolean = true,
        isIncognito: Boolean = false,
        sandboxId: String? = null,
        sandboxName: String? = null,
        sandboxProfileName: String? = null,
        sandboxColorHex: Long? = null,
        groupId: String? = null,
        isDesktopMode: Boolean? = null
    ): BrowserTabModel {
        val now = System.currentTimeMillis()
        val effectiveUrl = url.trim().ifBlank { UrlUtils.START_PAGE_URL }
        val isStart = UrlUtils.isStartPage(effectiveUrl)
        val effectiveSandboxId = if (isIncognito) null else sandboxId?.takeIf { it.isNotBlank() }
        val effectiveSandboxName = if (isIncognito) null else sandboxName?.takeIf { it.isNotBlank() }
        val effectiveSandbox = if (isIncognito) null else sandboxProfileName?.takeIf { it.isNotBlank() }
        val effectiveSandboxColor = if (isIncognito || effectiveSandboxId == null && effectiveSandbox == null) {
            null
        } else {
            sandboxColorHex
        }
        val validGroupId = groupId?.takeIf { gid ->
            uiState.value.tabGroups.any { it.id == gid && it.isIncognito == isIncognito }
        }
        val newTab = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            title = if (isStart) "Start Page" else UrlUtils.extractHost(effectiveUrl),
            url = effectiveUrl,
            isIncognito = isIncognito,
            isDesktopMode = isDesktopMode ?: uiState.value.preferences.desktopModeDefault,
            sandboxId = effectiveSandboxId,
            sandboxName = effectiveSandboxName,
            sandboxProfileName = effectiveSandbox,
            sandboxColorHex = effectiveSandboxColor,
            isLoading = !isStart,
            progress = if (isStart) 0 else 15,
            groupId = validGroupId,
            lastActiveAt = now
        )
        var previousTabId = ""
        uiState.update { state ->
            val prevId = state.activeTabId
            previousTabId = prevId
            val updatedExisting = state.tabs.map { tab ->
                if (tab.id == prevId && selectTab) tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L)) else tab
            }
            val nextActiveId = if (selectTab) newTab.id else state.activeTabId
            state.copy(
                tabs = updatedExisting + newTab,
                activeTabId = nextActiveId,
                isOmniboxFocused = if (selectTab) false else state.isOmniboxFocused,
                suggestions = if (selectTab) emptyList() else state.suggestions,
                omniboxText = if (selectTab) {
                    if (isStart) "" else effectiveUrl
                } else {
                    state.omniboxText
                }
            )
        }
        if (selectTab) {
            historyTracker.recordActiveTab(previousTabId, newTab.id)
        }
        scope.launch {
            val idx = uiState.value.tabs.indexOfFirst { it.id == newTab.id }.coerceAtLeast(0)
            repository.saveStandardTab(newTab, isActive = selectTab, position = idx)
            if (selectTab && !newTab.isIncognito) {
                repository.setActiveStandardTab(newTab.id)
            }
        }
        return newTab
    }

    fun openUrlInSandbox(url: String, sandbox: SandboxModel) {
        val now = System.currentTimeMillis()
        val targetUrl = when {
            !UrlUtils.isStartPage(url) && url.isNotBlank() -> url
            sandbox.startUrl.isNotBlank() -> sandbox.startUrl
            else -> UrlUtils.START_PAGE_URL
        }
        val isStart = UrlUtils.isStartPage(targetUrl)
        val newTab = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            title = if (isStart) sandbox.name else UrlUtils.extractHost(targetUrl),
            url = targetUrl,
            isIncognito = false,
            isDesktopMode = uiState.value.preferences.desktopModeDefault,
            isLoading = !isStart,
            progress = if (isStart) 0 else 10,
            sandboxId = sandbox.id,
            sandboxName = sandbox.name,
            sandboxProfileName = sandbox.profileName,
            sandboxColorHex = sandbox.colorHex,
            lastActiveAt = now
        )
        var previousTabId = ""
        uiState.update { state ->
            val prevId = state.activeTabId
            previousTabId = prevId
            val updatedExisting = state.tabs.map { tab ->
                if (tab.id == prevId) tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L)) else tab
            }
            state.copy(
                tabs = updatedExisting + newTab,
                activeTabId = newTab.id,
                isOmniboxFocused = false,
                suggestions = emptyList(),
                omniboxText = if (isStart) "" else targetUrl,
                statusBanner = "Opened in ${sandbox.name} sandbox"
            )
        }
        historyTracker.recordActiveTab(previousTabId, newTab.id)
        scope.launch {
            val idx = uiState.value.tabs.indexOfFirst { it.id == newTab.id }.coerceAtLeast(0)
            repository.saveStandardTab(newTab, isActive = true, position = idx)
            repository.setActiveStandardTab(newTab.id)
            sandboxRepository?.touchLastUsed(sandbox.id)
        }
        if (!isStart) {
            pendingLoadUrls[newTab.id] = targetUrl
            onEmitWebCommand(WebCommand.LoadUrl(newTab.id, targetUrl))
        }
    }

    fun createSandboxAndOpenUrl(
        name: String,
        targetUrl: String,
        colorHex: Long,
        iconKey: String,
        keepLongTerm: Boolean,
        openNow: Boolean = true
    ) {
        val repo = sandboxRepository ?: return
        scope.launch {
            val created = repo.createSandbox(
                name = name,
                rawSiteUrl = targetUrl,
                colorHex = colorHex,
                iconKey = iconKey,
                keepLongTerm = keepLongTerm,
                searchEngine = uiState.value.preferences.searchEngine
            )
            if (openNow) {
                openUrlInSandbox(targetUrl, created)
            } else {
                uiState.update { it.copy(statusBanner = "Created sandbox \"${created.name}\"") }
            }
        }
    }

    fun closeTabsForSandbox(sandboxId: String) {
        val matchingIds = uiState.value.tabs
            .filter { it.sandboxId == sandboxId }
            .map { it.id }
            .toSet()
        if (matchingIds.isNotEmpty()) {
            onCloseTabs(matchingIds, false)
        }
        uiState.update { state ->
            val purgedRecent = state.recentlyClosedTabs.filterNot { it.tab.sandboxId == sandboxId }
            if (purgedRecent.size == state.recentlyClosedTabs.size) {
                state
            } else {
                val removedIds = state.recentlyClosedTabs
                    .filter { it.tab.sandboxId == sandboxId }
                    .map { it.id }
                    .toSet()
                val nextUndoEvent = state.lastClosedUndoEvent?.takeIf { ev ->
                    ev.recordIds.none { it in removedIds }
                }
                state.copy(
                    recentlyClosedTabs = purgedRecent,
                    lastClosedUndoEvent = nextUndoEvent
                )
            }
        }
    }

    fun onSandboxDataCleared(sandboxId: String) {
        val snapshot = uiState.value
        val matchingTabs = snapshot.tabs.filter { it.sandboxId == sandboxId }
        if (matchingTabs.isEmpty()) return
        val activeTabId = snapshot.activeTabId
        matchingTabs.forEach { tab ->
            pendingLoadUrls.remove(tab.id)
            discardSavedStateTabs.add(tab.id)
            onClearTabTracking(tab.id)
            onEmitWebCommand(WebCommand.DestroyTab(tab.id))
            if (tab.id == activeTabId && !UrlUtils.isStartPage(tab.url)) {
                pendingLoadUrls[tab.id] = tab.url
                onEmitWebCommand(WebCommand.LoadUrl(tab.id, tab.url))
            }
        }
    }

    fun bindSandboxPreferredCredential(sandboxId: String, credentialId: String) {
        scope.launch {
            sandboxRepository?.bindPreferredCredential(sandboxId, credentialId)
        }
    }

    private data class InitialRestoreData(
        val saved: List<BrowserTabEntity>,
        val savedGroups: List<TabGroupModel>,
        val sandboxMap: Map<String, SandboxModel>,
        val prefsSnapshot: BrowserPreferences?
    )
}
