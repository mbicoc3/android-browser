package com.example.feature.passwords.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitConfirmDialog
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitInfoIconButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitSwitch
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.passwords.autofill.SystemAutofillHelper
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.viewmodel.PasswordsUiState
import com.example.feature.passwords.viewmodel.PasswordsViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultSettingsTab(
    uiState: PasswordsUiState,
    viewModel: PasswordsViewModel,
    biometricHelper: VaultBiometricKeystoreHelper
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(context) { context.findFragmentActivity() }
    val settings = uiState.settings
    var showChangeMaster by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var resetAcknowledge by remember { mutableStateOf(false) }
    var systemAutofillStatus by remember { mutableStateOf(SystemAutofillHelper.getStatus(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemAutofillStatus = SystemAutofillHelper.getStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.autofill_settings_title),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            OrbitInfoIconButton(
                                title = stringResource(R.string.autofill_settings_title),
                                infoText = stringResource(R.string.autofill_settings_subtitle),
                                testTag = "info_vault_system_autofill"
                            )
                        }
                        OrbitBadgeChip(
                            text = when {
                                !systemAutofillStatus.isSupported -> stringResource(R.string.autofill_status_unsupported)
                                systemAutofillStatus.isOrbitEnabled -> stringResource(R.string.autofill_status_active)
                                else -> stringResource(R.string.autofill_status_off)
                            },
                            accentColor = if (systemAutofillStatus.isOrbitEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            leadingDot = systemAutofillStatus.isOrbitEnabled
                        )
                    }
                    if (systemAutofillStatus.isSupported) {
                        val buttonText = if (systemAutofillStatus.isOrbitEnabled) {
                            stringResource(R.string.autofill_action_manage)
                        } else {
                            stringResource(R.string.autofill_action_enable)
                        }
                        OrbitSecondaryButton(
                            text = buttonText,
                            icon = Icons.Outlined.Key,
                            onClick = {
                                runCatching {
                                    context.startActivity(SystemAutofillHelper.buildRequestSetAutofillIntent(context))
                                }.onFailure {
                                    viewModel.reportError("System Autofill settings unavailable on this device")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("vault_system_autofill_button")
                        )
                    }
                }
            }
        }
        if (settings.biometricAvailable && activity != null) {
            item {
                OrbitSurfaceCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(OrbitSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(stringResource(R.string.vault_phone_lock_biometrics), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        OrbitSwitch(
                            checked = settings.biometricEnabled,
                            onCheckedChange = { enabled ->
                                if (!enabled) {
                                    viewModel.disableBiometric()
                                } else {
                                    val cipher = if (biometricHelper.canUseCryptoObjectAuth(activity)) {
                                        biometricHelper.prepareEncryptCipher()
                                    } else null
                                    biometricHelper.authenticate(
                                        activity = activity,
                                        title = "Enable Phone Lock & Biometric Unlock",
                                        subtitle = "",
                                        negativeButtonText = "Cancel",
                                        cipher = cipher,
                                        onSuccess = { unlocked ->
                                            if (unlocked != null) {
                                                viewModel.enableBiometricWithCipher(unlocked)
                                            } else {
                                                viewModel.enableDeviceGateBiometric()
                                            }
                                        },
                                        onError = { msg -> viewModel.reportError(msg) }
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }

        item {
            OrbitSettingSwitchRow(
                title = "Lock on App Background",
                icon = Icons.Outlined.Lock,
                checked = settings.lockOnBackground,
                onCheckedChange = { checked -> viewModel.updateSecurityPolicies(lockOnBackground = checked) },
                testTag = "vault_setting_bg_lock"
            )
        }

        item {
            OrbitSettingSwitchRow(
                title = "Require Auth for Browser Autofill",
                icon = Icons.Outlined.Key,
                checked = settings.requireAuthForBrowserAutofill,
                onCheckedChange = { checked -> viewModel.setRequireAuthForBrowserAutofill(checked) },
                testTag = "vault_setting_require_auth_autofill"
            )
        }

        item {
            OrbitSettingSwitchRow(
                title = "Allow Autofill on HTTP Sites",
                icon = Icons.Outlined.WarningAmber,
                checked = settings.allowHttpAutofill,
                onCheckedChange = { checked -> viewModel.updateSecurityPolicies(allowHttpAutofill = checked) },
                testTag = "vault_setting_http_autofill"
            )
        }

        item {
            OrbitSurfaceCard {
                Column(
                    modifier = Modifier.padding(OrbitSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(stringResource(R.string.vault_auto_lock_timeout), style = MaterialTheme.typography.titleSmall)
                    val timeouts = listOf(
                        60_000L to "1 min",
                        300_000L to "5 min",
                        900_000L to "15 min",
                        0L to "Never"
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        timeouts.forEach { (ms, label) ->
                            OrbitSegmentPill(
                                label = label,
                                selected = settings.autoLockTimeoutMs == ms,
                                onClick = { viewModel.updateSecurityPolicies(autoLockTimeoutMs = ms) }
                            )
                        }
                    }

                    Text(stringResource(R.string.vault_clipboard_clear_delay), style = MaterialTheme.typography.titleSmall)
                    val delays = listOf(15 to "15s", 30 to "30s", 60 to "60s", 0 to "Off")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        delays.forEach { (sec, label) ->
                            OrbitSegmentPill(
                                label = label,
                                selected = settings.clipboardClearSeconds == sec,
                                onClick = { viewModel.updateSecurityPolicies(clipboardClearSeconds = sec) }
                            )
                        }
                    }
                }
            }
        }

        if (settings.neverSaveDomains.isNotEmpty()) {
            item { OrbitSectionHeader(title = "Never-Save Sites") }
            item {
                OrbitSurfaceCard {
                    Column(modifier = Modifier.padding(OrbitSpacing.md)) {
                        settings.neverSaveDomains.forEach { domain ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(domain, style = MaterialTheme.typography.bodyMedium)
                                IconButton(onClick = { viewModel.removeNeverSaveDomain(domain) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove domain")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            OrbitSurfaceCard {
                Column(
                    modifier = Modifier.padding(OrbitSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OrbitSecondaryButton(
                        text = if (settings.autoVaultWithoutMaster) "Set Master Password" else "Change Master Password",
                        icon = Icons.Outlined.Password,
                        onClick = { showChangeMaster = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OrbitSecondaryButton(
                        text = "Wipe & Reset Local Vault",
                        icon = Icons.Outlined.DeleteOutline,
                        isDestructive = true,
                        onClick = {
                            resetAcknowledge = false
                            showResetConfirm = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showChangeMaster) {
        ChangeMasterPasswordDialog(
            requiresCurrentPassword = !settings.autoVaultWithoutMaster,
            onConfirm = { oldPw, newPw ->
                showChangeMaster = false
                if (settings.autoVaultWithoutMaster) {
                    viewModel.setMasterPasswordFromSession(newPw)
                } else {
                    viewModel.changeMasterPassword(oldPw, newPw)
                }
            },
            onDismiss = { showChangeMaster = false }
        )
    }

    if (showResetConfirm) {
        OrbitConfirmDialog(
            title = "Wipe Local Vault?",
            message = "Delete all stored credentials and folders?",
            confirmText = "Wipe Vault",
            dismissText = "Cancel",
            acknowledgeText = "Confirm permanent deletion",
            acknowledged = resetAcknowledge,
            onAcknowledgedChange = { resetAcknowledge = it },
            onConfirm = {
                showResetConfirm = false
                viewModel.resetVault()
            },
            onDismiss = { showResetConfirm = false }
        )
    }
}

@Composable
internal fun BackupPassphraseDialog(
    title: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    OrbitDialog(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = null,
        icon = Icons.Outlined.Key,
        actions = {
            OrbitSecondaryButton(
                text = "Cancel",
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = "Continue",
                onClick = { onConfirm(passphrase) },
                enabled = passphrase.length >= 8,
                modifier = Modifier.weight(1f)
            )
        }
    ) {
        OrbitTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            label = "Backup Passphrase (min 8 chars)",
            visualTransformation = PasswordVisualTransformation()
        )
    }
}

@Composable
private fun ChangeMasterPasswordDialog(
    requiresCurrentPassword: Boolean,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var currentPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var confirmPw by remember { mutableStateOf("") }
    val validCurrent = !requiresCurrentPassword || currentPw.isNotEmpty()

    OrbitDialog(
        onDismissRequest = onDismiss,
        title = if (requiresCurrentPassword) "Change Master Password" else "Set Master Password",
        subtitle = null,
        icon = Icons.Outlined.Password,
        actions = {
            OrbitSecondaryButton(
                text = "Cancel",
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = if (requiresCurrentPassword) "Update" else "Set",
                onClick = { onConfirm(currentPw, newPw) },
                enabled = validCurrent && newPw.length >= 8 && newPw == confirmPw,
                modifier = Modifier.weight(1f)
            )
        }
    ) {
        if (requiresCurrentPassword) {
            OrbitTextField(
                value = currentPw,
                onValueChange = { currentPw = it },
                label = "Current Master Password",
                visualTransformation = PasswordVisualTransformation()
            )
        }
        OrbitTextField(
            value = newPw,
            onValueChange = { newPw = it },
            label = "New Master Password (min 8 chars)",
            visualTransformation = PasswordVisualTransformation()
        )
        OrbitTextField(
            value = confirmPw,
            onValueChange = { confirmPw = it },
            label = "Confirm New Password",
            isError = confirmPw.isNotEmpty() && newPw != confirmPw,
            visualTransformation = PasswordVisualTransformation()
        )
    }
}
