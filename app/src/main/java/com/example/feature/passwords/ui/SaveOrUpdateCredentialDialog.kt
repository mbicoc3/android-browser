package com.example.feature.passwords.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSheetActionRow
import com.example.core.ui.components.OrbitSheetHairlineDivider
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSheetPrimaryButton
import com.example.core.ui.components.OrbitSheetSecondaryButton
import com.example.core.ui.components.OrbitSheetStatusPill
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitEmerald
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.domain.PasswordGenerator
import com.example.feature.passwords.domain.PasswordStrength
import com.example.feature.passwords.model.PendingCredentialSaveRequest
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.repository.LocalVaultRepository

@Composable
fun SaveOrUpdateCredentialDialog(
    request: PendingCredentialSaveRequest,
    onConfirmSave: (title: String, saveAsNew: Boolean) -> Unit,
    onNeverForSite: () -> Unit,
    onDismiss: () -> Unit,
    @Suppress("UNUSED_PARAMETER") lockState: VaultLockState = VaultLockState.UNLOCKED,
    @Suppress("UNUSED_PARAMETER") localVaultRepository: LocalVaultRepository? = null,
    @Suppress("UNUSED_PARAMETER") biometricHelper: VaultBiometricKeystoreHelper? = null,
    @Suppress("UNUSED_PARAMETER") biometricEnabled: Boolean = false,
    onConfirmSaveEdited: ((title: String, username: String, password: String, saveAsNew: Boolean) -> Unit)? = null
) {
    val isUpdate = request.existingCredentialId != null
    var title by remember(request) { mutableStateOf(request.existingTitle ?: request.domain) }
    var username by remember(request) { mutableStateOf(request.username) }
    var password by remember(request) { mutableStateOf(request.password) }
    var showPass by remember { mutableStateOf(false) }

    val strengthReport = remember(password) { PasswordGenerator.evaluateStrength(password) }
    val strengthColor = when (strengthReport.strength) {
        PasswordStrength.WEAK -> MaterialTheme.colorScheme.error
        PasswordStrength.FAIR -> MaterialTheme.colorScheme.tertiary
        PasswordStrength.GOOD -> MaterialTheme.colorScheme.primary
        PasswordStrength.STRONG -> OrbitEmerald
    }

    fun dispatchSave(saveAsNew: Boolean) {
        if (password.isBlank()) return
        if (onConfirmSaveEdited != null) {
            onConfirmSaveEdited(title, username, password, saveAsNew)
        } else {
            onConfirmSave(title, saveAsNew)
        }
    }

    val primaryEnabled = password.isNotBlank()

    OrbitModalBottomSheet(onDismissRequest = onDismiss) {
        OrbitSheetHeader(
            title = if (isUpdate) "Update Saved Password?" else "Save Password?",
            subtitle = request.domain,
            icon = Icons.Rounded.Key,
            iconTint = MaterialTheme.colorScheme.primary,
            trailing = {
                OrbitSheetStatusPill(
                    text = if (isUpdate) "Update" else "New Login"
                )
            }
        )

        OrbitSheetPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OrbitTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = "Account Title",
                    modifier = Modifier.testTag("save_credential_title_input")
                )
                OrbitTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = "Username or Email",
                    modifier = Modifier.testTag("save_credential_username_input")
                )
                OrbitTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "Password",
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(
                                imageVector = if (showPass) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle password"
                            )
                        }
                    },
                    modifier = Modifier.testTag("save_credential_password_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrbitBadgeChip(
                        text = strengthReport.strength.label,
                        accentColor = strengthColor,
                        leadingDot = true
                    )
                    OrbitBadgeChip(
                        text = "AES-256 Encrypted",
                        accentColor = OrbitEmerald,
                        leadingIcon = Icons.Rounded.Shield
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitSheetSecondaryButton(
                text = "Not now",
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitSheetPrimaryButton(
                text = if (isUpdate) "Update" else "Save",
                icon = Icons.Rounded.Check,
                enabled = primaryEnabled,
                onClick = { dispatchSave(saveAsNew = false) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("save_credential_confirm_button")
            )
        }

        OrbitSheetPanel {
            if (isUpdate) {
                OrbitSheetActionRow(
                    title = "Save as a separate new entry",
                    icon = Icons.Rounded.Add,
                    iconTint = MaterialTheme.colorScheme.primary,
                    onClick = {
                        if (primaryEnabled) dispatchSave(saveAsNew = true)
                    }
                )
                OrbitSheetHairlineDivider()
            }
            OrbitSheetActionRow(
                title = "Never save for ${request.domain}",
                icon = Icons.Rounded.Block,
                iconTint = MaterialTheme.colorScheme.error,
                onClick = onNeverForSite
            )
        }
    }
}
