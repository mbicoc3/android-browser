package com.example.feature.browser.viewmodel

import com.example.core.common.UrlUtils
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.WebCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URI
import java.util.Locale

internal class BrowserMemoryHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val onEmitWebCommand: (WebCommand) -> Unit
) {

    fun startIdleSweepLoop() {
        scope.launch {
            while (isActive) {
                delay(IDLE_SWEEP_INTERVAL_MS)
                sweepIdleTabs()
            }
        }
    }

    fun sweepIdleTabs(nowMs: Long = System.currentTimeMillis()): Set<String> {
        val state = uiState.value
        val prefs = state.preferences
        if (!prefs.ramSaverEnabled) return emptySet()

        val timeoutMs = prefs.ramSaverLevel.autoSleepTimeoutMs
        val targetIds = state.tabs.asSequence()
            .filter { tab ->
                tab.id != state.activeTabId &&
                    !tab.isSleeping &&
                    !tab.isLoading &&
                    !UrlUtils.isStartPage(tab.url) &&
                    (nowMs - tab.lastActiveAt) >= timeoutMs
            }
            .map { it.id }
            .toSet()

        if (targetIds.isEmpty()) return emptySet()
        applySleepToTabs(targetIds, showBanner = false)
        return targetIds
    }

    fun sleepTabs(tabIds: Set<String>): Int {
        if (tabIds.isEmpty()) return 0
        val state = uiState.value
        val eligibleIds = state.tabs.asSequence()
            .filter { tab ->
                tab.id in tabIds &&
                    tab.id != state.activeTabId &&
                    !tab.isSleeping &&
                    !tab.isLoading &&
                    !UrlUtils.isStartPage(tab.url)
            }
            .map { it.id }
            .toSet()

        if (eligibleIds.isEmpty()) {
            uiState.update { it.copy(statusBanner = "No active background web tabs to sleep") }
            return 0
        }
        applySleepToTabs(eligibleIds, showBanner = true)
        return eligibleIds.size
    }

    fun sleepAllInactiveTabs(isIncognitoMode: Boolean? = null): Int {
        val state = uiState.value
        val eligibleIds = state.tabs.asSequence()
            .filter { tab ->
                (isIncognitoMode == null || tab.isIncognito == isIncognitoMode) &&
                    tab.id != state.activeTabId &&
                    !tab.isSleeping &&
                    !tab.isLoading &&
                    !UrlUtils.isStartPage(tab.url)
            }
            .map { it.id }
            .toSet()

        if (eligibleIds.isEmpty()) {
            uiState.update { it.copy(statusBanner = "All background web tabs are already sleeping") }
            return 0
        }
        applySleepToTabs(eligibleIds, showBanner = true)
        return eligibleIds.size
    }

    fun markTabsSleeping(tabIds: Set<String>) {
        if (tabIds.isEmpty()) return
        uiState.update { state ->
            val eligible = tabIds.filterNot { it == state.activeTabId }.toSet()
            if (eligible.isEmpty()) return@update state
            var changed = false
            val updated = state.tabs.map { tab ->
                if (tab.id in eligible && !tab.isSleeping && !UrlUtils.isStartPage(tab.url)) {
                    changed = true
                    tab.copy(isSleeping = true)
                } else {
                    tab
                }
            }
            if (changed) state.copy(tabs = updated) else state
        }
    }

    fun closeDuplicateTabs(
        isIncognitoMode: Boolean,
        closeTabsAction: (Set<String>) -> Unit
    ): Int {
        val state = uiState.value
        val dupIds = findDuplicateTabIds(
            tabs = state.tabs,
            activeTabId = state.activeTabId,
            isIncognitoMode = isIncognitoMode
        )
        if (dupIds.isEmpty()) {
            uiState.update { it.copy(statusBanner = "No duplicate tabs found") }
            return 0
        }
        closeTabsAction(dupIds)
        val label = if (dupIds.size == 1) "Closed 1 duplicate tab" else "Closed ${dupIds.size} duplicate tabs"
        uiState.update { it.copy(statusBanner = label) }
        return dupIds.size
    }

    private fun applySleepToTabs(targetIds: Set<String>, showBanner: Boolean) {
        uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id in targetIds) tab.copy(isSleeping = true) else tab
            }
            val banner = if (showBanner) {
                if (targetIds.size == 1) "Put 1 background tab to sleep"
                else "Put ${targetIds.size} background tabs to sleep"
            } else {
                state.statusBanner
            }
            state.copy(tabs = updatedTabs, statusBanner = banner)
        }
        targetIds.forEach { tabId ->
            onEmitWebCommand(WebCommand.HibernateTab(tabId))
        }
    }

    companion object {
        private const val IDLE_SWEEP_INTERVAL_MS = 45_000L

        /**
         * Identifies redundant duplicate tabs within [isIncognitoMode].
         * Respects sandbox containers (`sandboxId`), always retains [activeTabId],
         * and keeps the most recently active non-sleeping copy of each unique URL.
         */
        fun findDuplicateTabIds(
            tabs: List<BrowserTabModel>,
            activeTabId: String,
            isIncognitoMode: Boolean
        ): Set<String> {
            val scopedTabs = tabs.filter { it.isIncognito == isIncognitoMode }
            if (scopedTabs.size <= 1) return emptySet()

            val duplicateIds = linkedSetOf<String>()
            val webBuckets = linkedMapOf<String, MutableList<BrowserTabModel>>()
            val plainStartTabs = mutableListOf<BrowserTabModel>()

            scopedTabs.forEach { tab ->
                if (UrlUtils.isStartPage(tab.url)) {
                    if (tab.backToWebUrl == null && tab.forwardToWebUrl == null && tab.sandboxId == null) {
                        plainStartTabs.add(tab)
                    }
                } else {
                    val dedupKey = "${tab.sandboxId.orEmpty()}|${normalizeUrlForDedup(tab.url)}"
                    webBuckets.getOrPut(dedupKey) { mutableListOf() }.add(tab)
                }
            }

            webBuckets.values.forEach { bucket ->
                if (bucket.size > 1) {
                    val keeper = bucket
                        .sortedWith(
                            compareByDescending<BrowserTabModel> { it.id == activeTabId }
                                .thenByDescending { !it.isSleeping }
                                .thenByDescending { it.lastActiveAt }
                        )
                        .first()
                    bucket.forEach { candidate ->
                        if (candidate.id != keeper.id && candidate.id != activeTabId) {
                            duplicateIds.add(candidate.id)
                        }
                    }
                }
            }

            if (plainStartTabs.size > 1) {
                val keeper = plainStartTabs
                    .sortedWith(
                        compareByDescending<BrowserTabModel> { it.id == activeTabId }
                            .thenByDescending { it.lastActiveAt }
                    )
                    .first()
                plainStartTabs.forEach { candidate ->
                    if (candidate.id != keeper.id && candidate.id != activeTabId) {
                        duplicateIds.add(candidate.id)
                    }
                }
            }

            return duplicateIds
        }

        fun normalizeUrlForDedup(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            return runCatching {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
                val host = uri.host?.lowercase(Locale.US).orEmpty()
                if (scheme.isBlank() || host.isBlank()) {
                    return@runCatching trimmed.lowercase(Locale.US)
                }
                val portPart = uri.port.takeIf {
                    it != -1 && !((scheme == "https" && it == 443) || (scheme == "http" && it == 80))
                }?.let { ":$it" }.orEmpty()
                val path = uri.rawPath.orEmpty().let { p ->
                    if (p == "/") "" else p.trimEnd('/')
                }
                val query = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
                val fragment = uri.rawFragment?.takeIf { it.isNotBlank() }?.let { "#$it" }.orEmpty()
                "$scheme://$host$portPart$path$query$fragment"
            }.getOrElse { trimmed.lowercase(Locale.US) }
        }
    }
}
