package com.example.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.core.ui.components.OrbitGroupDivider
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

        OrbitSectionHeader(title = stringResource(R.string.settings_about_section))
        OrbitSurfaceCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(OrbitSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_about_app_name),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = stringResource(
                            R.string.settings_about_version,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_app_version_text")
                    )
                }

                OrbitGroupDivider(insetStart = false)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(OrbitSpacing.md)
                        .testTag("settings_about_developer_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_developer_mirazkbr),
                        contentDescription = stringResource(R.string.settings_about_developer_logo_desc),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("settings_developer_logo")
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.settings_about_developer_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.settings_about_developer_name),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("settings_developer_name_text")
                        )
                    }
                }
            }
        }
    }
}
