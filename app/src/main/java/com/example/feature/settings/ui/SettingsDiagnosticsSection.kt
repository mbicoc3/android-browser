package com.example.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.settings.viewmodel.CrashDiagnosticsState

@Composable
fun SettingsDiagnosticsSection(
    crashDiagnostics: CrashDiagnosticsState,
    onClearCrashLogs: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
        OrbitSectionHeader(title = "Crash Diagnostics (Local Privacy-First)")
        OrbitSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.BugReport,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Recorded Crash Logs: ${crashDiagnostics.logCount}",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Text(
                    text = crashDiagnostics.latestSummary ?: "None",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (crashDiagnostics.logCount > 0) {
                    OrbitSecondaryButton(
                        text = "Clear Local Crash Logs",
                        isDestructive = true,
                        onClick = onClearCrashLogs,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_clear_crash_logs_button")
                    )
                }
            }
        }

        OrbitSectionHeader(title = "About Orbit")
        OrbitSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Orbit Browser",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_app_version_text")
                    )
                }
            }
        }
    }
}
