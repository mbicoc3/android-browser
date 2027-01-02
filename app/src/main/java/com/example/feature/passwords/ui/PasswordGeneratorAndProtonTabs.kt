package com.example.feature.passwords.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitCheckboxRow
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSlider
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.passwords.domain.PasswordStrength
import com.example.feature.passwords.model.ProtonPassStatus
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.viewmodel.PasswordsUiState
import com.example.feature.passwords.viewmodel.PasswordsViewModel
import kotlin.math.roundToInt

@Composable
fun PasswordGeneratorTab(
    uiState: PasswordsUiState,
    viewModel: PasswordsViewModel
) {
    val opts = uiState.generatorOptions
    val strength = uiState.generatedStrength

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(OrbitSpacing.md),
        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
    ) {
        item {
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
                        Text(stringResource(R.string.password_gen_title), style = MaterialTheme.typography.titleMedium)
                        OrbitBadgeChip(text = "${strength.strength.label} · ${strength.entropyBits}b")
                    }
                    Text(
                        text = uiState.generatedPassword,
                        style = OrbitMonoStyle,
                        modifier = Modifier.testTag("generator_password_output")
                    )
                    LinearProgressIndicator(
                        progress = { strength.strength.scorePercent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = when (strength.strength) {
                            PasswordStrength.WEAK -> MaterialTheme.colorScheme.error
                            PasswordStrength.FAIR -> MaterialTheme.colorScheme.onSurfaceVariant
                            PasswordStrength.GOOD,
                            PasswordStrength.STRONG -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                        OrbitPrimaryButton(
                            text = "Copy",
                            icon = Icons.Outlined.ContentCopy,
                            onClick = {
                                viewModel.copySensitiveSecret("Generated password", uiState.generatedPassword)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("generator_copy_button")
                        )
                        OrbitSecondaryButton(
                            text = "Regenerate",
                            icon = Icons.Outlined.Refresh,
                            onClick = viewModel::regeneratePassword,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("generator_regenerate_button")
                        )
                    }
                }
            }
        }

        item {
            OrbitSurfaceCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(OrbitSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.password_gen_length_label), style = MaterialTheme.typography.titleSmall)
                        Text("${opts.length} characters", style = MaterialTheme.typography.labelLarge)
                    }
                    OrbitSlider(
                        value = opts.length.toFloat(),
                        onValueChange = { value ->
                            viewModel.updateGeneratorOptions { it.copy(length = value.roundToInt()) }
                        },
                        valueRange = 8f..48f
                    )
                    OrbitCheckboxRow(
                        title = "Uppercase (A-Z)",
                        checked = opts.includeUppercase,
                        onCheckedChange = { checked ->
                            viewModel.updateGeneratorOptions { it.copy(includeUppercase = checked) }
                        }
                    )
                    OrbitCheckboxRow(
                        title = "Lowercase (a-z)",
                        checked = opts.includeLowercase,
                        onCheckedChange = { checked ->
                            viewModel.updateGeneratorOptions { it.copy(includeLowercase = checked) }
                        }
                    )
                    OrbitCheckboxRow(
                        title = "Numbers (0-9)",
                        checked = opts.includeDigits,
                        onCheckedChange = { checked ->
                            viewModel.updateGeneratorOptions { it.copy(includeDigits = checked) }
                        }
                    )
                    OrbitCheckboxRow(
                        title = "Symbols (!@#\$...)",
                        checked = opts.includeSymbols,
                        onCheckedChange = { checked ->
                            viewModel.updateGeneratorOptions { it.copy(includeSymbols = checked) }
                        }
                    )
                    OrbitCheckboxRow(
                        title = "Exclude ambiguous (0, O, 1, l, I)",
                        checked = opts.excludeAmbiguous,
                        onCheckedChange = { checked ->
                            viewModel.updateGeneratorOptions { it.copy(excludeAmbiguous = checked) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ProtonPassTab(
    status: ProtonPassStatus?,
    protonPassIntegration: ProtonPassIntegration,
    onRefreshStatus: () -> Unit,
    onError: (String) -> Unit = {}
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(OrbitSpacing.md),
        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
    ) {
        item {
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
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.proton_pass_integration_title), style = MaterialTheme.typography.titleMedium)
                        }
                        IconButton(onClick = onRefreshStatus) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh status")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OrbitBadgeChip(
                            text = if (status?.isInstalled == true) "App Installed" else "Not Installed"
                        )
                        OrbitBadgeChip(
                            text = if (status?.hasSystemAutofillEnabled == true) "Autofill Enabled" else "Autofill Off"
                        )
                    }

                    val openFailedError = stringResource(R.string.proton_pass_error_open_failed)
                    val launchUnavailableError = stringResource(R.string.proton_pass_error_launch_unavailable)
                    val noStoreError = stringResource(R.string.proton_pass_error_no_store)
                    val autofillSettingsUnavailableError = stringResource(R.string.proton_pass_error_autofill_settings_unavailable)

                    Row(horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                        if (status?.isInstalled == true) {
                            OrbitPrimaryButton(
                                text = "Open Proton Pass",
                                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                                onClick = {
                                    val intent = protonPassIntegration.buildOpenProtonPassIntent()
                                    if (intent != null) {
                                        runCatching { context.startActivity(intent) }
                                            .onFailure { onError(openFailedError) }
                                    } else {
                                        onError(launchUnavailableError)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            OrbitPrimaryButton(
                                text = "Get Proton Pass",
                                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                                onClick = {
                                    runCatching {
                                        context.startActivity(protonPassIntegration.buildInstallProtonPassIntent())
                                    }.onFailure {
                                        onError(noStoreError)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        OrbitSecondaryButton(
                            text = "Autofill Settings",
                            icon = Icons.Outlined.Settings,
                            onClick = {
                                runCatching {
                                    context.startActivity(protonPassIntegration.buildAutofillSettingsIntent())
                                }.onFailure {
                                    onError(autofillSettingsUnavailableError)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
