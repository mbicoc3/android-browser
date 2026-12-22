package com.example.feature.passwords.autofill

import com.example.core.datastore.BrowserAutofillMode
import com.example.core.webengine.WebEngineSession
import com.example.feature.passwords.domain.DomainMatchQuality
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.AutofillPromptRequest
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.PendingCredentialSaveRequest
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.model.WebFormType
import com.example.feature.passwords.provider.CredentialCoordinator
import com.example.feature.passwords.repository.LocalVaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher

/**
 * Coordinates in-browser WebView autofill suggestions and Save/Update credential prompts
 * without leaking secrets into UI navigation state or auto-submitting forms.
 */
class BrowserPasswordCoordinator(
    private val localVaultRepository: LocalVaultRepository,
    private val coordinator: CredentialCoordinator
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _autofillPrompt = MutableStateFlow<AutofillPromptRequest?>(null)
    val autofillPrompt: StateFlow<AutofillPromptRequest?> = _autofillPrompt.asStateFlow()

    private val _pendingSavePrompt = MutableStateFlow<PendingCredentialSaveRequest?>(null)
    val pendingSavePrompt: StateFlow<PendingCredentialSaveRequest?> = _pendingSavePrompt.asStateFlow()

    @Volatile
    private var queuedSubmission: PendingCredentialSaveRequest? = null
    @Volatile
    private var submissionPrepJob: Job? = null
    @Volatile
    private var spaFallbackJob: Job? = null
    private val submissionLock = Any()
    private val lastObservedUsernames = ConcurrentHashMap<Pair<String, String>, String>()
    private val sessionNeverSaveDomains = ConcurrentHashMap.newKeySet<String>()
    private val incognitoTabIds = ConcurrentHashMap.newKeySet<String>()
    private val focusSuppressUntilMs = ConcurrentHashMap<String, Long>()
    private val dismissedDomainsByTab = ConcurrentHashMap<String, MutableSet<String>>()
    private val externalAutofillCooldownUntilMs = ConcurrentHashMap<String, Long>()

    fun suppressFormFocusTemporarily(tabId: String, durationMs: Long = 4_000L) {
        focusSuppressUntilMs[tabId] = System.currentTimeMillis() + durationMs.coerceAtLeast(500L)
    }

    fun markExternalSystemAutofillApplied(tabId: String, cooldownMs: Long = 25_000L) {
        externalAutofillCooldownUntilMs[tabId] = System.currentTimeMillis() + cooldownMs.coerceAtLeast(1_000L)
    }

    fun onLoginFieldFocused(
        tabId: String,
        pageUrl: String,
        formType: WebFormType,
        hasUsernameField: Boolean,
        hasPasswordField: Boolean,
        isIncognito: Boolean = false,
        systemAutofillEnabled: Boolean = true,
        autofillMode: BrowserAutofillMode = BrowserAutofillMode.SMART,
        externalSystemAutofillActive: Boolean = false
    ) {
        if (isIncognito) {
            incognitoTabIds.add(tabId)
        } else {
            incognitoTabIds.remove(tabId)
        }
        if ((focusSuppressUntilMs[tabId] ?: 0L) > System.currentTimeMillis()) return
        if (autofillMode == BrowserAutofillMode.SYSTEM_ONLY && systemAutofillEnabled) {
            if (_autofillPrompt.value?.tabId == tabId) {
                _autofillPrompt.value = null
            }
            return
        }
        val originInfo = DomainMatcher.parseOrigin(pageUrl) ?: return
        val normalizedHost = DomainMatcher.normalizeHost(pageUrl)
        if (normalizedHost.isNotBlank() && dismissedDomainsByTab[tabId]?.contains(normalizedHost) == true) {
            return
        }
        val isPasswordCreationOrChange = formType != WebFormType.LOGIN && hasPasswordField
        scope.launch {
            val lockState = localVaultRepository.lockState.value
            if (lockState == VaultLockState.UNINITIALIZED) {
                if (shouldPresentOrbitPrompt(
                        autofillMode = autofillMode,
                        systemAutofillEnabled = systemAutofillEnabled,
                        externalSystemAutofillActive = externalSystemAutofillActive,
                        hasUsableMatches = false,
                        hasBlockedHttp = false,
                        vaultLockedWithMatches = false,
                        isPasswordCreationOrChange = isPasswordCreationOrChange
                    )
                ) {
                    _autofillPrompt.value = AutofillPromptRequest(
                        tabId = tabId,
                        pageUrl = pageUrl,
                        host = originInfo.host,
                        formType = formType,
                        hasUsernameField = hasUsernameField,
                        hasPasswordField = hasPasswordField,
                        hasBlockedHttpMatches = false,
                        vaultLockedWithMatches = false,
                        matches = emptyList(),
                        isIncognito = isIncognito
                    )
                }
                return@launch
            }

            if (lockState == VaultLockState.LOCKED || lockState == VaultLockState.LOADING) {
                val canSilentAutofill = !localVaultRepository.isBrowserAutofillAuthRequired() &&
                    localVaultRepository.hasBrowserAccessReady()
                if (canSilentAutofill) {
                    val allMatches = localVaultRepository.findAutofillMatchesForBrowser(pageUrl)
                    val usableMatches = allMatches.filter {
                        it.matchQuality != DomainMatchQuality.BLOCKED_INSECURE_HTTP
                    }
                    val blockedHttp = allMatches.any {
                        it.matchQuality == DomainMatchQuality.BLOCKED_INSECURE_HTTP
                    }
                    if (shouldPresentOrbitPrompt(
                            autofillMode = autofillMode,
                            systemAutofillEnabled = systemAutofillEnabled,
                            externalSystemAutofillActive = externalSystemAutofillActive,
                            hasUsableMatches = usableMatches.isNotEmpty(),
                            hasBlockedHttp = blockedHttp,
                            vaultLockedWithMatches = false,
                            isPasswordCreationOrChange = isPasswordCreationOrChange
                        )
                    ) {
                        _autofillPrompt.value = AutofillPromptRequest(
                            tabId = tabId,
                            pageUrl = pageUrl,
                            host = originInfo.host,
                            formType = formType,
                            hasUsernameField = hasUsernameField,
                            hasPasswordField = hasPasswordField,
                            hasBlockedHttpMatches = blockedHttp,
                            vaultLockedWithMatches = false,
                            matches = usableMatches,
                            isIncognito = isIncognito
                        )
                    }
                    return@launch
                }

                val hasLocked = localVaultRepository.hasLockedCredentialsForUrl(pageUrl)
                if (shouldPresentOrbitPrompt(
                        autofillMode = autofillMode,
                        systemAutofillEnabled = systemAutofillEnabled,
                        externalSystemAutofillActive = externalSystemAutofillActive,
                        hasUsableMatches = false,
                        hasBlockedHttp = false,
                        vaultLockedWithMatches = hasLocked,
                        isPasswordCreationOrChange = isPasswordCreationOrChange
                    )
                ) {
                    _autofillPrompt.value = AutofillPromptRequest(
                        tabId = tabId,
                        pageUrl = pageUrl,
                        host = originInfo.host,
                        formType = formType,
                        hasUsernameField = hasUsernameField,
                        hasPasswordField = hasPasswordField,
                        hasBlockedHttpMatches = false,
                        vaultLockedWithMatches = hasLocked,
                        matches = emptyList(),
                        isIncognito = isIncognito
                    )
                }
                return@launch
            }

            val allMatches = coordinator.findMatchesForPage(pageUrl)
            val usableMatches = allMatches.filter {
                it.matchQuality != DomainMatchQuality.BLOCKED_INSECURE_HTTP
            }
            val blockedHttp = allMatches.any {
                it.matchQuality == DomainMatchQuality.BLOCKED_INSECURE_HTTP
            }

            if (shouldPresentOrbitPrompt(
                    autofillMode = autofillMode,
                    systemAutofillEnabled = systemAutofillEnabled,
                    externalSystemAutofillActive = externalSystemAutofillActive,
                    hasUsableMatches = usableMatches.isNotEmpty(),
                    hasBlockedHttp = blockedHttp,
                    vaultLockedWithMatches = false,
                    isPasswordCreationOrChange = isPasswordCreationOrChange
                )
            ) {
                _autofillPrompt.value = AutofillPromptRequest(
                    tabId = tabId,
                    pageUrl = pageUrl,
                    host = originInfo.host,
                    formType = formType,
                    hasUsernameField = hasUsernameField,
                    hasPasswordField = hasPasswordField,
                    hasBlockedHttpMatches = blockedHttp,
                    vaultLockedWithMatches = false,
                    matches = usableMatches,
                    isIncognito = isIncognito
                )
            }
        }
    }

    fun onUsernameEntered(
        tabId: String,
        pageUrl: String,
        username: String,
        isIncognito: Boolean = false
    ) {
        if (isIncognito || tabId in incognitoTabIds) return
        val clean = username.trim()
        val domain = DomainMatcher.normalizeDomain(pageUrl)
        if (clean.isBlank() || domain.isBlank()) return
        scope.launch {
            lastObservedUsernames[tabId to domain] = clean
        }
    }

    fun refreshAutofillAfterUnlock() {
        val current = _autofillPrompt.value ?: return
        val hostKey = DomainMatcher.normalizeHost(current.pageUrl)
        if (hostKey.isNotBlank()) {
            dismissedDomainsByTab[current.tabId]?.remove(hostKey)
        }
        onLoginFieldFocused(
            tabId = current.tabId,
            pageUrl = current.pageUrl,
            formType = current.formType,
            hasUsernameField = current.hasUsernameField,
            hasPasswordField = current.hasPasswordField,
            isIncognito = current.isIncognito
        )
    }

    suspend fun unlockWithMasterPassword(password: CharArray): Result<Unit> {
        val res = localVaultRepository.unlockWithMasterPassword(password)
        if (res.isSuccess) refreshAutofillAfterUnlock()
        return res
    }

    suspend fun unlockWithBiometricCipher(cipher: Cipher): Result<Unit> {
        val res = localVaultRepository.unlockWithBiometricCipher(cipher)
        if (res.isSuccess) refreshAutofillAfterUnlock()
        return res
    }

    suspend fun unlockWithDeviceGate(): Result<Unit> {
        val res = localVaultRepository.unlockWithDeviceGate()
        if (res.isSuccess) refreshAutofillAfterUnlock()
        return res
    }

    fun fillSelectedCredential(session: WebEngineSession?, credential: Credential) {
        val prompt = _autofillPrompt.value ?: return
        val isPrivate = prompt.isIncognito || prompt.tabId in incognitoTabIds
        val domain = DomainMatcher.normalizeDomain(prompt.pageUrl)
        val user = credential.username.orEmpty().trim()
        if (!isPrivate && domain.isNotBlank() && user.isNotBlank()) {
            lastObservedUsernames[prompt.tabId to domain] = user
        }
        if (session != null) {
            WebFormInspector.fillCredentials(
                session = session,
                expectedPageUrl = prompt.pageUrl,
                username = user,
                password = credential.password,
                isIncognito = isPrivate
            )
        }
        localVaultRepository.notifyUserActivity()
        _autofillPrompt.value = null
    }

    fun fillGeneratedPassword(session: WebEngineSession?, generatedPassword: String) {
        val prompt = _autofillPrompt.value ?: return
        if (session != null) {
            WebFormInspector.fillGeneratedPassword(
                session = session,
                expectedPageUrl = prompt.pageUrl,
                generatedPassword = generatedPassword
            )
        }
        _autofillPrompt.value = null
    }

    fun quickAddAndFillFromAutofill(
        session: WebEngineSession?,
        title: String,
        username: String,
        password: String
    ) {
        val prompt = _autofillPrompt.value ?: return
        if (password.isBlank()) return
        val isPrivate = prompt.isIncognito || prompt.tabId in incognitoTabIds
        val cleanUser = username.trim()
        val domain = DomainMatcher.normalizeDomain(prompt.pageUrl).ifBlank { prompt.host }
        if (!isPrivate && domain.isNotBlank() && cleanUser.isNotBlank()) {
            lastObservedUsernames[prompt.tabId to domain] = cleanUser
        }
        if (session != null) {
            WebFormInspector.fillCredentials(
                session = session,
                expectedPageUrl = prompt.pageUrl,
                username = cleanUser,
                password = password,
                isIncognito = isPrivate
            )
        }
        _autofillPrompt.value = null
        if (isPrivate) return
        scope.launch {
            localVaultRepository.saveOrUpdateCredentialFromBrowser(
                existingId = null,
                title = title.trim().ifBlank { prompt.host },
                websiteUrl = prompt.pageUrl,
                username = cleanUser,
                password = password,
                saveAsNew = false
            )
        }
    }

    fun allowHttpOnceAndRefresh() {
        val current = _autofillPrompt.value ?: return
        if (current.isIncognito || current.tabId in incognitoTabIds) return
        scope.launch {
            localVaultRepository.updateSecurityPolicies(allowHttpAutofill = true)
            refreshAutofillAfterUnlock()
        }
    }

    fun onCredentialFormSubmitted(
        tabId: String,
        pageUrl: String,
        formType: WebFormType,
        username: String,
        password: String,
        isIncognito: Boolean = false,
        systemAutofillEnabled: Boolean = true,
        autofillMode: BrowserAutofillMode = BrowserAutofillMode.SMART
    ) {
        if (isIncognito || tabId in incognitoTabIds) return
        if (autofillMode == BrowserAutofillMode.SYSTEM_ONLY && systemAutofillEnabled) return
        if ((externalAutofillCooldownUntilMs[tabId] ?: 0L) > System.currentTimeMillis()) return
        if (password.isBlank()) return
        val domain = DomainMatcher.normalizeDomain(pageUrl)
        if (domain.isBlank()) return

        synchronized(submissionLock) {
            submissionPrepJob?.cancel()
            submissionPrepJob = scope.launch {
                if (localVaultRepository.isNeverSaveDomain(pageUrl) || domain in sessionNeverSaveDomains) {
                    return@launch
                }
                val effectiveUsername = username.trim().ifBlank {
                    lastObservedUsernames[tabId to domain].orEmpty()
                }
                if (effectiveUsername.isNotBlank()) {
                    lastObservedUsernames[tabId to domain] = effectiveUsername
                }

                val matchingAccount = findExistingAccountForBrowser(pageUrl, effectiveUsername, password)

                if (matchingAccount != null &&
                    matchingAccount.password == password &&
                    (effectiveUsername.isBlank() ||
                        matchingAccount.username.orEmpty().trim().equals(effectiveUsername, ignoreCase = true))
                ) {
                    return@launch
                }

                val resolvedUsername = effectiveUsername.ifBlank {
                    matchingAccount?.username.orEmpty()
                }
                val candidate = PendingCredentialSaveRequest(
                    tabId = tabId,
                    pageUrl = pageUrl,
                    domain = domain,
                    username = resolvedUsername,
                    password = password,
                    formType = formType,
                    existingCredentialId = matchingAccount?.id,
                    existingTitle = matchingAccount?.title
                )
                queuedSubmission = candidate
                _autofillPrompt.value = null

                spaFallbackJob?.cancel()
                spaFallbackJob = scope.launch {
                    delay(1_200)
                    promoteQueuedSubmissionIfValid(tabId, currentUrl = null)
                }
            }
        }
    }

    fun onPageNavigated(tabId: String, newUrl: String) {
        scope.launch {
            submissionPrepJob?.join()
            if (_autofillPrompt.value?.tabId == tabId && _autofillPrompt.value?.pageUrl != newUrl) {
                _autofillPrompt.value = null
            }
            val newHost = DomainMatcher.normalizeHost(newUrl)
            dismissedDomainsByTab[tabId]?.let { dismissed ->
                if (newHost.isBlank()) {
                    dismissed.clear()
                } else {
                    dismissed.retainAll(setOf(newHost))
                }
            }
            promoteQueuedSubmissionIfValid(tabId, currentUrl = newUrl)
        }
    }

    private suspend fun promoteQueuedSubmissionIfValid(tabId: String, currentUrl: String?) {
        val pending = queuedSubmission ?: return
        if (pending.tabId != tabId) return
        if (currentUrl != null && DomainMatcher.normalizeDomain(currentUrl) != pending.domain) {
            return
        }

        val resolved = if (pending.existingCredentialId == null) {
            val matched = findExistingAccountForBrowser(pending.pageUrl, pending.username, pending.password)
            if (matched != null &&
                matched.password == pending.password &&
                (pending.username.isBlank() ||
                    matched.username.orEmpty().trim().equals(pending.username, ignoreCase = true))
            ) {
                spaFallbackJob?.cancel()
                queuedSubmission = null
                return
            }
            pending.copy(
                username = pending.username.ifBlank { matched?.username.orEmpty() },
                existingCredentialId = matched?.id,
                existingTitle = matched?.title
            )
        } else {
            pending
        }

        spaFallbackJob?.cancel()
        queuedSubmission = null
        _pendingSavePrompt.value = resolved
    }

    fun confirmSave(
        title: String,
        saveAsNew: Boolean,
        editedUsername: String? = null,
        editedPassword: String? = null
    ) {
        val pending = _pendingSavePrompt.value ?: return
        val finalPassword = editedPassword ?: pending.password
        if (finalPassword.isBlank()) return
        val requestedUsername = (editedUsername ?: pending.username).trim()
        _pendingSavePrompt.value = null
        lastObservedUsernames.remove(pending.tabId to pending.domain)

        scope.launch {
            localVaultRepository.saveOrUpdateCredentialFromBrowser(
                existingId = if (saveAsNew) null else pending.existingCredentialId,
                title = title.trim().ifBlank { pending.existingTitle ?: pending.domain },
                websiteUrl = pending.pageUrl,
                username = requestedUsername,
                password = finalPassword,
                saveAsNew = saveAsNew
            )
        }
    }

    fun neverSaveForPendingSite() {
        val pending = _pendingSavePrompt.value ?: return
        _pendingSavePrompt.value = null
        sessionNeverSaveDomains.add(pending.domain)
        lastObservedUsernames.remove(pending.tabId to pending.domain)
        scope.launch {
            localVaultRepository.addNeverSaveDomain(pending.pageUrl)
        }
    }

    fun dismissAutofillPrompt() {
        val current = _autofillPrompt.value
        if (current != null) {
            val hostKey = DomainMatcher.normalizeHost(current.pageUrl)
            if (hostKey.isNotBlank()) {
                dismissedDomainsByTab.getOrPut(current.tabId) {
                    ConcurrentHashMap.newKeySet()
                }.add(hostKey)
            }
            suppressFormFocusTemporarily(current.tabId, durationMs = 4_000L)
        }
        _autofillPrompt.value = null
    }

    fun dismissSavePrompt() {
        _pendingSavePrompt.value = null
        queuedSubmission = null
    }

    fun clearTabState(tabId: String) {
        incognitoTabIds.remove(tabId)
        focusSuppressUntilMs.remove(tabId)
        dismissedDomainsByTab.remove(tabId)
        externalAutofillCooldownUntilMs.remove(tabId)
        if (_autofillPrompt.value?.tabId == tabId) _autofillPrompt.value = null
        if (_pendingSavePrompt.value?.tabId == tabId) _pendingSavePrompt.value = null
        if (queuedSubmission?.tabId == tabId) queuedSubmission = null
        lastObservedUsernames.keys.removeAll { it.first == tabId }
    }

    private suspend fun findExistingAccountForBrowser(
        pageUrl: String,
        username: String,
        password: String
    ): Credential? {
        val rawMatches = when {
            localVaultRepository.lockState.value == VaultLockState.UNLOCKED ->
                coordinator.findMatchesForPage(pageUrl)
            localVaultRepository.hasBrowserAccessReady() ->
                localVaultRepository.findAutofillMatchesForBrowser(pageUrl)
            else -> emptyList()
        }
        val unlockedMatches = rawMatches
            .filter { it.matchQuality != DomainMatchQuality.BLOCKED_INSECURE_HTTP }
            .map { it.credential }
        if (unlockedMatches.isEmpty()) return null

        val cleanUser = username.trim()
        if (cleanUser.isNotBlank()) {
            unlockedMatches.firstOrNull {
                it.username.orEmpty().trim().equals(cleanUser, ignoreCase = true)
            }?.let { return it }
            unlockedMatches.firstOrNull {
                it.username.isNullOrBlank() && it.password == password
            }?.let { return it }
            return null
        }
        return if (unlockedMatches.size == 1) unlockedMatches.first() else null
    }

    internal companion object {
        internal fun shouldPresentOrbitPrompt(
            autofillMode: BrowserAutofillMode,
            systemAutofillEnabled: Boolean,
            externalSystemAutofillActive: Boolean,
            hasUsableMatches: Boolean,
            hasBlockedHttp: Boolean,
            vaultLockedWithMatches: Boolean,
            isPasswordCreationOrChange: Boolean
        ): Boolean {
            if (autofillMode == BrowserAutofillMode.SYSTEM_ONLY && systemAutofillEnabled) {
                return false
            }
            if (autofillMode == BrowserAutofillMode.SMART &&
                systemAutofillEnabled &&
                externalSystemAutofillActive
            ) {
                // Only interrupt focus with Orbit's sheet when Orbit Vault actually has entries for this domain.
                return hasUsableMatches || hasBlockedHttp || vaultLockedWithMatches
            }
            return hasUsableMatches || hasBlockedHttp || vaultLockedWithMatches || isPasswordCreationOrChange
        }
    }
}
