package com.example.feature.passwords.repository

import android.content.Context
import com.example.core.database.dao.PasswordVaultDao
import com.example.core.database.entity.CredentialFolderEntity
import com.example.core.database.entity.VaultMetadataEntity
import com.example.feature.passwords.autofill.SystemAutofillLookupResult
import com.example.feature.passwords.crypto.BrowserVaultKeyStore
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.crypto.wipe
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.AutofillMatchCandidate
import com.example.feature.passwords.model.BackupRecord
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.CredentialFolder
import com.example.feature.passwords.model.CredentialListItem
import com.example.feature.passwords.model.DecryptedPasswordHistoryItem
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.model.VaultSecuritySettings
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.crypto.Cipher

/**
 * Offline-first, encrypted Local Vault repository owning:
 *  - Master password setup, Argon2id KDF + DEK envelope management, and lock/unlock lifecycle.
 *  - In-memory DEK caching while unlocked + inactivity timeout & app-background lock.
 *  - Encrypted CRUD, folder management, password history, portable backup/restore, and CSV I/O.
 */
class LocalVaultRepository(
    private val appContext: Context,
    private val dao: PasswordVaultDao,
    private val biometricHelper: VaultBiometricKeystoreHelper
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ ->
        if (_lockState.value == VaultLockState.LOADING) {
            _lockState.value = if (cachedMetadata == null) VaultLockState.UNINITIALIZED else VaultLockState.LOCKED
        }
    }
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val lockMutex = Mutex()

    @Volatile
    private var activeDek: ByteArray? = null

    @Volatile
    private var cachedUnlockedCredentials: List<Credential> = emptyList()

    @Volatile
    private var cachedMetadata: VaultMetadataEntity? = null

    private val _lockState = MutableStateFlow(VaultLockState.LOADING)
    val lockState: StateFlow<VaultLockState> = _lockState.asStateFlow()

    private val _unlockedCredentials = MutableStateFlow<List<Credential>>(emptyList())
    val unlockedCredentials: StateFlow<List<Credential>> = _unlockedCredentials.asStateFlow()

    private val _securitySettings = MutableStateFlow(VaultSecuritySettings())
    val securitySettings: StateFlow<VaultSecuritySettings> = _securitySettings.asStateFlow()

    private var inactivityTimerJob: Job? = null

    private val codec = VaultCredentialCodec()

    private val keyManager = VaultKeyManager(
        appContext = appContext,
        dao = dao,
        biometricHelper = biometricHelper,
        lockMutex = lockMutex,
        activeDekProvider = { activeDek },
        cachedMetadataProvider = { cachedMetadata },
        onMetadataUpdated = { cachedMetadata = it },
        onEmptyVaultActivated = ::activateEmptyVaultLocked,
        onSessionActivated = ::activateSessionWithDek,
        onLockStateChanged = { _lockState.value = it }
    )

    private val autofillHelper = VaultAutofillHelper(
        appContext = appContext,
        dao = dao,
        biometricHelper = biometricHelper,
        codec = codec,
        keyManager = keyManager,
        lockMutex = lockMutex,
        activeDekProvider = { activeDek },
        lockStateProvider = { _lockState.value },
        securitySettingsProvider = { _securitySettings.value },
        unlockedCredentialsProvider = { cachedUnlockedCredentials },
        cachedMetadataProvider = { cachedMetadata },
        hasBrowserAccessReady = ::hasBrowserAccessReady,
        awaitInitializedLockState = { awaitInitializedLockState() },
        onTouchActivityLocked = ::touchActivityLocked
    )

    private val transferHelper = VaultTransferHelper(
        dao = dao,
        lockStateProvider = { _lockState.value },
        unlockedCredentialsProvider = { cachedUnlockedCredentials },
        onSaveCredential = { title, websiteUrl, username, password, notes, folderId, isFavorite ->
            saveOrUpdateCredential(
                existingId = null,
                title = title,
                websiteUrl = websiteUrl,
                username = username,
                password = password,
                notes = notes,
                folderId = folderId,
                isFavorite = isFavorite
            )
        }
    )

    init {
        repoScope.launch {
            combine(dao.observeMetadata(), dao.observeAllCredentials()) { metadata, entities ->
                metadata to entities
            }.catch {
                lockMutex.withLock {
                    clearSessionSecretsLocked()
                    _lockState.value = if (cachedMetadata == null) {
                        VaultLockState.UNINITIALIZED
                    } else {
                        VaultLockState.LOCKED
                    }
                }
            }.collectLatest { (metadata, entities) ->
                lockMutex.withLock {
                    cachedMetadata = metadata
                    val biometricAvailable = runCatching {
                        biometricHelper.isBiometricHardwareAvailable(appContext)
                    }.getOrDefault(false)
                    val requireAutofillAuth = BrowserVaultKeyStore.isRequireAuthForBrowserAutofill(appContext)
                    val autoNoMaster = BrowserVaultKeyStore.isAutoVaultWithoutMaster(appContext)
                    if (metadata == null) {
                        clearSessionSecretsLocked()
                        _lockState.value = VaultLockState.UNINITIALIZED
                        _securitySettings.value = VaultSecuritySettings(
                            biometricAvailable = biometricAvailable,
                            requireAuthForBrowserAutofill = requireAutofillAuth,
                            autoVaultWithoutMaster = false
                        )
                    } else {
                        _securitySettings.value = VaultSecuritySettings(
                            biometricEnabled = metadata.biometricEnabled &&
                                metadata.keystoreWrappedDek != null &&
                                metadata.keystoreDekNonce != null,
                            biometricAvailable = biometricAvailable,
                            autoLockTimeoutMs = metadata.autoLockTimeoutMs,
                            lockOnBackground = metadata.lockOnBackground,
                            clipboardClearSeconds = metadata.clipboardClearSeconds,
                            allowHttpAutofill = metadata.allowHttpAutofill,
                            requireAuthForBrowserAutofill = requireAutofillAuth,
                            autoVaultWithoutMaster = autoNoMaster,
                            neverSaveDomains = codec.parseNeverSaveDomains(metadata.neverSaveDomainsJson)
                        )
                        val dek = activeDek
                        if (dek != null) {
                            val decrypted = codec.decryptAllEntities(dek, entities)
                            cachedUnlockedCredentials = decrypted
                            _unlockedCredentials.value = decrypted
                            _lockState.value = VaultLockState.UNLOCKED
                        } else {
                            _lockState.value = VaultLockState.LOCKED
                        }
                    }
                }
            }
        }
    }

    suspend fun closeAndJoin() {
        inactivityTimerJob?.cancel()
        inactivityTimerJob = null
        repoScope.coroutineContext[Job]?.cancelAndJoin()
    }

    fun observeCredentialSummaries(): Flow<List<CredentialListItem>> =
        dao.observeAllCredentials().map { list ->
            list.map {
                CredentialListItem(
                    id = it.id,
                    title = it.title,
                    normalizedDomain = it.normalizedDomain,
                    usernameHint = it.usernameHint,
                    folderId = it.folderId,
                    isFavorite = it.isFavorite,
                    updatedAt = it.updatedAt
                )
            }
        }

    fun observeFolders(): Flow<List<CredentialFolder>> =
        dao.observeFolders().map { list ->
            list.map { CredentialFolder(id = it.id, name = it.name, createdAt = it.createdAt) }
        }

    fun observeBackupHistory(): Flow<List<BackupRecord>> =
        dao.observeBackupHistory().map { list ->
            list.map {
                BackupRecord(
                    id = it.id,
                    fileName = it.fileName,
                    credentialCount = it.credentialCount,
                    backupVersion = it.backupVersion,
                    createdAt = it.createdAt
                )
            }
        }

    // Initialization, Auth & Key Management
    suspend fun createVault(masterPassword: CharArray): Result<Unit> =
        keyManager.createVault(masterPassword)

    suspend fun createVaultWithDeviceAuth(cipher: Cipher?): Result<Unit> =
        keyManager.createVaultWithDeviceAuth(cipher)

    suspend fun unlockWithMasterPassword(masterPassword: CharArray): Result<Unit> =
        keyManager.unlockWithMasterPassword(masterPassword)

    fun prepareBiometricUnlockCipher(): Cipher? =
        keyManager.prepareBiometricUnlockCipher()

    suspend fun unlockWithBiometricCipher(cipher: Cipher): Result<Unit> =
        keyManager.unlockWithBiometricCipher(cipher)

    suspend fun unlockWithDeviceGate(): Result<Unit> =
        keyManager.unlockWithDeviceGate()

    suspend fun enableBiometricWithCipher(cipher: Cipher): Result<Unit> =
        keyManager.enableBiometricWithCipher(cipher)

    suspend fun enableDeviceGateBiometric(): Result<Unit> =
        keyManager.enableDeviceGateBiometric()

    suspend fun disableBiometricUnlock() =
        keyManager.disableBiometricUnlock()

    suspend fun changeMasterPassword(currentPassword: CharArray, newPassword: CharArray): Result<Unit> =
        keyManager.changeMasterPassword(currentPassword, newPassword)

    suspend fun setMasterPasswordFromSession(newPassword: CharArray): Result<Unit> =
        keyManager.setMasterPasswordFromSession(newPassword)

    suspend fun unlockAutoVaultIfNoDeviceLock(): Result<Unit> =
        keyManager.unlockAutoVaultIfNoDeviceLock()

    suspend fun lock() {
        lockMutex.withLock {
            clearSessionSecretsLocked()
            if (dao.getMetadata() != null) {
                _lockState.value = VaultLockState.LOCKED
            }
        }
    }

    fun onAppBackgrounded() {
        if (_securitySettings.value.lockOnBackground && _lockState.value == VaultLockState.UNLOCKED) {
            repoScope.launch { lock() }
        }
    }

    fun notifyUserActivity() {
        if (_lockState.value == VaultLockState.UNLOCKED) {
            touchActivityLocked()
        }
    }

    suspend fun resetVaultCompletely() = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            clearSessionSecretsLocked()
            biometricHelper.deleteKey()
            BrowserVaultKeyStore.clearAll(appContext, biometricHelper)
            dao.wipeAllVaultData()
            _lockState.value = VaultLockState.UNINITIALIZED
        }
    }

    // Encrypted CRUD, History & Folders
    suspend fun saveOrUpdateCredential(
        existingId: String?,
        title: String,
        websiteUrl: String,
        username: String?,
        password: String,
        notes: String?,
        folderId: String?,
        isFavorite: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                val dek = activeDek ?: error("Vault is locked")
                require(password.isNotEmpty()) { "Password cannot be empty" }
                val (cleanUrl, normalizedDomain) = codec.normalizeWebsiteAndDomain(websiteUrl)
                val id = existingId ?: UUID.randomUUID().toString()
                val now = System.currentTimeMillis()

                val previousEntity = if (existingId != null) dao.getCredentialById(existingId) else null
                if (previousEntity != null) {
                    val prevDecrypted = codec.decryptEntity(dek, previousEntity)
                    if (prevDecrypted != null) {
                        codec.recordPasswordHistoryIfChanged(
                            dao = dao,
                            dek = dek,
                            credentialId = id,
                            previousPassword = prevDecrypted.password,
                            newPassword = password,
                            changedAt = now
                        )
                    }
                }

                val entity = codec.buildEncryptedCredentialEntity(
                    dek = dek,
                    id = id,
                    title = title,
                    cleanUrl = cleanUrl,
                    normalizedDomain = normalizedDomain,
                    username = username,
                    password = password,
                    notes = notes,
                    folderId = folderId,
                    isFavorite = isFavorite,
                    createdAt = previousEntity?.createdAt ?: now,
                    updatedAt = now
                )
                dao.upsertCredential(entity)
                touchActivityLocked()
                id
            }
        }
    }

    suspend fun toggleFavorite(id: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(id, favorite, System.currentTimeMillis())
        notifyUserActivity()
    }

    suspend fun deleteCredential(id: String) = withContext(Dispatchers.IO) {
        dao.deleteCredentialById(id)
        notifyUserActivity()
    }

    suspend fun getPasswordHistory(credentialId: String): List<DecryptedPasswordHistoryItem> =
        withContext(Dispatchers.IO) {
            val dek = activeDek ?: return@withContext emptyList()
            codec.decryptPasswordHistory(dek, dao.getPasswordHistorySnapshot(credentialId))
        }

    suspend fun createFolder(name: String) = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.isBlank()) return@withContext
        dao.upsertFolder(
            CredentialFolderEntity(
                id = UUID.randomUUID().toString(),
                name = clean,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteFolder(folderId: String) = withContext(Dispatchers.IO) {
        dao.deleteFolderSafely(folderId)
    }

    // Policies & Never-Save Domains
    suspend fun updateSecurityPolicies(
        autoLockTimeoutMs: Long? = null,
        lockOnBackground: Boolean? = null,
        clipboardClearSeconds: Int? = null,
        allowHttpAutofill: Boolean? = null
    ) = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            val metadata = dao.getMetadata() ?: return@withLock
            val updatedMeta = metadata.copy(
                autoLockTimeoutMs = autoLockTimeoutMs ?: metadata.autoLockTimeoutMs,
                lockOnBackground = lockOnBackground ?: metadata.lockOnBackground,
                clipboardClearSeconds = clipboardClearSeconds ?: metadata.clipboardClearSeconds,
                allowHttpAutofill = allowHttpAutofill ?: metadata.allowHttpAutofill,
                updatedAt = System.currentTimeMillis()
            )
            dao.upsertMetadata(updatedMeta)
            cachedMetadata = updatedMeta
            _securitySettings.value = _securitySettings.value.copy(
                autoLockTimeoutMs = updatedMeta.autoLockTimeoutMs,
                lockOnBackground = updatedMeta.lockOnBackground,
                clipboardClearSeconds = updatedMeta.clipboardClearSeconds,
                allowHttpAutofill = updatedMeta.allowHttpAutofill
            )
            touchActivityLocked()
        }
    }

    suspend fun addNeverSaveDomain(rawUrlOrDomain: String) = withContext(Dispatchers.IO) {
        val domain = DomainMatcher.normalizeDomain(rawUrlOrDomain)
        if (domain.isBlank()) return@withContext
        lockMutex.withLock {
            val metadata = dao.getMetadata() ?: return@withLock
            val updated = (codec.parseNeverSaveDomains(metadata.neverSaveDomainsJson) + domain).distinct().sorted()
            val updatedMeta = metadata.copy(
                neverSaveDomainsJson = codec.encodeNeverSaveDomains(updated),
                updatedAt = System.currentTimeMillis()
            )
            dao.upsertMetadata(updatedMeta)
            cachedMetadata = updatedMeta
            _securitySettings.value = _securitySettings.value.copy(neverSaveDomains = updated)
        }
    }

    suspend fun removeNeverSaveDomain(domain: String) = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            val metadata = dao.getMetadata() ?: return@withLock
            val updated = codec.parseNeverSaveDomains(metadata.neverSaveDomainsJson).filterNot { it == domain }
            val updatedMeta = metadata.copy(
                neverSaveDomainsJson = codec.encodeNeverSaveDomains(updated),
                updatedAt = System.currentTimeMillis()
            )
            dao.upsertMetadata(updatedMeta)
            cachedMetadata = updatedMeta
            _securitySettings.value = _securitySettings.value.copy(neverSaveDomains = updated)
        }
    }

    fun isNeverSaveDomain(url: String): Boolean {
        val domain = DomainMatcher.normalizeDomain(url)
        if (domain.isBlank()) return false
        return domain in _securitySettings.value.neverSaveDomains
    }

    suspend fun hasLockedCredentialsForUrl(pageUrl: String): Boolean = withContext(Dispatchers.IO) {
        val domain = DomainMatcher.normalizeDomain(pageUrl)
        if (domain.isBlank()) return@withContext false
        dao.countCredentialsForDomain(domain) > 0
    }

    fun hasBrowserAccessReady(): Boolean =
        activeDek != null || BrowserVaultKeyStore.hasSealedBrowserDek(appContext)

    fun isBrowserAutofillAuthRequired(): Boolean =
        BrowserVaultKeyStore.isRequireAuthForBrowserAutofill(appContext)

    fun setRequireAuthForBrowserAutofill(required: Boolean) {
        BrowserVaultKeyStore.setRequireAuthForBrowserAutofill(appContext, required)
        _securitySettings.value = _securitySettings.value.copy(
            requireAuthForBrowserAutofill = required
        )
    }

    // Browser & System Autofill
    suspend fun findAutofillMatchesForBrowser(pageUrl: String): List<AutofillMatchCandidate> =
        autofillHelper.findAutofillMatchesForBrowser(pageUrl)

    suspend fun saveOrUpdateCredentialFromBrowser(
        existingId: String?,
        title: String,
        websiteUrl: String,
        username: String?,
        password: String,
        saveAsNew: Boolean
    ): Result<String> = autofillHelper.saveOrUpdateCredentialFromBrowser(
        existingId = existingId,
        title = title,
        websiteUrl = websiteUrl,
        username = username,
        password = password,
        saveAsNew = saveAsNew
    )

    fun findAutofillMatches(pageUrl: String): List<AutofillMatchCandidate> {
        if (_lockState.value != VaultLockState.UNLOCKED) return emptyList()
        return autofillHelper.matchUnlockedList(pageUrl, cachedUnlockedCredentials)
    }

    suspend fun awaitInitializedLockState(timeoutMs: Long = 2_000L): VaultLockState {
        if (_lockState.value != VaultLockState.LOADING) return _lockState.value
        return withTimeoutOrNull(timeoutMs) {
            _lockState.first { it != VaultLockState.LOADING }
        } ?: _lockState.value
    }

    suspend fun resolveSystemAutofillState(lookupUrls: List<String>): SystemAutofillLookupResult =
        autofillHelper.resolveSystemAutofillState(lookupUrls)

    // Backups & CSV
    suspend fun exportEncryptedBackup(passphrase: CharArray, fileName: String): Result<String> =
        transferHelper.exportEncryptedBackup(passphrase, fileName)

    suspend fun restoreEncryptedBackup(passphrase: CharArray, backupContent: String): Result<Int> =
        transferHelper.restoreEncryptedBackup(passphrase, backupContent)

    suspend fun importCsv(csvText: String): Result<Pair<Int, Int>> =
        transferHelper.importCsv(csvText)

    fun exportPlaintextCsv(): Result<String> =
        transferHelper.exportPlaintextCsv()

    private fun activateEmptyVaultLocked(dek: ByteArray, metadata: VaultMetadataEntity) {
        activeDek?.wipe()
        activeDek = dek
        cachedMetadata = metadata
        cachedUnlockedCredentials = emptyList()
        _unlockedCredentials.value = emptyList()
        _lockState.value = VaultLockState.UNLOCKED
        touchActivityLocked()
    }

    private suspend fun activateSessionWithDek(dek: ByteArray) {
        activeDek?.wipe()
        activeDek = dek
        BrowserVaultKeyStore.sealBrowserDek(appContext, biometricHelper, dek)
        val entities = dao.getAllCredentialsSnapshot()
        val decrypted = codec.decryptAllEntities(dek, entities)
        cachedUnlockedCredentials = decrypted
        _unlockedCredentials.value = decrypted
        _lockState.value = VaultLockState.UNLOCKED
        touchActivityLocked()
    }

    private fun clearSessionSecretsLocked() {
        inactivityTimerJob?.cancel()
        inactivityTimerJob = null
        activeDek?.wipe()
        activeDek = null
        cachedUnlockedCredentials = emptyList()
        _unlockedCredentials.value = emptyList()
    }

    private fun touchActivityLocked() {
        inactivityTimerJob?.cancel()
        val timeout = _securitySettings.value.autoLockTimeoutMs
        if (timeout <= 0L) return
        inactivityTimerJob = repoScope.launch {
            delay(timeout)
            lock()
        }
    }
}
