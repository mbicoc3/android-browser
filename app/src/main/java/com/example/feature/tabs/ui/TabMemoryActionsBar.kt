package com.example.feature.tabs.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.theme.OrbitEmerald
import com.example.core.ui.theme.OrbitSpacing

/**
 * Compact telemetry and quick-action strip for managing high tab counts effortlessly:
 * - Shows live vs sleeping tab counts
 * - 1-tap Sleep Inactive Tabs
 * - 1-tap Duplicate URL Cleanup
 * - 1-tap Jump to Active Tab when 6+ tabs are open
 */
@Composable
internal fun TabMemoryActionsBar(
    totalCount: Int,
    liveCount: Int,
    sleepingCount: Int,
    awakeBackgroundWebCount: Int,
    duplicateCount: Int,
    onSleepInactive: () -> Unit,
    onCleanDuplicates: () -> Unit,
    onJumpToActive: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalCount < 2 && sleepingCount == 0 && duplicateCount == 0) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = OrbitSpacing.md, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OrbitBadgeChip(
            text = if (sleepingCount > 0) {
                stringResource(R.string.tabs_memory_status, liveCount, sleepingCount)
            } else {
                stringResource(R.string.tabs_memory_live_only, liveCount)
            },
            leadingIcon = Icons.Rounded.Memory,
            accentColor = if (sleepingCount > 0) OrbitEmerald else MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("tabs_memory_status_chip")
        )

        if (awakeBackgroundWebCount > 0) {
            OrbitActionPill(
                label = "${stringResource(R.string.tabs_sleep_inactive)} ($awakeBackgroundWebCount)",
                leadingIcon = Icons.Rounded.Bedtime,
                onClick = onSleepInactive,
                modifier = Modifier.testTag("tabs_sleep_inactive_button")
            )
        }

        if (duplicateCount > 0) {
            OrbitActionPill(
                label = stringResource(R.string.tabs_clean_duplicates, duplicateCount),
                leadingIcon = Icons.Rounded.ContentCopy,
                onClick = onCleanDuplicates,
                modifier = Modifier.testTag("tabs_clean_duplicates_button")
            )
        }

        if (totalCount >= 6) {
            OrbitActionPill(
                label = stringResource(R.string.tabs_jump_active),
                leadingIcon = Icons.Rounded.MyLocation,
                onClick = onJumpToActive,
                modifier = Modifier.testTag("tabs_jump_active_button")
            )
        }
    }
}

internal fun computeActiveTabScrollIndex(
    activeTabId: String,
    isFiltering: Boolean,
    filteredTabs: List<com.example.feature.browser.model.BrowserTabModel>,
    activeGroups: List<com.example.feature.browser.model.TabGroupModel>,
    tabsByGroupId: Map<String, List<com.example.feature.browser.model.BrowserTabModel>>,
    ungroupedVisibleTabs: List<com.example.feature.browser.model.BrowserTabModel>
): Int {
    if (isFiltering) {
        return filteredTabs.indexOfFirst { it.id == activeTabId }
    }
    val groupIndex = activeGroups.indexOfFirst { group ->
        tabsByGroupId[group.id]?.any { it.id == activeTabId } == true
    }
    if (groupIndex >= 0) return groupIndex
    val tabIndex = ungroupedVisibleTabs.indexOfFirst { it.id == activeTabId }
    return if (tabIndex >= 0) activeGroups.size + tabIndex else -1
}
