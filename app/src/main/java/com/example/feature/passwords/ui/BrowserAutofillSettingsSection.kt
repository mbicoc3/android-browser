package com.example.feature.passwords.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.core.datastore.BrowserAutofillMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.ui.components.OrbitInfoIconButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.passwords.autofill.SystemAutofillHelper
import com.example.feature.passwords.autofill.SystemAutofillStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserAutofillSettingsSection(
    prefs: BrowserPreferences,
    systemAutofillStatus: SystemAutofillStatus,
    onSystemAutofillEnabledChange: (Boolean) -> Unit,
    onSystemAutofillInPrivateTabsChange: (Boolean) -> Unit,
    onBrowserAutofillModeChange: (BrowserAutofillMode) -> Unit,
    onOpenSystemAutofillSettings: () -> Unit
) {
    val context = LocalContext.current
    val providerLabel = remember(systemAutofillStatus) {
        SystemAutofillHelper.resolveProviderLabel(context, systemAutofillStatus)
    }

    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
        OrbitSettingSwitchRow(
            title = stringResource(R.string.autofill_browser_enabled_title),
            icon = Icons.Outlined.Key,
            checked = prefs.systemAutofillEnabled,
            onCheckedChange = onSystemAutofillEnabledChange,
            infoText = stringResource(R.string.autofill_browser_enabled_subtitle),
            infoTestTag = "info_system_autofill_browser",
            testTag = "setting_system_autofill_browser"
        )

        if (prefs.systemAutofillEnabled) {
            OrbitSettingSwitchRow(
                title = stringResource(R.string.autofill_private_tabs_title),
                icon = Icons.Outlined.Security,
                checked = prefs.systemAutofillInPrivateTabs,
                onCheckedChange = onSystemAutofillInPrivateTabsChange,
                infoText = stringResource(R.string.autofill_private_tabs_subtitle),
                infoTestTag = "info_system_autofill_private",
                testTag = "setting_system_autofill_private"
            )

            OrbitSurfaceCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(OrbitSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.autofill_priority_title),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        OrbitInfoIconButton(
                            title = stringResource(R.string.autofill_priority_title),
                            infoText = prefs.browserAutofillMode.subtitle,
                            testTag = "info_autofill_priority"
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                    ) {
                        BrowserAutofillMode.entries.forEach { mode ->
                            OrbitSegmentPill(
                                label = mode.shortLabel,
                                selected = prefs.browserAutofillMode == mode,
                                onClick = { onBrowserAutofillModeChange(mode) },
                                modifier = Modifier.testTag("setting_autofill_mode_${mode.name.lowercase()}")
                            )
                        }
                    }
                    if (systemAutofillStatus.isSupported) {
                        Text(
                            text = if (providerLabel != null) {
                                stringResource(R.string.autofill_provider_active, providerLabel)
                            } else {
                                stringResource(R.string.autofill_provider_none)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (SystemAutofillHelper.isGooglePasswordManagerActive(systemAutofillStatus)) {
                            Text(
                                text = stringResource(R.string.autofill_google_restriction_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("setting_autofill_google_note")
                            )
                        }
                        OrbitSecondaryButton(
                            text = if (systemAutofillStatus.isOrbitEnabled) {
                                "${stringResource(R.string.autofill_settings_title)} · ${stringResource(R.string.autofill_status_active)}"
                            } else {
                                stringResource(R.string.autofill_action_manage)
                            },
                            icon = Icons.Outlined.Key,
                            onClick = onOpenSystemAutofillSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_system_autofill_button")
                        )
                    }
                }
            }
        }
    }
}
