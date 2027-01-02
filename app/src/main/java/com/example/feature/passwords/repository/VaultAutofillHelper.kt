package com.example.feature.passwords.repository

import android.content.Context
import com.example.core.database.dao.PasswordVaultDao
import com.example.core.database.entity.VaultMetadataEntity
import com.example.feature.passwords.autofill.SystemAutofillLookupResult
import com.example.feature.passwords.crypto.BrowserVaultKeyStore
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.crypto.VaultCryptoEngine
import com.example.feature.passwords.crypto.wipe
import com.example.feature.passwords.domain.DomainMatchQuality
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.AutofillMatchCandidate
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.model.VaultSecuritySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Handles in-browser autofill matching, silent/interactive browser credential saving,
 * and Android System Autofill lookup resolution without leaking secrets while locked.
 */
internal class VaultAutofillHelper(
    private val appContext: Context,
    private val dao: PasswordVaultDao,
    private val biometricHelper: VaultBiometricKeystoreHelper,
    private val codec: VaultCredentialCodec,
    private val keyManager: VaultKeyManager,
    private val lockMutex: Mutex,
    private val activeDekProvider: () -> ByteArray?,
    private val lockStateProvider: () -> VaultLockState,
    private val securitySettingsProvider: () -> VaultSecuritySettings,
    private val unlockedCredentialsProvider: () -> List<Credential>,
    private val cachedMetadataProvider: () -> VaultMetadataEntity?,
    private val hasBrowserAccessReady: () -> Boolean,
    private val awaitInitializedLockState: suspend () -> VaultLockState,
    private val onTouchActivityLocked: () -> Unit
) {

    fun matchUnlockedList(pageUrl: String, source: List<Credential>): List<AutofillMatchCandidate> {
        val allowHttp = securitySettingsProvider().allowHttpAutofill
        return source.mapNotNull { cred ->
            val quality = DomainMatcher.match(
                pageUrl = pageUrl,
                storedUrlOrDomain = cred.websiteUrl,
                allowSubdomains = true,
                allowInsecureHttp = allowHttp
            )
            if (quality == DomainMatchQuality.NONE) null
            else AutofillMatchCandidate(cred, quality)
        }.sortedByDescending { it.matchQuality.rank }
    }

    suspend fun findAutofillMatchesForBrowser(pageUrl: String): List<AutofillMatchCandidate> =
        withContext(Dispatchers.IO) {
            lockMutex.withLock {
                if (lockStateProvider() == VaultLockState.UNLOCKED) {
                    return@withContext matchUnlockedList(pageUrl, unlockedCredentialsProvider())
                }
                if (BrowserVaultKeyStore.isRequireAuthForBrowserAutofill(appContext)) {
                    return@withContext emptyList()
                }
                val metadata = dao.getMetadata() ?: return@withContext emptyList()
                val dek = BrowserVaultKeyStore.unsealBrowserDek(appContext, biometricHelper)
                    ?: return@withContext emptyList()
                try {
                    if (!VaultCryptoEngine.verifyDekWithCanary(dek, metadata.verifierBlob)) {
                        return@withContext emptyList()
                    }
                    val decrypted = codec.decryptAllEntities(dek, dao.getAllCredentialsSnapshot())
                    matchUnlockedList(pageUrl, decrypted)
                } finally {
                    dek.wipe()
                }
            }
        }

    suspend fun saveOrUpdateCredentialFromBrowser(
        existingId: String?,
        title: String,
        websiteUrl: String,
        username: String?,
        password: String,
        saveAsNew: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                require(password.isNotEmpty()) { "Password cannot be empty" }
                val activeCopy = activeDekProvider()?.copyOf()
                val dek = activeCopy ?: keyManager.obtainOrInitBrowserDekLocked()
                try {
                    val allowHttp = securitySettingsProvider().allowHttpAutofill
                    val (cleanUrl, normalizedDomain) = codec.normalizeWebsiteAndDomain(websiteUrl)
                    val cleanUsername = username.orEmpty().trim()
                    val allEntities = dao.getAllCredentialsSnapshot()
                    val existingCred = if (saveAsNew) {
                        null
                    } else {
                        val decrypted = codec.decryptAllEntities(dek, allEntities)
                        val pageMatches = decrypted.filter {
                            DomainMatcher.match(
                                pageUrl = cleanUrl,
                                storedUrlOrDomain = it.websiteUrl,
                                allowSubdomains = true,
                                allowInsecureHttp = allowHttp
                            ) != DomainMatchQuality.NONE
                        }
                        existingId?.let { id -> pageMatches.firstOrNull { it.id == id } }
                            ?: run {
                                if (cleanUsername.isNotBlank()) {
                                    pageMatches.firstOrNull {
                                        it.username.orEmpty().trim().equals(cleanUsername, ignoreCase = true)
                                    } ?: pageMatches.firstOrNull {
                                        it.username.isNullOrBlank() && it.password == password
                                    }
                                } else if (pageMatches.size == 1) {
                                    pageMatches.first()
                                } else {
                                    null
                                }
                            }
                    }

                    if (existingCred != null &&
                        existingCred.password == password &&
                        (cleanUsername.isBlank() ||
                            existingCred.username.orEmpty().trim().equals(cleanUsername, ignoreCase = true))
                    ) {
                        return@runCatching existingCred.id
                    }

                    val targetId = if (saveAsNew || existingCred == null) {
                        UUID.randomUUID().toString()
                    } else {
                        existingCred.id
                    }
                    val now = System.currentTimeMillis()
                    val previousEntity = if (!saveAsNew && existingCred != null) {
                        allEntities.firstOrNull { it.id == existingCred.id }
                    } else {
                        null
                    }

                    if (existingCred != null && !saveAsNew) {
                        codec.recordPasswordHistoryIfChanged(
                            dao = dao,
                            dek = dek,
                            credentialId = targetId,
                            previousPassword = existingCred.password,
                            newPassword = password,
                            changedAt = now
                        )
                    }

                    val resolvedUsername = cleanUsername.ifBlank { existingCred?.username.orEmpty() }
                    val resolvedTitle = title.trim().ifBlank { existingCred?.title ?: normalizedDomain }
                    val entity = codec.buildEncryptedCredentialEntity(
                        dek = dek,
                        id = targetId,
                        title = resolvedTitle,
                        cleanUrl = cleanUrl,
                        normalizedDomain = normalizedDomain,
                        username = resolvedUsername,
                        password = password,
                        notes = existingCred?.notes.orEmpty(),
                        folderId = existingCred?.folderId,
                        isFavorite = existingCred?.isFavorite ?: false,
                        createdAt = previousEntity?.createdAt ?: now,
                        updatedAt = now
                    )
                    dao.upsertCredential(entity)
                    if (activeDekProvider() != null) {
                        onTouchActivityLocked()
                    }
                    targetId
                } finally {
                    dek.wipe()
                }
            }
        }
    }

    suspend fun resolveSystemAutofillState(lookupUrls: List<String>): SystemAutofillLookupResult =
        withContext(Dispatchers.IO) {
            awaitInitializedLockState()
            lockMutex.withLock {
                val cleanUrls = lookupUrls.filter { it.isNotBlank() }
                val metadata = dao.getMetadata() ?: cachedMetadataProvider()
                val neverDomains = codec.parseNeverSaveDomains(metadata?.neverSaveDomainsJson.orEmpty())
                val isNeverSave = cleanUrls.any { candidateUrl ->
                    val dom = DomainMatcher.normalizeDomain(candidateUrl)
                    dom.isNotBlank() && dom in neverDomains
                }
                val stateNow = lockStateProvider()
                val requireAuth = BrowserVaultKeyStore.isRequireAuthForBrowserAutofill(appContext)
                if (metadata == null || stateNow == VaultLockState.UNINITIALIZED) {
                    return@withContext SystemAutofillLookupResult(
                        lockState = VaultLockState.UNINITIALIZED,
                        isNeverSave = isNeverSave,
                        requiresAuthConfirmation = false,
                        hasBlockedHttpMatches = false,
                        lockedCandidateCount = 0,
                        unlockedMatches = emptyList(),
                        canSilentlySaveOnSubmit = !isNeverSave && !requireAuth
                    )
                }

                val allowHttp = metadata.allowHttpAutofill
                val canSilentlySave = !isNeverSave && !requireAuth && hasBrowserAccessReady()

                if (stateNow == VaultLockState.UNLOCKED && !requireAuth) {
                    val merged = LinkedHashMap<String, AutofillMatchCandidate>()
                    cleanUrls.forEach { targetUrl ->
                        matchUnlockedList(targetUrl, unlockedCredentialsProvider()).forEach { match ->
                            val prev = merged[match.credential.id]
                            if (prev == null || match.matchQuality.rank > prev.matchQuality.rank) {
                                merged[match.credential.id] = match
                            }
                        }
                    }
                    val sorted = merged.values.sortedByDescending { it.matchQuality.rank }
                    val usable = sorted.filter { it.matchQuality != DomainMatchQuality.BLOCKED_INSECURE_HTTP }
                    val blockedHttp = sorted.any { it.matchQuality == DomainMatchQuality.BLOCKED_INSECURE_HTTP }
                    return@withContext SystemAutofillLookupResult(
                        lockState = VaultLockState.UNLOCKED,
                        isNeverSave = isNeverSave,
                        requiresAuthConfirmation = false,
                        hasBlockedHttpMatches = blockedHttp,
                        lockedCandidateCount = usable.size,
                        unlockedMatches = usable,
                        canSilentlySaveOnSubmit = canSilentlySave
                    )
                }

                // Vault is LOCKED or strict auth is enabled: match ONLY public metadata (normalizedDomain)
                // without unsealing DEK or decrypting plaintext passwords.
                val allMeta = dao.getAllCredentialsSnapshot()
                var blockedHttp = false
                var matchedIds = 0
                allMeta.forEach { entity ->
                    val storedDomain = if (entity.normalizedDomain.contains('.') &&
                        !DomainMatcher.isNativeAppOrigin(entity.normalizedDomain)
                    ) {
                        "https://${entity.normalizedDomain}"
                    } else {
                        entity.normalizedDomain
                    }
                    var bestRank = DomainMatchQuality.NONE
                    for (targetUrl in cleanUrls) {
                        val q = DomainMatcher.match(
                            pageUrl = targetUrl,
                            storedUrlOrDomain = storedDomain,
                            allowSubdomains = true,
                            allowInsecureHttp = allowHttp
                        )
                        if (q.rank > bestRank.rank) bestRank = q
                        if (q == DomainMatchQuality.NONE && DomainMatcher.isNativeAppOrigin(targetUrl)) {
                            val pkg = targetUrl.removePrefix("${DomainMatcher.ANDROID_APP_SCHEME}://")
                            if (entity.normalizedDomain.equals(pkg, ignoreCase = true)) {
                                bestRank = DomainMatchQuality.EXACT_ORIGIN
                            }
                        }
                    }
                    if (bestRank == DomainMatchQuality.BLOCKED_INSECURE_HTTP) {
                        blockedHttp = true
                    } else if (bestRank != DomainMatchQuality.NONE) {
                        matchedIds++
                    }
                }
                SystemAutofillLookupResult(
                    lockState = stateNow,
                    isNeverSave = isNeverSave,
                    requiresAuthConfirmation = true,
                    hasBlockedHttpMatches = blockedHttp,
                    lockedCandidateCount = matchedIds,
                    unlockedMatches = emptyList(),
                    canSilentlySaveOnSubmit = canSilentlySave
                )
            }
        }
}
