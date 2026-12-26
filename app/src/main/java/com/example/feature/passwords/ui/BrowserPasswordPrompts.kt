package com.example.feature.passwords.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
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
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.core.webengine.WebEngineSession
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.domain.PasswordGenerator
import com.example.feature.passwords.model.AutofillPromptRequest
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.ProtonPassStatus
import com.example.feature.passwords.model.WebFormType
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import com.example.feature.sandbox.model.SandboxModel
import kotlinx.coroutines.launch

@Composable
fun BrowserAutofillPromptSheet(
    request: AutofillPromptRequest,
    sessionProvider: () -> WebEngineSession?,
    coordinator: BrowserPasswordCoordinator,
    localVaultRepository: LocalVaultRepository,
    biometricHelper: VaultBiometricKeystoreHelper,
    protonPassIntegration: ProtonPassIntegration,
    protonStatus: ProtonPassStatus,
    biometricEnabled: Boolean,
    activeSandbox: SandboxModel? = null,
    onCredentialSelectedInSandbox: ((sandboxId: String, credentialId: String) -> Unit)? = null,
    showSystemAutofillAction: Boolean = false,
    onUseSystemAutofill: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val scope = rememberCoroutineScope()
    var masterPassword by remember { mutableStateOf("") }
    var unlockError by remember { mutableStateOf<String?>(null) }
    var generatedPassword by remember(request.pageUrl) { mutableStateOf(PasswordGenerator.generate()) }

    var showQuickAdd by remember(request.pageUrl) { mutableStateOf(false) }
    var quickTitle by remember(request.pageUrl) { mutableStateOf(request.host) }
    var quickUsername by remember(request.pageUrl) { mutableStateOf("") }
    var quickPassword by remember(request.pageUrl) { mutableStateOf("") }
    var showQuickPassword by remember { mutableStateOf(false) }
    var expandedToSheet by remember(request.tabId, request.pageUrl) { mutableStateOf(false) }

    val preferredId = activeSandbox?.preferredCredentialId
    val orderedMatches = remember(request.matches, preferredId) {
        if (preferredId == null) request.matches
        else request.matches.sortedByDescending { it.credential.id == preferredId }
    }

    if (!expandedToSheet) {
        AutofillInlineSuggestionBar(
            request = request,
            orderedMatches = orderedMatches,
            activeSandbox = activeSandbox,
            generatedPassword = generatedPassword,
            showSystemAutofillAction = showSystemAutofillAction && onUseSystemAutofill != null,
            onSelectCredential = { cred ->
                if (activeSandbox != null) {
                    onCredentialSelectedInSandbox?.invoke(activeSandbox.id, cred.id)
                }
                coordinator.fillSelectedCredential(sessionProvider(), cred)
            },
            onFillGeneratedPassword = {
                coordinator.fillGeneratedPassword(sessionProvider(), generatedPassword)
            },
            onUseSystemAutofill = { onUseSystemAutofill?.invoke() },
            onExpandOptions = { expandedToSheet = true },
            onDismiss = coordinator::dismissAutofillPrompt
        )
        return
    }

    OrbitModalBottomSheet(onDismissRequest = coordinator::dismissAutofillPrompt) {
        OrbitSheetHeader(
            title = when (request.formType) {
                WebFormType.REGISTRATION -> "Sign Up"
                WebFormType.PASSWORD_CHANGE -> "Change Password"
                WebFormType.LOGIN -> "Autofill"
            },
            subtitle = request.host,
            icon = Icons.Outlined.Key,
            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
            trailing = {
                OrbitSheetStatusPill(
                    text = if (request.matches.isNotEmpty()) {
                        "${request.matches.size} Saved"
                    } else {
                        "AES-256"
                    }
                )
            }
        )

        if (request.hasBlockedHttpMatches) {
            OrbitSheetPanel {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Text(
                            text = "Autofill paused on unencrypted HTTP (${request.host})",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (!request.isIncognito) {
                        OrbitSheetSecondaryButton(
                            text = "Allow HTTP Autofill",
                            onClick = coordinator::allowHttpOnceAndRefresh,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        if (request.vaultLockedWithMatches) {
            OrbitSheetPanel {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = "Strict Autofill Lock Enabled",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                    OrbitTextField(
                        value = masterPassword,
                        onValueChange = { masterPassword = it },
                        label = "Master Password",
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    unlockError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OrbitSheetPrimaryButton(
                            text = "Unlock",
                            enabled = masterPassword.isNotEmpty(),
                            onClick = {
                                scope.launch {
                                    val res = coordinator.unlockWithMasterPassword(masterPassword.toCharArray())
                                    masterPassword = ""
                                    unlockError = res.exceptionOrNull()?.message
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (biometricEnabled && activity != null) {
                            OrbitSheetSecondaryButton(
                                text = "Phone Lock",
                                icon = Icons.Outlined.Fingerprint,
                                onClick = {
                                    val useDeviceGate = biometricHelper.hasDeviceGateKey()
                                    val cipher = if (useDeviceGate) null else localVaultRepository.prepareBiometricUnlockCipher()
                                    if (cipher == null && !useDeviceGate) {
                                        unlockError = "Use Master Password"
                                        return@OrbitSheetSecondaryButton
                                    }
                                    biometricHelper.authenticate(
                                        activity = activity,
                                        title = "Unlock Autofill",
                                        subtitle = request.host,
                                        negativeButtonText = "Password",
                                        cipher = cipher,
                                        onSuccess = { unlocked ->
                                            scope.launch {
                                                val res = if (unlocked != null) {
                                                    coordinator.unlockWithBiometricCipher(unlocked)
                                                } else {
                                                    coordinator.unlockWithDeviceGate()
                                                }
                                                unlockError = res.exceptionOrNull()?.message
                                            }
                                        },
                                        onError = { msg -> unlockError = msg }
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        if (request.matches.isNotEmpty()) {
            OrbitSheetPanel {
                orderedMatches.forEachIndexed { index, candidate ->
                    if (index > 0) OrbitSheetHairlineDivider()
                    val cred = candidate.credential
                    val isSandboxPreferred = activeSandbox != null && cred.id == preferredId
                    AutofillAccountRow(
                        credential = cred,
                        sandboxBadge = if (isSandboxPreferred) activeSandbox.name else null,
                        onClick = {
                            if (activeSandbox != null) {
                                onCredentialSelectedInSandbox?.invoke(activeSandbox.id, cred.id)
                            }
                            coordinator.fillSelectedCredential(sessionProvider(), cred)
                        }
                    )
                }
            }
        }

        if (request.formType != WebFormType.LOGIN && request.hasPasswordField) {
            OrbitSheetPanel {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "Strong Password Suggestion",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OrbitBadgeChip(text = "Strong", leadingDot = true)
                            IconButton(onClick = { generatedPassword = PasswordGenerator.generate() }) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Regenerate password")
                            }
                        }
                    }
                    Text(
                        text = generatedPassword,
                        style = OrbitMonoStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    OrbitSheetPrimaryButton(
                        text = "Fill Generated Password",
                        onClick = { coordinator.fillGeneratedPassword(sessionProvider(), generatedPassword) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (!request.isIncognito && !request.vaultLockedWithMatches && request.hasPasswordField) {
            OrbitSheetPanel {
                OrbitSheetActionRow(
                    title = "Add & Fill Login for ${request.host}",
                    icon = Icons.Outlined.Add,
                    onClick = { showQuickAdd = !showQuickAdd },
                    modifier = Modifier.testTag("autofill_quick_add_toggle")
                )
                AnimatedVisibility(visible = showQuickAdd) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .padding(bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OrbitTextField(
                            value = quickTitle,
                            onValueChange = { quickTitle = it },
                            label = "Account Title",
                            modifier = Modifier.testTag("autofill_quick_add_title")
                        )
                        OrbitTextField(
                            value = quickUsername,
                            onValueChange = { quickUsername = it },
                            label = "Username or Email",
                            modifier = Modifier.testTag("autofill_quick_add_username")
                        )
                        OrbitTextField(
                            value = quickPassword,
                            onValueChange = { quickPassword = it },
                            label = "Password",
                            visualTransformation = if (showQuickPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                Row {
                                    IconButton(onClick = { quickPassword = PasswordGenerator.generate() }) {
                                        Icon(Icons.Outlined.AutoFixHigh, contentDescription = "Generate password")
                                    }
                                    IconButton(onClick = { showQuickPassword = !showQuickPassword }) {
                                        Icon(
                                            imageVector = if (showQuickPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = "Toggle password"
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.testTag("autofill_quick_add_password")
                        )
                        OrbitSheetPrimaryButton(
                            text = "Save & Fill",
                            icon = Icons.Outlined.Check,
                            enabled = quickPassword.isNotBlank(),
                            onClick = {
                                coordinator.quickAddAndFillFromAutofill(
                                    session = sessionProvider(),
                                    title = quickTitle,
                                    username = quickUsername,
                                    password = quickPassword
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_quick_add_submit")
                        )
                    }
                }
            }
        }

        if (showSystemAutofillAction && onUseSystemAutofill != null) {
            OrbitSheetSecondaryButton(
                text = stringResource(R.string.autofill_use_system_provider),
                icon = Icons.Outlined.Key,
                onClick = onUseSystemAutofill,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("autofill_use_system_autofill")
            )
        }

        if (protonStatus.isInstalled) {
            OrbitSheetSecondaryButton(
                text = "Open Proton Pass",
                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                onClick = {
                    protonPassIntegration.buildOpenProtonPassIntent()?.let { intent ->
                        runCatching { context.startActivity(intent) }
                            .onFailure { unlockError = "Unable to open Proton Pass" }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun AutofillAccountRow(
    credential: Credential,
    sandboxBadge: String?,
    onClick: () -> Unit
) {
    val avatarChar = credential.username?.trim()?.firstOrNull()?.uppercaseChar()
        ?: credential.title.trim().firstOrNull()?.uppercaseChar()
        ?: 'O'
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("autofill_candidate_${credential.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = avatarChar.toString(),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = credential.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            credential.username?.takeIf { it.isNotBlank() }?.let { user ->
                Text(
                    text = user,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!sandboxBadge.isNullOrBlank()) {
            OrbitBadgeChip(text = sandboxBadge)
        } else {
            OrbitBadgeChip(
                text = "Fill",
                leadingIcon = Icons.Outlined.Shield
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
            contentDescription = "Fill credential",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun AutofillInlineSuggestionBar(
    request: AutofillPromptRequest,
    orderedMatches: List<com.example.feature.passwords.model.AutofillMatchCandidate>,
    activeSandbox: SandboxModel?,
    generatedPassword: String,
    showSystemAutofillAction: Boolean,
    onSelectCredential: (Credential) -> Unit,
    onFillGeneratedPassword: () -> Unit,
    onUseSystemAutofill: () -> Unit,
    onExpandOptions: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .testTag("autofill_inline_suggestion_bar"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = com.example.core.ui.theme.OrbitElevations.None,
            shadowElevation = com.example.core.ui.theme.OrbitElevations.Popup,
            border = BorderStroke(
                com.example.core.ui.theme.OrbitBorders.Hairline,
                MaterialTheme.colorScheme.outlineVariant
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Key,
                    contentDescription = stringResource(R.string.autofill_inline_label),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    orderedMatches.forEach { candidate ->
                        val cred = candidate.credential
                        val label = cred.username?.takeIf { it.isNotBlank() } ?: cred.title
                        val suffix = if (activeSandbox != null && cred.id == activeSandbox.preferredCredentialId) {
                            " · ${activeSandbox.name}"
                        } else {
                            ""
                        }
                        Surface(
                            onClick = { onSelectCredential(cred) },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("autofill_candidate_${cred.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "$label$suffix",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (request.vaultLockedWithMatches) {
                        OrbitBadgeChip(
                            text = stringResource(R.string.autofill_inline_unlock),
                            leadingIcon = Icons.Outlined.Lock,
                            onClick = onExpandOptions,
                            modifier = Modifier.testTag("autofill_inline_unlock_chip")
                        )
                    }

                    if (request.hasBlockedHttpMatches) {
                        OrbitBadgeChip(
                            text = stringResource(R.string.autofill_allow_http_action),
                            leadingIcon = Icons.Outlined.WarningAmber,
                            onClick = onExpandOptions,
                            modifier = Modifier.testTag("autofill_inline_http_chip")
                        )
                    }

                    if (request.formType != WebFormType.LOGIN && request.hasPasswordField) {
                        Surface(
                            onClick = onFillGeneratedPassword,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("autofill_inline_generate_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoFixHigh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${stringResource(R.string.autofill_inline_suggest_pw)} · ${generatedPassword.take(8)}…",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (showSystemAutofillAction) {
                        Surface(
                            onClick = onUseSystemAutofill,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("autofill_use_system_autofill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Key,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = stringResource(R.string.autofill_use_system_provider),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = onExpandOptions,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("autofill_expand_sheet_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.autofill_inline_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("autofill_suggestion_dismiss_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
