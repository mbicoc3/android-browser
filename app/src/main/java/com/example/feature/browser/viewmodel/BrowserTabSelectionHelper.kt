package com.example.feature.browser.viewmodel

import com.example.feature.browser.model.BrowserTabModel

/**
 * Deterministic tab-activation history & close-fallback helper so closing an active
 * tab returns the user to their previous tab instead of jumping to `remaining.last()`
 * or an unrelated New Tab.
 */
internal object BrowserTabSelectionHelper {

    private const val MAX_HISTORY_SIZE = 128

    fun recordActiveTab(
        history: MutableList<String>,
        previousTabId: String?,
        nextTabId: String
    ) {
        if (nextTabId.isBlank()) return
        if (!previousTabId.isNullOrBlank() &&
            previousTabId != nextTabId &&
            !history.contains(previousTabId)
        ) {
            history.add(previousTabId)
        }
        history.removeAll { it == nextTabId }
        history.add(nextTabId)
        trimToLimit(history)
    }

    fun seedHistory(
        history: MutableList<String>,
        tabs: List<BrowserTabModel>,
        activeTabId: String
    ) {
        history.clear()
        val others = tabs
            .filter { it.id != activeTabId }
            .sortedBy { it.lastActiveAt }
        others.forEach { history.add(it.id) }
        if (activeTabId.isNotBlank() && tabs.any { it.id == activeTabId }) {
            history.add(activeTabId)
        }
        trimToLimit(history)
    }

    fun removeTabsFromHistory(
        history: MutableList<String>,
        closedIds: Set<String>
    ) {
        if (closedIds.isEmpty()) return
        history.removeAll { it in closedIds }
    }

    fun selectNextActiveAfterClose(
        originalTabs: List<BrowserTabModel>,
        closedIds: Set<String>,
        previousActiveTabId: String,
        activationHistory: List<String>
    ): BrowserTabModel? {
        val remaining = originalTabs.filterNot { it.id in closedIds }
        if (remaining.isEmpty()) return null

        if (previousActiveTabId.isNotBlank() && previousActiveTabId !in closedIds) {
            remaining.firstOrNull { it.id == previousActiveTabId }?.let { return it }
        }

        val closedActiveIdx = originalTabs.indexOfFirst { it.id == previousActiveTabId }
        val closedActiveTab = closedActiveIdx.takeIf { it >= 0 }?.let { originalTabs[it] }
        val preferredIncognito = closedActiveTab?.isIncognito
        val remainingById = remaining.associateBy { it.id }

        // 1. Most recently active remaining tab in the same browsing mode (Standard vs Private).
        if (preferredIncognito != null) {
            for (i in activationHistory.lastIndex downTo 0) {
                val candidate = remainingById[activationHistory[i]]
                if (candidate != null && candidate.isIncognito == preferredIncognito) {
                    return candidate
                }
            }
        }

        // 2. Fallback among same-mode tabs: highest lastActiveAt, tie-broken by nearest preceding tab.
        val indexInOriginal = HashMap<String, Int>(originalTabs.size).apply {
            originalTabs.forEachIndexed { idx, tab -> put(tab.id, idx) }
        }
        val anchorIdx = if (closedActiveIdx >= 0) {
            closedActiveIdx
        } else {
            originalTabs.indexOfFirst { it.id in closedIds }.coerceAtLeast(0)
        }

        if (preferredIncognito != null) {
            val sameMode = remaining.filter { it.isIncognito == preferredIncognito }
            if (sameMode.isNotEmpty()) {
                return pickBestFallbackCandidate(sameMode, indexInOriginal, anchorIdx)
            }
        }

        // 3. No tabs remain in the closed mode (e.g. last Private tab closed) -> most-recent tab across remaining.
        for (i in activationHistory.lastIndex downTo 0) {
            val candidate = remainingById[activationHistory[i]]
            if (candidate != null) {
                return candidate
            }
        }

        // 4. Final fallback across remaining tabs.
        return pickBestFallbackCandidate(remaining, indexInOriginal, anchorIdx)
    }

    private fun pickBestFallbackCandidate(
        candidates: List<BrowserTabModel>,
        indexInOriginal: Map<String, Int>,
        anchorIdx: Int
    ): BrowserTabModel {
        return candidates.minWith(
            compareByDescending<BrowserTabModel> { it.lastActiveAt }
                .thenBy { candidate ->
                    val idx = indexInOriginal[candidate.id] ?: Int.MAX_VALUE
                    if (idx < anchorIdx) 0 else 1
                }
                .thenBy { candidate ->
                    val idx = indexInOriginal[candidate.id] ?: Int.MAX_VALUE
                    kotlin.math.abs(anchorIdx - idx)
                }
        )
    }

    private fun trimToLimit(history: MutableList<String>) {
        while (history.size > MAX_HISTORY_SIZE) {
            history.removeAt(0)
        }
    }
}

internal class BrowserTabHistoryTracker {
    private val lock = Any()
    private val history = mutableListOf<String>()

    fun recordActiveTab(previousTabId: String?, nextTabId: String) = synchronized(lock) {
        BrowserTabSelectionHelper.recordActiveTab(history, previousTabId, nextTabId)
    }

    fun seedHistory(tabs: List<BrowserTabModel>, activeTabId: String) = synchronized(lock) {
        BrowserTabSelectionHelper.seedHistory(history, tabs, activeTabId)
    }

    fun removeTabs(closedIds: Set<String>) = synchronized(lock) {
        BrowserTabSelectionHelper.removeTabsFromHistory(history, closedIds)
    }

    fun clearAndRecord(tabId: String) = synchronized(lock) {
        history.clear()
        BrowserTabSelectionHelper.recordActiveTab(history, null, tabId)
    }

    fun removeAndRecord(removedIds: Set<String>, nextActiveId: String) = synchronized(lock) {
        BrowserTabSelectionHelper.removeTabsFromHistory(history, removedIds)
        if (nextActiveId.isNotBlank()) {
            BrowserTabSelectionHelper.recordActiveTab(history, null, nextActiveId)
        }
    }

    fun snapshot(): List<String> = synchronized(lock) { history.toList() }
}

