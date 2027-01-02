package com.example.feature.browser.viewmodel

import com.example.core.common.UrlUtils
import com.example.core.webengine.VisitedLinksStore
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.ClosedTabRecord
import com.example.feature.browser.model.ClosedTabUndoEvent
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.repository.BrowserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Handles tab selection, closing, duplication, undo/recently-closed restoration,
 * and group-tab closing with atomic Room persistence.
 */
internal class BrowserTabCloseAndUndoHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val repository: BrowserRepository,
    private val pendingLoadUrls: ConcurrentHashMap<String, String>,
    private val discardSavedStateTabs: MutableSet<String>,
    private val historyTracker: BrowserTabHistoryTracker,
    private val tabGroupHandler: BrowserTabGroupHandler,
    private val onClearTabTracking: (String) -> Unit,
    private val onCancelInitialRestore: () -> Unit,
    private val onEmitWebCommand: (WebCommand) -> Unit
) {

    private val undoEventSeq = AtomicLong(1L)

    fun selectTab(tabId: String) {
        val currentState = uiState.value
        val target = currentState.tabs.firstOrNull { it.id == tabId } ?: return
        val now = System.currentTimeMillis()
        val previousActiveId = currentState.activeTabId
        if (currentState.findInPageVisible && previousActiveId.isNotBlank() && previousActiveId != target.id) {
            onEmitWebCommand(WebCommand.ClearMatches(previousActiveId))
        }
        uiState.update { state ->
            state.copy(
                activeTabId = target.id,
                omniboxText = if (UrlUtils.isStartPage(target.url)) "" else target.url,
                isOmniboxFocused = false,
                suggestions = emptyList(),
                localMatches = emptyList(),
                findInPageVisible = false,
                blockedSiteHint = state.blockedSiteHint?.takeIf { it.tabId == target.id },
                tabs = state.tabs.map { tab ->
                    when (tab.id) {
                        target.id -> tab.copy(isSleeping = false, lastActiveAt = now)
                        previousActiveId -> tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L))
                        else -> tab
                    }
                }
            )
        }
        historyTracker.recordActiveTab(previousActiveId, target.id)
        scope.launch {
            if (!target.isIncognito) repository.setActiveStandardTab(target.id)
        }
    }

    fun switchTabByOffset(offset: Int) {
        val tabs = uiState.value.tabs
        if (tabs.size <= 1 || offset == 0) return
        val currentIdx = tabs.indexOfFirst { it.id == uiState.value.activeTabId }.takeIf { it >= 0 } ?: 0
        val nextIdx = ((currentIdx + offset) % tabs.size + tabs.size) % tabs.size
        selectTab(tabs[nextIdx].id)
    }

    fun closeTab(tabId: String) {
        pendingLoadUrls.remove(tabId)
        discardSavedStateTabs.remove(tabId)
        onClearTabTracking(tabId)
        val snapshot = uiState.value
        val currentTabs = snapshot.tabs
        val closedIndex = currentTabs.indexOfFirst { it.id == tabId }
        val closedTab = currentTabs.getOrNull(closedIndex)
        val remaining = currentTabs.filterNot { it.id == tabId }
        val undoRecord = if (closedTab != null && closedIndex >= 0) {
            BrowserTabCloseUndoHelper.recordClosedTabs(
                existingHistory = snapshot.recentlyClosedTabs,
                closedTabsWithIndex = listOf(closedIndex to closedTab),
                eventId = undoEventSeq.getAndIncrement()
            )
        } else null
        onEmitWebCommand(WebCommand.DestroyTab(tabId))
        if (remaining.none { it.isIncognito }) {
            VisitedLinksStore.clearPrivate()
        }

        scope.launch { repository.deleteStandardTab(tabId) }

        if (remaining.isEmpty()) {
            replaceWithFreshBlankTab(
                desktopModeDefault = snapshot.preferences.desktopModeDefault,
                updatedHistory = undoRecord?.updatedHistory,
                undoEvent = undoRecord?.undoEvent,
                clearAllStandardTabs = false
            )
        } else {
            applyRemainingAfterClose(
                currentTabs = currentTabs,
                remaining = remaining,
                closedIds = setOf(tabId),
                previousActiveTabId = snapshot.activeTabId,
                updatedHistory = undoRecord?.updatedHistory,
                undoEvent = undoRecord?.undoEvent
            )
        }
    }

    fun closeTabs(tabIds: Set<String>, recordUndo: Boolean = true) {
        if (tabIds.isEmpty()) return
        val snapshot = uiState.value
        val currentTabs = snapshot.tabs
        val toCloseWithIndex = currentTabs.mapIndexedNotNull { idx, tab ->
            if (tab.id in tabIds) idx to tab else null
        }
        val toClose = toCloseWithIndex.map { it.second }
        if (toClose.isEmpty()) return
        val closedIds = toClose.map { it.id }.toSet()
        val undoRecord = if (recordUndo) {
            BrowserTabCloseUndoHelper.recordClosedTabs(
                existingHistory = snapshot.recentlyClosedTabs,
                closedTabsWithIndex = toCloseWithIndex,
                eventId = undoEventSeq.getAndIncrement()
            )
        } else null
        closedIds.forEach { closedId ->
            pendingLoadUrls.remove(closedId)
            discardSavedStateTabs.remove(closedId)
            onClearTabTracking(closedId)
            onEmitWebCommand(WebCommand.DestroyTab(closedId))
        }
        val standardIdsToDelete = toClose.filter { !it.isIncognito }.map { it.id }
        if (standardIdsToDelete.isNotEmpty()) {
            scope.launch {
                repository.deleteStandardTabs(standardIdsToDelete)
            }
        }

        val remaining = currentTabs.filterNot { it.id in closedIds }
        if (remaining.none { it.isIncognito }) {
            VisitedLinksStore.clearPrivate()
        }
        if (remaining.isEmpty()) {
            replaceWithFreshBlankTab(
                desktopModeDefault = snapshot.preferences.desktopModeDefault,
                updatedHistory = undoRecord?.updatedHistory,
                undoEvent = undoRecord?.undoEvent,
                clearAllStandardTabs = false
            )
        } else {
            applyRemainingAfterClose(
                currentTabs = currentTabs,
                remaining = remaining,
                closedIds = closedIds,
                previousActiveTabId = snapshot.activeTabId,
                updatedHistory = undoRecord?.updatedHistory,
                undoEvent = undoRecord?.undoEvent
            )
        }
    }

    fun closeAllTabs() {
        onCancelInitialRestore()
        pendingLoadUrls.clear()
        discardSavedStateTabs.clear()
        val snapshot = uiState.value
        val undoRecord = BrowserTabCloseUndoHelper.recordClosedTabs(
            existingHistory = snapshot.recentlyClosedTabs,
            closedTabsWithIndex = snapshot.tabs.mapIndexed { idx, tab -> idx to tab },
            eventId = undoEventSeq.getAndIncrement()
        )
        snapshot.tabs.forEach {
            onClearTabTracking(it.id)
            onEmitWebCommand(WebCommand.DestroyTab(it.id))
        }
        VisitedLinksStore.clearPrivate()
        replaceWithFreshBlankTab(
            desktopModeDefault = snapshot.preferences.desktopModeDefault,
            updatedHistory = undoRecord.updatedHistory,
            undoEvent = undoRecord.undoEvent,
            clearAllStandardTabs = true,
            resetFindInPage = true
        )
    }

    private fun replaceWithFreshBlankTab(
        desktopModeDefault: Boolean,
        updatedHistory: List<ClosedTabRecord>?,
        undoEvent: ClosedTabUndoEvent?,
        clearAllStandardTabs: Boolean,
        resetFindInPage: Boolean = false
    ) {
        val replacement = BrowserTabModel(
            id = UUID.randomUUID().toString(),
            isDesktopMode = desktopModeDefault
        )
        uiState.update {
            it.copy(
                tabs = listOf(replacement),
                tabGroups = emptyList(),
                activeTabId = replacement.id,
                omniboxText = "",
                findInPageVisible = if (resetFindInPage) false else it.findInPageVisible,
                blockedSiteHint = null,
                recentlyClosedTabs = updatedHistory ?: it.recentlyClosedTabs,
                lastClosedUndoEvent = undoEvent ?: it.lastClosedUndoEvent
            )
        }
        historyTracker.clearAndRecord(replacement.id)
        scope.launch {
            if (clearAllStandardTabs) repository.clearAllStandardTabs()
            repository.clearAllTabGroups()
            repository.saveStandardTab(replacement, isActive = true, position = 0)
        }
    }

    private fun applyRemainingAfterClose(
        currentTabs: List<BrowserTabModel>,
        remaining: List<BrowserTabModel>,
        closedIds: Set<String>,
        previousActiveTabId: String,
        updatedHistory: List<ClosedTabRecord>?,
        undoEvent: ClosedTabUndoEvent?
    ) {
        val historySnapshot = historyTracker.snapshot()
        val pickedNext = BrowserTabSelectionHelper.selectNextActiveAfterClose(
            originalTabs = currentTabs,
            closedIds = closedIds,
            previousActiveTabId = previousActiveTabId,
            activationHistory = historySnapshot
        ) ?: remaining.last()
        val activeChanged = previousActiveTabId in closedIds
        val now = System.currentTimeMillis()
        val updatedRemaining = if (activeChanged) {
            remaining.map { tab ->
                if (tab.id == pickedNext.id) tab.copy(isSleeping = false, lastActiveAt = now) else tab
            }
        } else {
            remaining
        }
        val newActive = updatedRemaining.firstOrNull { it.id == pickedNext.id } ?: pickedNext
        uiState.update {
            it.copy(
                tabs = updatedRemaining,
                activeTabId = newActive.id,
                omniboxText = if (activeChanged) {
                    if (UrlUtils.isStartPage(newActive.url)) "" else newActive.url
                } else {
                    it.omniboxText
                },
                blockedSiteHint = it.blockedSiteHint?.takeIf { hint -> hint.tabId == newActive.id },
                recentlyClosedTabs = updatedHistory ?: it.recentlyClosedTabs,
                lastClosedUndoEvent = undoEvent ?: it.lastClosedUndoEvent
            )
        }
        historyTracker.removeAndRecord(closedIds, newActive.id)
        tabGroupHandler.pruneEmptyGroupsAfterTabRemoval()
        scope.launch {
            if (!newActive.isIncognito) repository.setActiveStandardTab(newActive.id)
        }
    }

    fun duplicateTab(tabId: String, selectNewTab: Boolean = true): String? {
        val snapshot = uiState.value
        val source = snapshot.tabs.firstOrNull { it.id == tabId } ?: return null
        val now = System.currentTimeMillis()
        val isStart = UrlUtils.isStartPage(source.url)
        val duplicate = BrowserTabCloseUndoHelper.prepareDuplicatedTab(
            source = source,
            existingGroups = snapshot.tabGroups,
            existingSandboxes = snapshot.sandboxes,
            loadImmediately = selectNewTab,
            nowMs = now
        )
        if (selectNewTab && snapshot.findInPageVisible && snapshot.activeTabId.isNotBlank()) {
            onEmitWebCommand(WebCommand.ClearMatches(snapshot.activeTabId))
        }
        val baseTabs = if (selectNewTab) {
            snapshot.tabs.map { tab ->
                if (tab.id == snapshot.activeTabId) tab.copy(lastActiveAt = maxOf(tab.lastActiveAt, now - 1L)) else tab
            }
        } else {
            snapshot.tabs
        }
        val updatedTabs = BrowserTabCloseUndoHelper.insertDuplicatedTabs(
            currentTabs = baseTabs,
            duplicatesBySourceId = mapOf(source.id to duplicate)
        )
        val nextActiveId = if (selectNewTab) duplicate.id else snapshot.activeTabId
        uiState.update { state ->
            state.copy(
                tabs = updatedTabs,
                activeTabId = nextActiveId,
                omniboxText = if (selectNewTab) {
                    if (isStart) "" else duplicate.url
                } else {
                    state.omniboxText
                },
                isOmniboxFocused = if (selectNewTab) false else state.isOmniboxFocused,
                suggestions = if (selectNewTab) emptyList() else state.suggestions,
                localMatches = if (selectNewTab) emptyList() else state.localMatches,
                findInPageVisible = if (selectNewTab) false else state.findInPageVisible,
                blockedSiteHint = if (selectNewTab) null else state.blockedSiteHint
            )
        }
        if (selectNewTab) {
            historyTracker.recordActiveTab(snapshot.activeTabId, duplicate.id)
        }
        if (!duplicate.isIncognito) {
            val activeStandardId = updatedTabs.firstOrNull { it.id == nextActiveId && !it.isIncognito }?.id
            scope.launch {
                repository.syncStandardTabOrder(updatedTabs, activeStandardId)
            }
        }
        if (selectNewTab && !isStart) {
            pendingLoadUrls[duplicate.id] = duplicate.url
            onEmitWebCommand(WebCommand.LoadUrl(duplicate.id, duplicate.url))
        }
        return duplicate.id
    }

    fun duplicateTabs(tabIds: Set<String>): Int {
        if (tabIds.isEmpty()) return 0
        val snapshot = uiState.value
        val now = System.currentTimeMillis()
        val duplicatesBySourceId = LinkedHashMap<String, BrowserTabModel>()
        snapshot.tabs.forEach { tab ->
            if (tab.id in tabIds) {
                duplicatesBySourceId[tab.id] = BrowserTabCloseUndoHelper.prepareDuplicatedTab(
                    source = tab,
                    existingGroups = snapshot.tabGroups,
                    existingSandboxes = snapshot.sandboxes,
                    loadImmediately = false,
                    nowMs = now
                )
            }
        }
        if (duplicatesBySourceId.isEmpty()) return 0
        val updatedTabs = BrowserTabCloseUndoHelper.insertDuplicatedTabs(snapshot.tabs, duplicatesBySourceId)
        val count = duplicatesBySourceId.size
        val hasStandardDuplicate = duplicatesBySourceId.values.any { !it.isIncognito }
        uiState.update { state ->
            state.copy(
                tabs = updatedTabs,
                statusBanner = if (count == 1) "Duplicated 1 tab" else "Duplicated $count tabs"
            )
        }
        if (hasStandardDuplicate) {
            val activeStandardId = updatedTabs.firstOrNull { it.id == snapshot.activeTabId && !it.isIncognito }?.id
            scope.launch {
                repository.syncStandardTabOrder(updatedTabs, activeStandardId)
            }
        }
        return count
    }

    fun undoLastCloseTab(): String? {
        val snapshot = uiState.value
        val event = snapshot.lastClosedUndoEvent ?: return null
        val targetIds = event.recordIds.toSet()
        val records = snapshot.recentlyClosedTabs.filter { it.id in targetIds }
        if (records.isEmpty()) {
            uiState.update { it.copy(lastClosedUndoEvent = null) }
            return null
        }
        return restoreRecords(snapshot, records, clearEntireUndoEvent = true)
    }

    fun restoreLastClosedTab(): String? {
        val latestId = uiState.value.recentlyClosedTabs.firstOrNull()?.id ?: return null
        return restoreClosedTab(latestId)
    }

    fun restoreClosedTab(recordId: String): String? {
        val snapshot = uiState.value
        val record = snapshot.recentlyClosedTabs.firstOrNull { it.id == recordId } ?: return null
        return restoreRecords(snapshot, listOf(record), clearEntireUndoEvent = false)
    }

    private fun restoreRecords(
        snapshot: BrowserUiState,
        records: List<ClosedTabRecord>,
        clearEntireUndoEvent: Boolean
    ): String? {
        if (records.isEmpty()) return null
        val restoredRecordIds = records.map { it.id }.toSet()
        val ordered = records.sortedBy { it.closedIndex }
        val replaceSoleBlank = BrowserTabCloseUndoHelper.shouldReplaceSoleBlankTab(
            currentTabs = snapshot.tabs,
            activeTabId = snapshot.activeTabId
        )
        val blankToRemove = if (replaceSoleBlank) snapshot.tabs.firstOrNull() else null
        var updatedTabs = if (replaceSoleBlank) emptyList() else snapshot.tabs
        val restoredList = ArrayList<BrowserTabModel>(ordered.size)
        val now = System.currentTimeMillis()
        ordered.forEach { rec ->
            val restored = BrowserTabCloseUndoHelper.prepareRestoredTab(
                record = rec,
                existingGroups = snapshot.tabGroups,
                nowMs = now,
                existingSandboxes = snapshot.sandboxes
            )
            updatedTabs = BrowserTabCloseUndoHelper.insertRestoredTab(updatedTabs, restored, rec.closedIndex)
            restoredList.add(restored)
        }
        val newActive = restoredList.last()
        if (snapshot.findInPageVisible && snapshot.activeTabId.isNotBlank()) {
            onEmitWebCommand(WebCommand.ClearMatches(snapshot.activeTabId))
        }
        blankToRemove?.let {
            pendingLoadUrls.remove(it.id)
            discardSavedStateTabs.remove(it.id)
            onClearTabTracking(it.id)
            onEmitWebCommand(WebCommand.DestroyTab(it.id))
        }
        uiState.update { state ->
            val nextUndoEvent = if (clearEntireUndoEvent) {
                null
            } else {
                state.lastClosedUndoEvent?.takeIf { ev -> ev.recordIds.none { it in restoredRecordIds } }
            }
            state.copy(
                tabs = updatedTabs,
                activeTabId = newActive.id,
                omniboxText = if (UrlUtils.isStartPage(newActive.url)) "" else newActive.url,
                isOmniboxFocused = false,
                suggestions = emptyList(),
                localMatches = emptyList(),
                findInPageVisible = false,
                blockedSiteHint = null,
                recentlyClosedTabs = state.recentlyClosedTabs.filterNot { rec -> rec.id in restoredRecordIds },
                lastClosedUndoEvent = nextUndoEvent
            )
        }
        if (blankToRemove != null) {
            historyTracker.removeAndRecord(setOf(blankToRemove.id), newActive.id)
        } else {
            historyTracker.recordActiveTab(snapshot.activeTabId, newActive.id)
        }
        scope.launch {
            blankToRemove?.let { repository.deleteStandardTab(it.id) }
            repository.syncStandardTabOrder(updatedTabs, newActive.id)
        }
        if (!UrlUtils.isStartPage(newActive.url)) {
            pendingLoadUrls[newActive.id] = newActive.url
            onEmitWebCommand(WebCommand.LoadUrl(newActive.id, newActive.url))
        }
        return newActive.id
    }

    fun removeRecentlyClosedTab(recordId: String) {
        uiState.update {
            it.copy(
                recentlyClosedTabs = it.recentlyClosedTabs.filterNot { rec -> rec.id == recordId },
                lastClosedUndoEvent = it.lastClosedUndoEvent?.takeIf { ev -> recordId !in ev.recordIds }
            )
        }
    }

    fun clearRecentlyClosedTabs() {
        uiState.update {
            it.copy(
                recentlyClosedTabs = emptyList(),
                lastClosedUndoEvent = null
            )
        }
    }

    fun dismissClosedUndoEvent(eventId: Long) {
        uiState.update {
            if (it.lastClosedUndoEvent?.eventId == eventId) {
                it.copy(lastClosedUndoEvent = null)
            } else it
        }
    }

    fun closeGroupAndTabs(groupId: String) {
        val beforeSnapshot = uiState.value
        val closingWithIndex = beforeSnapshot.tabs.mapIndexedNotNull { idx, tab ->
            if (tab.groupId == groupId) idx to tab else null
        }
        val undoRecord = BrowserTabCloseUndoHelper.recordClosedTabs(
            existingHistory = beforeSnapshot.recentlyClosedTabs,
            closedTabsWithIndex = closingWithIndex,
            eventId = undoEventSeq.getAndIncrement()
        )
        val historySnapshot = historyTracker.snapshot()
        val closedIds = tabGroupHandler.closeGroupAndTabs(
            groupId = groupId,
            activationHistory = historySnapshot
        ) { destroyedId ->
            pendingLoadUrls.remove(destroyedId)
            discardSavedStateTabs.remove(destroyedId)
            onClearTabTracking(destroyedId)
            onEmitWebCommand(WebCommand.DestroyTab(destroyedId))
        }
        if (uiState.value.tabs.none { it.isIncognito }) {
            VisitedLinksStore.clearPrivate()
        }
        if (undoRecord.undoEvent != null) {
            uiState.update {
                it.copy(
                    recentlyClosedTabs = undoRecord.updatedHistory,
                    lastClosedUndoEvent = undoRecord.undoEvent
                )
            }
        }
        historyTracker.removeAndRecord(closedIds, uiState.value.activeTabId)
    }
}
