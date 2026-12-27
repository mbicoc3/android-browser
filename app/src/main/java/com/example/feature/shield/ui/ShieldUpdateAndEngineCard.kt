package com.example.feature.shield.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Wifi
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
import com.example.core.common.FormatUtils
import com.example.core.datastore.ShieldUpdateInterval
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitInfoIconButton
import com.example.core.ui.components.OrbitNoticeBanner
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.shield.model.ShieldEngineStats

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShieldAutoUpdateSection(
    updateInterval: ShieldUpdateInterval,
    syncWifiOnly: Boolean,
    lastSyncedAt: Long,
    useNativeRust: Boolean,
    stats: ShieldEngineStats,
    onUpdateIntervalChange: (ShieldUpdateInterval) -> Unit,
    onSyncWifiOnlyChange: (Boolean) -> Unit,
    onUseNativeRustChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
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
                            imageVector = Icons.Outlined.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.shield_auto_update_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (lastSyncedAt > 0L) {
                                    stringResource(
                                        R.string.shield_last_synced,
                                        FormatUtils.formatDateBucket(lastSyncedAt)
                                    )
                                } else {
                                    stringResource(R.string.shield_using_builtin)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    val scheduleBadge = if (updateInterval == ShieldUpdateInterval.MANUAL_ONLY) {
                        updateInterval.shortLabel
                    } else {
                        val netLabel = if (syncWifiOnly) {
                            stringResource(R.string.shield_network_wifi)
                        } else {
                            stringResource(R.string.shield_network_any)
                        }
                        "${updateInterval.shortLabel} · $netLabel"
                    }
                    OrbitBadgeChip(
                        text = scheduleBadge,
                        accentColor = if (updateInterval == ShieldUpdateInterval.MANUAL_ONLY) {
                            null
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        isSubtle = updateInterval == ShieldUpdateInterval.MANUAL_ONLY,
                        modifier = Modifier.testTag("shield_schedule_badge")
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ShieldUpdateInterval.entries.forEach { interval ->
                        OrbitSegmentPill(
                            label = interval.displayName,
                            selected = updateInterval == interval,
                            onClick = { onUpdateIntervalChange(interval) },
                            modifier = Modifier.testTag("shield_interval_${interval.name.lowercase()}")
                        )
                    }
                }
            }
        }

        OrbitSettingSwitchRow(
            title = stringResource(R.string.shield_sync_wifi_only_title),
            icon = Icons.Outlined.Wifi,
            checked = syncWifiOnly,
            enabled = updateInterval != ShieldUpdateInterval.MANUAL_ONLY,
            onCheckedChange = onSyncWifiOnlyChange,
            infoText = if (updateInterval == ShieldUpdateInterval.MANUAL_ONLY) {
                stringResource(R.string.shield_sync_wifi_manual_hint)
            } else {
                stringResource(R.string.shield_sync_wifi_only_subtitle)
            },
            infoTestTag = "info_shield_wifi_only",
            testTag = "shield_wifi_only_switch"
        )

        if (stats.nativeBinaryBundled) {
            OrbitSettingSwitchRow(
                title = stringResource(R.string.shield_native_rust_title),
                icon = Icons.Outlined.Memory,
                checked = useNativeRust,
                onCheckedChange = onUseNativeRustChange,
                infoText = if (stats.isNativeRustActive) {
                    stringResource(R.string.shield_native_rust_active_subtitle)
                } else {
                    stringResource(R.string.shield_native_rust_inactive_subtitle)
                },
                infoTestTag = "info_shield_native_rust",
                testTag = "shield_native_rust_switch"
            )
        } else {
            val statusTitle = stringResource(R.string.shield_native_rust_not_bundled_title)
            val statusInfo = stringResource(R.string.shield_native_rust_not_bundled_subtitle)
            OrbitNoticeBanner(
                text = statusTitle,
                icon = Icons.Outlined.Memory,
                accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                trailing = {
                    OrbitInfoIconButton(
                        title = statusTitle,
                        infoText = statusInfo,
                        testTag = "info_shield_native_rust_status"
                    )
                    OrbitBadgeChip(
                        text = stringResource(R.string.shield_engine_kotlin_badge),
                        isSubtle = true
                    )
                },
                modifier = Modifier.testTag("shield_native_rust_status_card")
            )
        }
    }
}
