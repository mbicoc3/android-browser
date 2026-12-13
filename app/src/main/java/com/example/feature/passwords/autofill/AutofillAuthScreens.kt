package com.example.feature.passwords.autofill

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitFilterField
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.passwords.domain.DomainMatchQuality
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.VaultLockState
import kotlinx.coroutines.launch

@Composable
internal fun AutofillAuthContent(
    session: AutofillAuthSession,
    lockState: VaultLockState,
    biometricEnabled: Boolean,
    allowHttpAutofill: Boolean,
    credentials: List<Credential>,
    onMasterUnlock: suspend (CharArray) -> Result<Unit>,
    onBiometricPrompt: (onError: (String) -> Unit) -> Unit,
    onAllowHttp: suspend () -> Unit,
    onSelectCredential: (Credential) -> Unit,
    onConfirmSave: suspend (String, String, String) -> Result<String>,
    onNeverSave: suspend (String) -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var autoDispatchedSingleMatch by remember(session.token) { mutableStateOf(false) }

    val matchedCredentials = remember(credentials, session.lookupUrls, allowHttpAutofill) {
        credentials.mapNotNull { cred ->
            val best = session.lookupUrls.maxOfOrNull { target ->
                DomainMatcher.match(
                    pageUrl = target,
                    storedUrlOrDomain = cred.websiteUrl,
                    allowSubdomains = true,
                    allowInsecureHttp = allowHttpAutofill
                ).rank
            } ?: DomainMatchQuality.NONE.rank
            if (best > DomainMatchQuality.BLOCKED_INSECURE_HTTP.rank) cred to best else null
        }.sortedByDescending { it.second }.map { it.first }
    }

    LaunchedEffect(lockState, matchedCredentials.size, session.mode) {
        if (lockState == VaultLockState.UNLOCKED &&
            session.mode == AutofillAuthMode.UNLOCK_AND_FILL &&
            matchedCredentials.size == 1 &&
            !autoDispatchedSingleMatch
        ) {
            autoDispatchedSingleMatch = true
            onSelectCredential(matchedCredentials.first())
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.autofill_auth_title),
                subtitle = session.displayLabel,
                onBackClick = onCancel,
                actions = {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("autofill_auth_close_button")
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .padding(OrbitSpacing.md),
            contentAlignment = Alignment.TopCenter
        ) {
            when (lockState) {
                VaultLockState.LOADING -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                VaultLockState.UNINITIALIZED -> {
                    if (session.mode == AutofillAuthMode.SAVE_CREDENTIAL && session.pendingSave != null) {
                        ConfirmSystemSaveCard(
                            pending = session.pendingSave,
                            onConfirmSave = { title, user ->
                                onConfirmSave(title, user, session.pendingSave.password)
                            },
                            onNeverSave = {
                                scope.launch { onNeverSave(session.pendingSave.websiteUrl) }
                            },
                            onCancel = onCancel
                        )
                    } else {
                        OrbitSurfaceCard(modifier = Modifier.widthIn(max = 520.dp)) {
                            Column(
                                modifier = Modifier.padding(OrbitSpacing.lg),
                                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                            ) {
                                Text(
                                    text = stringResource(R.string.autofill_vault_uninitialized_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                OrbitSecondaryButton(
                                    text = stringResource(R.string.action_cancel),
                                    onClick = onCancel,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
                VaultLockState.LOCKED -> {
                    LockedAutofillGateCard(
                        biometricEnabled = biometricEnabled,
                        onMasterUnlock = onMasterUnlock,
                        onBiometricPrompt = onBiometricPrompt,
                        onCancel = onCancel
                    )
                }
                VaultLockState.UNLOCKED -> {
                    if (session.mode == AutofillAuthMode.SAVE_CREDENTIAL && session.pendingSave != null) {
                        ConfirmSystemSaveCard(
                            pending = session.pendingSave,
                            onConfirmSave = { title, user ->
                                onConfirmSave(title, user, session.pendingSave.password)
                            },
                            onNeverSave = {
                                scope.launch { onNeverSave(session.pendingSave.websiteUrl) }
                            },
                            onCancel = onCancel
                        )
                    } else {
                        CredentialPickerList(
                            displayLabel = session.displayLabel,
                            matchedCredentials = matchedCredentials,
                            allCredentials = credentials,
                            showHttpNotice = session.allowHttpUnlockShortcut && !allowHttpAutofill,
                            onAllowHttp = { scope.launch { onAllowHttp() } },
                            onSelect = onSelectCredential
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LockedAutofillGateCard(
    biometricEnabled: Boolean,
    onMasterUnlock: suspend (CharArray) -> Result<Unit>,
    onBiometricPrompt: (onError: (String) -> Unit) -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var promptedOnce by remember { mutableStateOf(false) }

    LaunchedEffect(biometricEnabled) {
        if (biometricEnabled && !promptedOnce) {
            promptedOnce = true
            onBiometricPrompt { errorMsg = it }
        }
    }

    OrbitSurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 520.dp)
    ) {
        Column(
            modifier = Modifier.padding(OrbitSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = stringResource(R.string.autofill_auth_locked_heading),
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (biometricEnabled) {
                OrbitPrimaryButton(
                    text = stringResource(R.string.autofill_auth_biometric_button),
                    icon = Icons.Outlined.Fingerprint,
                    onClick = { onBiometricPrompt { errorMsg = it } },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("autofill_auth_biometric_button")
                )
            }

            OrbitTextField(
                value = password,
                onValueChange = { password = it },
                label = stringResource(R.string.autofill_auth_master_label),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.testTag("autofill_auth_master_input")
            )

            errorMsg?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                OrbitSecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                )
                OrbitPrimaryButton(
                    text = stringResource(R.string.autofill_auth_unlock_action),
                    enabled = password.isNotEmpty() && !isBusy,
                    isLoading = isBusy,
                    onClick = {
                        isBusy = true
                        scope.launch {
                            val res = onMasterUnlock(password.toCharArray())
                            password = ""
                            isBusy = false
                            errorMsg = res.exceptionOrNull()?.message
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("autofill_auth_unlock_button")
                )
            }
        }
    }
}

@Composable
private fun ConfirmSystemSaveCard(
    pending: PendingSystemSaveData,
    onConfirmSave: suspend (String, String) -> Result<String>,
    onNeverSave: () -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember(pending) { mutableStateOf(pending.title) }
    var username by remember(pending) { mutableStateOf(pending.username) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    OrbitSurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 520.dp)
    ) {
        Column(
            modifier = Modifier.padding(OrbitSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Text(
                text = stringResource(R.string.autofill_save_title),
                style = MaterialTheme.typography.titleMedium
            )
            OrbitTextField(
                value = title,
                onValueChange = { title = it },
                label = stringResource(R.string.autofill_save_label_title),
                modifier = Modifier.testTag("autofill_save_title_input")
            )
            OrbitTextField(
                value = username,
                onValueChange = { username = it },
                label = stringResource(R.string.autofill_save_label_username),
                modifier = Modifier.testTag("autofill_save_username_input")
            )
            errorMsg?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                OrbitSecondaryButton(
                    text = stringResource(R.string.autofill_never_for_site),
                    onClick = onNeverSave,
                    enabled = !saving,
                    modifier = Modifier.weight(1f)
                )
                OrbitPrimaryButton(
                    text = stringResource(R.string.action_save),
                    icon = Icons.Outlined.Check,
                    enabled = !saving,
                    isLoading = saving,
                    onClick = {
                        saving = true
                        scope.launch {
                            val res = onConfirmSave(title.ifBlank { pending.displayLabel }, username)
                            saving = false
                            errorMsg = res.exceptionOrNull()?.message
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("autofill_save_confirm_button")
                )
            }
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun CredentialPickerList(
    displayLabel: String,
    matchedCredentials: List<Credential>,
    allCredentials: List<Credential>,
    showHttpNotice: Boolean,
    onAllowHttp: () -> Unit,
    onSelect: (Credential) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filteredAll = remember(allCredentials, matchedCredentials, query) {
        val matchedIds = matchedCredentials.mapTo(hashSetOf()) { it.id }
        val q = query.trim().lowercase()
        allCredentials.filter { cred ->
            cred.id !in matchedIds && (
                q.isEmpty() ||
                    cred.title.lowercase().contains(q) ||
                    cred.websiteUrl.lowercase().contains(q) ||
                    cred.username.orEmpty().lowercase().contains(q)
                )
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 560.dp),
        contentPadding = PaddingValues(bottom = OrbitSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
    ) {
        item {
            OrbitFilterField(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.autofill_search_placeholder),
                testTag = "autofill_auth_search_input",
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (showHttpNotice) {
            item {
                OrbitSurfaceCard {
                    Column(
                        modifier = Modifier.padding(OrbitSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                text = stringResource(R.string.autofill_http_blocked_subtitle, displayLabel),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        OrbitSecondaryButton(
                            text = stringResource(R.string.autofill_allow_http_action),
                            onClick = onAllowHttp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        if (matchedCredentials.isNotEmpty()) {
            item {
                OrbitSectionHeader(title = stringResource(R.string.autofill_suggested_for, displayLabel))
            }
            items(matchedCredentials, key = { "match_${it.id}" }) { cred ->
                AutofillPickerRow(credential = cred, onClick = { onSelect(cred) })
            }
        }

        if (filteredAll.isNotEmpty()) {
            item {
                OrbitSectionHeader(title = stringResource(R.string.autofill_all_accounts))
            }
            items(filteredAll, key = { "all_${it.id}" }) { cred ->
                AutofillPickerRow(credential = cred, onClick = { onSelect(cred) })
            }
        }
    }
}

@Composable
private fun AutofillPickerRow(
    credential: Credential,
    onClick: () -> Unit
) {
    OrbitSurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("autofill_auth_pick_${credential.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Key,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = credential.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val secondary = credential.username?.takeIf { it.isNotBlank() }
                    ?: credential.websiteUrl.removePrefix("https://").removePrefix("androidapp://")
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OrbitBadgeChip(text = stringResource(R.string.autofill_fill_chip))
        }
    }
}
