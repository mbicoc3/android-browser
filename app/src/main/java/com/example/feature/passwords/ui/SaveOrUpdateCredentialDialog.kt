package com.example.feature.passwords.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitTextField
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.model.PendingCredentialSaveRequest
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.repository.LocalVaultRepository
import kotlinx.coroutines.launch

@Composable
fun SaveOrUpdateCredentialDialog(
    request: PendingCredentialSaveRequest,
    onConfirmSave: (title: String, saveAsNew: Boolean) -> Unit,
    onNeverForSite: () -> Unit,
    onDismiss: () -> Unit,
    lockState: VaultLockState = VaultLockState.UNLOCKED,
    localVaultRepository: LocalVaultRepository? = null,
    biometricHelper: VaultBiometricKeystoreHelper? = null,
    biometricEnabled: Boolean = false,
    onConfirmSaveEdited: ((title: String, username: String, password: String, saveAsNew: Boolean) -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val scope = rememberCoroutineScope()

    val isUpdate = request.existingCredentialId != null
    var title by remember(request) { mutableStateOf(request.existingTitle ?: request.domain) }
    var username by remember(request) { mutableStateOf(request.username) }
    var password by remember(request) { mutableStateOf(request.password) }
    var showPass by remember { mutableStateOf(false) }

    var masterPassword by remember(request) { mutableStateOf("") }
    var useMasterForSetup by remember(request) { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val needsInlineSetup = lockState == VaultLockState.UNINITIALIZED && localVaultRepository != null
    val needsInlineUnlock = (lockState == VaultLockState.LOCKED || lockState == VaultLockState.LOADING) &&
        localVaultRepository != null
    val canDeviceAuthSetup = needsInlineSetup &&
        biometricHelper != null &&
        activity != null &&
        localVaultRepository?.securitySettings?.value?.biometricAvailable == true
    val canDeviceAuthUnlock = needsInlineUnlock &&
        biometricEnabled &&
        biometricHelper != null &&
        activity != null

    fun dispatchSave(saveAsNew: Boolean) {
        if (onConfirmSaveEdited != null) {
            onConfirmSaveEdited(title, username, password, saveAsNew)
        } else {
            onConfirmSave(title, saveAsNew)
        }
    }

    fun submitWithInlineGate(saveAsNew: Boolean) {
        if (isBusy || password.isBlank()) return
        errorMsg = null

        if (!needsInlineSetup && !needsInlineUnlock) {
            dispatchSave(saveAsNew)
            return
        }

        val repo = localVaultRepository ?: run {
            dispatchSave(saveAsNew)
            return
        }

        if (needsInlineSetup) {
            if (canDeviceAuthSetup && !useMasterForSetup) {
                val act = activity ?: return
                val helper = biometricHelper ?: return
                val cipher = if (helper.canUseCryptoObjectAuth(act)) {
                    helper.prepareEncryptCipher()
                } else null
                helper.authenticate(
                    activity = act,
                    title = "Protect Password",
                    subtitle = request.domain,
                    negativeButtonText = "Cancel",
                    cipher = cipher,
                    onSuccess = { unlockedCipher ->
                        scope.launch {
                            isBusy = true
                            val res = repo.createVaultWithDeviceAuth(unlockedCipher)
                            isBusy = false
                            if (res.isSuccess) {
                                dispatchSave(saveAsNew)
                            } else {
                                errorMsg = res.exceptionOrNull()?.message ?: "Vault setup failed"
                            }
                        }
                    },
                    onError = { msg -> errorMsg = msg }
                )
            } else {
                if (masterPassword.length < 8) {
                    errorMsg = "Min 8 characters"
                    return
                }
                scope.launch {
                    isBusy = true
                    val res = repo.createVault(masterPassword.toCharArray())
                    masterPassword = ""
                    isBusy = false
                    if (res.isSuccess) {
                        dispatchSave(saveAsNew)
                    } else {
                        errorMsg = res.exceptionOrNull()?.message ?: "Vault setup failed"
                    }
                }
            }
            return
        }

        if (needsInlineUnlock) {
            if (masterPassword.isNotEmpty()) {
                scope.launch {
                    isBusy = true
                    val res = repo.unlockWithMasterPassword(masterPassword.toCharArray())
                    masterPassword = ""
                    isBusy = false
                    if (res.isSuccess) {
                        dispatchSave(saveAsNew)
                    } else {
                        errorMsg = res.exceptionOrNull()?.message ?: "Invalid master password"
                    }
                }
            } else if (canDeviceAuthUnlock) {
                val act = activity ?: return
                val helper = biometricHelper ?: return
                val useDeviceGate = helper.hasDeviceGateKey()
                val cipher = if (useDeviceGate) null else repo.prepareBiometricUnlockCipher()
                if (cipher == null && !useDeviceGate) {
                    errorMsg = "Enter Master Password"
                    return
                }
                helper.authenticate(
                    activity = act,
                    title = "Unlock Vault",
                    subtitle = request.domain,
                    negativeButtonText = "Password",
                    cipher = cipher,
                    onSuccess = { unlockedCipher ->
                        scope.launch {
                            isBusy = true
                            val res = if (unlockedCipher != null) {
                                repo.unlockWithBiometricCipher(unlockedCipher)
                            } else {
                                repo.unlockWithDeviceGate()
                            }
                            isBusy = false
                            if (res.isSuccess) {
                                dispatchSave(saveAsNew)
                            } else {
                                errorMsg = res.exceptionOrNull()?.message ?: "Unlock failed"
                            }
                        }
                    },
                    onError = { msg -> errorMsg = msg }
                )
            } else {
                errorMsg = "Enter Master Password"
            }
        }
    }

    val primaryEnabled = !isBusy &&
        password.isNotBlank() &&
        when {
            needsInlineSetup && (!canDeviceAuthSetup || useMasterForSetup) -> masterPassword.length >= 8
            needsInlineUnlock && !canDeviceAuthUnlock -> masterPassword.isNotEmpty()
            else -> true
        }

    OrbitDialog(
        onDismissRequest = onDismiss,
        title = if (isUpdate) "Update Saved Password?" else "Save Password?",
        subtitle = request.domain,
        icon = Icons.Rounded.Key,
        actions = {
            OrbitSecondaryButton(
                text = "Not now",
                enabled = !isBusy,
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = when {
                    needsInlineUnlock -> if (isUpdate) "Unlock & Update" else "Unlock & Save"
                    isUpdate -> "Update"
                    else -> "Save"
                },
                icon = if ((needsInlineSetup && canDeviceAuthSetup && !useMasterForSetup) ||
                    (needsInlineUnlock && canDeviceAuthUnlock && masterPassword.isEmpty())
                ) Icons.Rounded.Fingerprint else null,
                enabled = primaryEnabled,
                isLoading = isBusy,
                onClick = { submitWithInlineGate(saveAsNew = false) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("save_credential_confirm_button")
            )
        }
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
            label = "Username",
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

        if ((needsInlineSetup && (!canDeviceAuthSetup || useMasterForSetup)) || needsInlineUnlock) {
            OrbitTextField(
                value = masterPassword,
                onValueChange = {
                    masterPassword = it
                    errorMsg = null
                },
                label = if (needsInlineSetup) "Master Password (min 8 chars)" else "Vault Master Password",
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.testTag("save_credential_master_input")
            )
        }

        if (needsInlineSetup && canDeviceAuthSetup) {
            OrbitGhostButton(
                text = if (useMasterForSetup) "Use Phone Lock" else "Use Master Password",
                enabled = !isBusy,
                onClick = {
                    useMasterForSetup = !useMasterForSetup
                    errorMsg = null
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        errorMsg?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        if (isUpdate) {
            OrbitGhostButton(
                text = "Save as a separate new entry",
                enabled = primaryEnabled,
                onClick = { submitWithInlineGate(saveAsNew = true) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        OrbitGhostButton(
            text = "Never save for ${request.domain}",
            isDestructive = true,
            enabled = !isBusy,
            onClick = onNeverForSite,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
