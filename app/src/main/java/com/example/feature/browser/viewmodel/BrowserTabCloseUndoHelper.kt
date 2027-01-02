package com.example.feature.browser.viewmodel

import com.example.core.common.UrlUtils
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.ClosedTabRecord
import com.example.feature.browser.model.ClosedTabUndoEvent
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.sandbox.model.SandboxModel
import java.util.UUID

/**
 * Pure helper managing Undo Close Tab & Recently Closed Tabs.
 * Strictly excludes Incognito/Private tabs and blank Start Page tabs from Recently Closed.
 */
internal object BrowserTabCloseUndoHelper {

    const val MAX_RECENTLY_CLOSED_TABS = 20

    data class RecordResult(
        val updatedHistory: List<ClosedTabRecord>,
        val addedRecords: List<ClosedTabRecord>,
        val undoEvent: ClosedTabUndoEvent?
    )

    fun recordClosedTabs(
        existingHistory: List<ClosedTabRecord>,
        closedTabsWithIndex: List<Pair<Int, BrowserTabModel>>,
        eventId: Long,
        nowMs: Long = System.currentTimeMillis()
    ): RecordResult {
        val eligible = closedTabsWithIndex.filter { (_, tab) ->
            !tab.isIncognito && !UrlUtils.isStartPage(tab.url)
        }
        if (eligible.isEmpty()) {
            return RecordResult(
                updatedHistory = existingHistory,
                addedRecords = emptyList(),
                undoEvent = null
            )
        }
        val addedRecords = eligible
            .sortedByDescending { (index, _) -> index }
            .map { (index, tab) ->
                ClosedTabRecord(
                    id = UUID.randomUUID().toString(),
                    tab = tab.copy(isLoading = false, progress = 0, isSleeping = false),
                    closedIndex = index,
                    closedAt = nowMs
                )
            }
        val merged = (addedRecords + existingHistory).take(MAX_RECENTLY_CLOSED_TABS)
        val displayTitle = addedRecords.first().tab.title
            .takeIf { it.isNotBlank() }
            ?: UrlUtils.extractHost(addedRecords.first().tab.url).ifBlank { addedRecords.first().tab.url }
        return RecordResult(
            updatedHistory = merged,
            addedRecords = addedRecords,
            undoEvent = ClosedTabUndoEvent(
                eventId = eventId,
                recordIds = addedRecords.map { it.id },
                count = addedRecords.size,
                title = displayTitle
            )
        )
    }

    fun prepareRestoredTab(
        record: ClosedTabRecord,
        existingGroups: List<TabGroupModel>,
        nowMs: Long = System.currentTimeMillis(),
        existingSandboxes: List<SandboxModel>? = null
    ): BrowserTabModel {
        val validGroupId = record.tab.groupId?.takeIf { gid ->
            existingGroups.any { it.id == gid && !it.isIncognito }
        }
        val matchedSandbox = if (existingSandboxes != null) {
            record.tab.sandboxId?.let { sid -> existingSandboxes.firstOrNull { it.id == sid } }
        } else {
            null
        }
        val keepRawSandbox = existingSandboxes == null
        return record.tab.copy(
            id = UUID.randomUUID().toString(),
            isIncognito = false,
            isLoading = false,
            progress = 0,
            isSleeping = false,
            directImage = null,
            backToWebUrl = null,
            backToWebTitle = null,
            backToWebCanGoBack = false,
            backToWebCanGoForward = false,
            forwardToWebUrl = null,
            forwardToWebTitle = null,
            forwardToWebCanGoForward = false,
            forwardToStartPage = false,
            groupId = validGroupId,
            sandboxId = if (keepRawSandbox) record.tab.sandboxId else matchedSandbox?.id,
            sandboxName = if (keepRawSandbox) record.tab.sandboxName else matchedSandbox?.name,
            sandboxProfileName = if (keepRawSandbox) record.tab.sandboxProfileName else matchedSandbox?.profileName,
            sandboxColorHex = if (keepRawSandbox) record.tab.sandboxColorHex else matchedSandbox?.colorHex,
            lastActiveAt = nowMs
        )
    }

    fun prepareDuplicatedTab(
        source: BrowserTabModel,
        existingGroups: List<TabGroupModel>,
        existingSandboxes: List<SandboxModel>? = null,
        loadImmediately: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): BrowserTabModel {
        val isStart = UrlUtils.isStartPage(source.url)
        val validGroupId = source.groupId?.takeIf { gid ->
            existingGroups.any { it.id == gid && it.isIncognito == source.isIncognito }
        }
        val keepRawSandbox = !source.isIncognito && existingSandboxes == null
        val matchedSandbox = if (!source.isIncognito && existingSandboxes != null) {
            source.sandboxId?.let { sid -> existingSandboxes.firstOrNull { it.id == sid } }
        } else {
            null
        }
        val shouldStartLoading = loadImmediately && !isStart
        return source.copy(
            id = UUID.randomUUID().toString(),
            isLoading = shouldStartLoading,
            progress = if (shouldStartLoading) 10 else 0,
            isSleeping = false,
            directImage = null,
            backToWebUrl = null,
            backToWebTitle = null,
            backToWebCanGoBack = false,
            backToWebCanGoForward = false,
            forwardToWebUrl = null,
            forwardToWebTitle = null,
            forwardToWebCanGoForward = false,
            forwardToStartPage = false,
            groupId = validGroupId,
            sandboxId = when {
                source.isIncognito -> null
                keepRawSandbox -> source.sandboxId
                else -> matchedSandbox?.id
            },
            sandboxName = when {
                source.isIncognito -> null
                keepRawSandbox -> source.sandboxName
                else -> matchedSandbox?.name
            },
            sandboxProfileName = when {
                source.isIncognito -> null
                keepRawSandbox -> source.sandboxProfileName
                else -> matchedSandbox?.profileName
            },
            sandboxColorHex = when {
                source.isIncognito -> null
                keepRawSandbox -> source.sandboxColorHex
                else -> matchedSandbox?.colorHex
            },
            lastActiveAt = nowMs
        )
    }

    fun insertDuplicatedTabs(
        currentTabs: List<BrowserTabModel>,
        duplicatesBySourceId: Map<String, BrowserTabModel>
    ): List<BrowserTabModel> {
        if (duplicatesBySourceId.isEmpty()) return currentTabs
        val result = ArrayList<BrowserTabModel>(currentTabs.size + duplicatesBySourceId.size)
        currentTabs.forEach { tab ->
            result.add(tab)
            duplicatesBySourceId[tab.id]?.let(result::add)
        }
        return result
    }

    fun insertRestoredTab(
        currentTabs: List<BrowserTabModel>,
        restoredTab: BrowserTabModel,
        desiredIndex: Int
    ): List<BrowserTabModel> {
        val targetIndex = desiredIndex.coerceIn(0, currentTabs.size)
        return currentTabs.toMutableList().apply {
            add(targetIndex, restoredTab)
        }
    }

    fun shouldReplaceSoleBlankTab(
        currentTabs: List<BrowserTabModel>,
        activeTabId: String
    ): Boolean {
        if (currentTabs.size != 1) return false
        val sole = currentTabs.first()
        return sole.id == activeTabId && !sole.isIncognito && UrlUtils.isStartPage(sole.url)
    }
}
