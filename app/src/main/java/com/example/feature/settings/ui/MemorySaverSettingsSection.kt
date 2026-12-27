package com.example.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.RamSaverLevel
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitInfoIconButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.webview.PoolMemoryStats

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemorySaverSettingsSection(
    preferences: BrowserPreferences,
    memoryStats: PoolMemoryStats,
    liveTabsCount: Int,
    sleepingTabsCount: Int,
    awakeBackgroundTabsCount: Int,
    onRamSaverEnabledChange: (Boolean) -> Unit,
    onRamSaverLevelChange: (RamSaverLevel) -> Unit,
    onSleepBackgroundTabsNow: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
        OrbitSettingSwitchRow(
            title = stringResource(R.string.settings_ram_saver_toggle),
            icon = Icons.Outlined.Bedtime,
            checked = preferences.ramSaverEnabled,
            onCheckedChange = onRamSaverEnabledChange,
            infoText = stringResource(R.string.settings_ram_saver_subtitle),
            infoTestTag = "info_ram_saver_enabled",
            testTag = "setting_ram_saver_enabled"
        )

        OrbitSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Speed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Memory Aggressiveness",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        val memoryInfoText = if (preferences.ramSaverEnabled) {
                            preferences.ramSaverLevel.summary
                        } else {
                            "Manual sleep only · Up to 14 live pool cap"
                        }
                        OrbitInfoIconButton(
                            title = "Memory Aggressiveness",
                            infoText = memoryInfoText,
                            testTag = "info_memory_aggressiveness"
                        )
                    }
                    OrbitBadgeChip(
                        text = stringResource(R.string.tabs_memory_status, liveTabsCount, sleepingTabsCount),
                        leadingIcon = Icons.Outlined.Memory,
                        modifier = Modifier.testTag("settings_memory_live_stats_chip")
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RamSaverLevel.entries.forEach { level ->
                        OrbitSegmentPill(
                            label = level.displayName,
                            selected = preferences.ramSaverLevel == level,
                            enabled = preferences.ramSaverEnabled,
                            onClick = { onRamSaverLevelChange(level) },
                            modifier = Modifier.testTag("ram_saver_level_${level.name.lowercase()}")
                        )
                    }
                }

                Text(
                    text = "Live sessions: ${memoryStats.liveWebViewCount} · " +
                        "Frozen states: ${memoryStats.savedStateCount} (${memoryStats.savedStateApproxKb} KB) · " +
                        "Previews: ${memoryStats.previewCacheKb} KB",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("settings_memory_detail_text")
                )

                OrbitSecondaryButton(
                    text = if (awakeBackgroundTabsCount > 0) {
                        "${stringResource(R.string.settings_ram_saver_sleep_now)} ($awakeBackgroundTabsCount)"
                    } else {
                        stringResource(R.string.settings_ram_saver_sleep_now)
                    },
                    icon = Icons.Outlined.Bedtime,
                    enabled = awakeBackgroundTabsCount > 0,
                    onClick = onSleepBackgroundTabsNow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_sleep_inactive_tabs_button")
                )
            }
        }
    }
}
