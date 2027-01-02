package com.example.feature.passwords.repository

import android.content.Context
import com.example.core.database.dao.PasswordVaultDao
import com.example.core.database.entity.VaultMetadataEntity
import com.example.feature.passwords.crypto.Argon2Kdf
import com.example.feature.passwords.crypto.Argon2Params
import com.example.feature.passwords.crypto.BrowserVaultKeyStore
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.crypto.VaultCryptoEngine
import com.example.feature.passwords.crypto.WrappedKey
import com.example.feature.passwords.crypto.wipe
import com.example.feature.passwords.model.VaultLockState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import javax.crypto.Cipher

/**
 * Manages vault initialization, master password derivation/rotation,
 * biometric/device-gate key wrapping, and DEK unsealing for [LocalVaultRepository].
 */
internal class VaultKeyManager(
    private val appContext: Context,
    private val dao: PasswordVaultDao,
    private val biometricHelper: VaultBiometricKeystoreHelper,
    private val lockMutex: Mutex,
    private val activeDekProvider: () -> ByteArray?,
    private val cachedMetadataProvider: () -> VaultMetadataEntity?,
    private val onMetadataUpdated: (VaultMetadataEntity) -> Unit,
    private val onEmptyVaultActivated: (ByteArray, VaultMetadataEntity) -> Unit,
    private val onSessionActivated: suspend (ByteArray) -> Unit,
    private val onLockStateChanged: (VaultLockState) -> Unit
) {

    suspend fun createVault(masterPassword: CharArray): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                require(masterPassword.size >= 8) { "Master password must be at least 8 characters" }
                require(dao.getMetadata() == null) { "Local Vault already initialized" }

                val salt = Argon2Kdf.generateSalt()
                val params = Argon2Params()
                val kek = Argon2Kdf.deriveKey(masterPassword, salt, params)
                val dek = VaultCryptoEngine.generateDek()
                try {
                    val wrappedDek = VaultCryptoEngine.wrapDekWithKek(dek, kek)
                    val verifier = VaultCryptoEngine.createVerifierBlob(dek)
                    val now = System.currentTimeMillis()
                    val metadata = VaultMetadataEntity(
                        id = VaultMetadataEntity.PRIMARY_ID,
                        encryptedDek = wrappedDek.encryptedKey,
                        dekNonce = wrappedDek.nonce,
                        salt = salt,
                        argon2MemoryKb = params.memoryKb,
                        argon2Iterations = params.iterations,
                        argon2Parallelism = params.parallelism,
                        verifierBlob = verifier,
                        encryptionVersion = VaultCryptoEngine.ENVELOPE_VERSION,
                        createdAt = now,
                        updatedAt = now
                    )
                    dao.upsertMetadata(metadata)
                    BrowserVaultKeyStore.setAutoVaultWithoutMaster(appContext, false)
                    BrowserVaultKeyStore.sealBrowserDek(appContext, biometricHelper, dek)
                    onEmptyVaultActivated(dek.copyOf(), metadata)
                } finally {
                    kek.wipe()
                    dek.wipe()
                    masterPassword.wipe()
                }
            }
        }
    }

    suspend fun createVaultWithDeviceAuth(cipher: Cipher?): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                require(dao.getMetadata() == null) { "Local Vault already initialized" }
                val randomChars = generateRandomSecretChars()
                val salt = Argon2Kdf.generateSalt()
                val params = Argon2Params(memoryKb = 4096, iterations = 1, parallelism = 1)
                val kek = Argon2Kdf.deriveKey(randomChars, salt, params)
                val dek = VaultCryptoEngine.generateDek()
                try {
                    val wrappedDek = VaultCryptoEngine.wrapDekWithKek(dek, kek)
                    val bioWrapped = if (cipher != null) {
                        biometricHelper.wrapDekWithCipher(dek, cipher)
                    } else {
                        biometricHelper.wrapDekWithDeviceGate(dek)
                            ?: error("Device Keystore is unavailable on this phone")
                    }
                    val verifier = VaultCryptoEngine.createVerifierBlob(dek)
                    val now = System.currentTimeMillis()
                    val metadata = VaultMetadataEntity(
                        id = VaultMetadataEntity.PRIMARY_ID,
                        encryptedDek = wrappedDek.encryptedKey,
                        dekNonce = wrappedDek.nonce,
                        salt = salt,
                        argon2MemoryKb = params.memoryKb,
                        argon2Iterations = params.iterations,
                        argon2Parallelism = params.parallelism,
                        verifierBlob = verifier,
                        keystoreWrappedDek = bioWrapped.encryptedKey,
                        keystoreDekNonce = bioWrapped.nonce,
                        biometricEnabled = true,
                        encryptionVersion = VaultCryptoEngine.ENVELOPE_VERSION,
                        createdAt = now,
                        updatedAt = now
                    )
                    dao.upsertMetadata(metadata)
                    BrowserVaultKeyStore.setAutoVaultWithoutMaster(appContext, true)
                    BrowserVaultKeyStore.sealBrowserDek(appContext, biometricHelper, dek)
                    onEmptyVaultActivated(dek.copyOf(), metadata)
                } finally {
                    kek.wipe()
                    dek.wipe()
                    randomChars.wipe()
                }
            }
        }
    }

    suspend fun unlockWithMasterPassword(masterPassword: CharArray): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                val metadata = dao.getMetadata() ?: error("Vault is not set up")
                val params = Argon2Params(
                    memoryKb = metadata.argon2MemoryKb,
                    iterations = metadata.argon2Iterations,
                    parallelism = metadata.argon2Parallelism
                )
                val kek = Argon2Kdf.deriveKey(masterPassword, metadata.salt, params)
                try {
                    val unwrappedDek = VaultCryptoEngine.unwrapDekWithKek(
                        wrapped = WrappedKey(metadata.encryptedDek, metadata.dekNonce),
                        kek = kek
                    )
                    verifyAndActivate(unwrappedDek, metadata.verifierBlob, "Invalid master password")
                } finally {
                    kek.wipe()
                    masterPassword.wipe()
                }
            }
        }
    }

    fun prepareBiometricUnlockCipher(): Cipher? {
        val nonce = cachedMetadataProvider()?.keystoreDekNonce ?: return null
        return biometricHelper.prepareDecryptCipher(nonce)
    }

    suspend fun unlockWithBiometricCipher(cipher: Cipher): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                val metadata = dao.getMetadata() ?: error("Vault is not set up")
                val wrapped = metadata.keystoreWrappedDek ?: error("Phone lock / biometric unlock not configured")
                val nonce = metadata.keystoreDekNonce ?: error("Phone lock / biometric unlock nonce missing")
                val dek = biometricHelper.unwrapDekWithCipher(WrappedKey(wrapped, nonce), cipher)
                verifyAndActivate(dek, metadata.verifierBlob, "Biometric key verification failed")
            }
        }
    }

    suspend fun unlockWithDeviceGate(): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                val metadata = dao.getMetadata() ?: error("Vault is not set up")
                val wrapped = metadata.keystoreWrappedDek ?: error("Phone lock unlock not configured")
                val nonce = metadata.keystoreDekNonce ?: error("Phone lock unlock nonce missing")
                val dek = biometricHelper.unwrapDekWithDeviceGate(WrappedKey(wrapped, nonce))
                    ?: error("Phone lock key invalidated. Unlock with Master Password or reset vault.")
                verifyAndActivate(dek, metadata.verifierBlob, "Phone lock key verification failed")
            }
        }
    }

    suspend fun unlockAutoVaultIfNoDeviceLock(): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                val metadata = dao.getMetadata() ?: error("Vault is not set up")
                require(!metadata.biometricEnabled && BrowserVaultKeyStore.isAutoVaultWithoutMaster(appContext)) {
                    "Authentication is required to unlock vault"
                }
                val dek = BrowserVaultKeyStore.unsealBrowserDek(appContext, biometricHelper)
                    ?: error("Vault session key unavailable")
                verifyAndActivate(dek, metadata.verifierBlob, "Vault key verification failed")
            }
        }
    }

    suspend fun enableBiometricWithCipher(cipher: Cipher): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                val dek = activeDekProvider() ?: error("Unlock vault first")
                val metadata = dao.getMetadata() ?: error("Vault not initialized")
                val wrapped = biometricHelper.wrapDekWithCipher(dek, cipher)
                persistBiometricWrap(metadata, wrapped)
            }
        }
    }

    suspend fun enableDeviceGateBiometric(): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                val dek = activeDekProvider() ?: error("Unlock vault first")
                val metadata = dao.getMetadata() ?: error("Vault not initialized")
                val wrapped = biometricHelper.wrapDekWithDeviceGate(dek)
                    ?: error("Phone lock Keystore unavailable")
                persistBiometricWrap(metadata, wrapped)
            }
        }
    }

    suspend fun disableBiometricUnlock() = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            val metadata = dao.getMetadata() ?: return@withLock
            biometricHelper.deleteKey()
            dao.upsertMetadata(
                metadata.copy(
                    keystoreWrappedDek = null,
                    keystoreDekNonce = null,
                    biometricEnabled = false,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun changeMasterPassword(
        currentPassword: CharArray,
        newPassword: CharArray
    ): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                require(newPassword.size >= 8) { "New master password must be at least 8 characters" }
                val metadata = dao.getMetadata() ?: error("Vault is not set up")
                val oldParams = Argon2Params(
                    metadata.argon2MemoryKb,
                    metadata.argon2Iterations,
                    metadata.argon2Parallelism
                )
                val oldKek = Argon2Kdf.deriveKey(currentPassword, metadata.salt, oldParams)
                val dek = try {
                    VaultCryptoEngine.unwrapDekWithKek(
                        WrappedKey(metadata.encryptedDek, metadata.dekNonce),
                        oldKek
                    ).also { candidate ->
                        if (!VaultCryptoEngine.verifyDekWithCanary(candidate, metadata.verifierBlob)) {
                            candidate.wipe()
                            error("Current master password is incorrect")
                        }
                    }
                } finally {
                    oldKek.wipe()
                    currentPassword.wipe()
                }
                rewrapDekWithNewPassword(metadata, dek, newPassword)
            }
        }
    }

    suspend fun setMasterPasswordFromSession(newPassword: CharArray): Result<Unit> = withContext(Dispatchers.IO) {
        lockMutex.withLock {
            runCatching {
                require(newPassword.size >= 8) { "Master password must be at least 8 characters" }
                val currentDek = activeDekProvider() ?: error("Unlock vault first")
                val metadata = dao.getMetadata() ?: error("Vault is not set up")
                rewrapDekWithNewPassword(metadata, currentDek.copyOf(), newPassword)
            }
        }
    }

    suspend fun obtainOrInitBrowserDekLocked(): ByteArray {
        val existingMetadata = dao.getMetadata()
        if (existingMetadata != null) {
            val unsealed = BrowserVaultKeyStore.unsealBrowserDek(appContext, biometricHelper)
                ?: error("Open Password Vault once to refresh browser autofill")
            if (!VaultCryptoEngine.verifyDekWithCanary(unsealed, existingMetadata.verifierBlob)) {
                unsealed.wipe()
                error("Vault browser key verification failed")
            }
            return unsealed
        }

        val randomChars = generateRandomSecretChars()
        val salt = Argon2Kdf.generateSalt()
        val params = Argon2Params(memoryKb = 4096, iterations = 1, parallelism = 1)
        val kek = Argon2Kdf.deriveKey(randomChars, salt, params)
        val dek = VaultCryptoEngine.generateDek()
        try {
            val wrappedDek = VaultCryptoEngine.wrapDekWithKek(dek, kek)
            val canDeviceGate = runCatching {
                biometricHelper.isDeviceLockOrBiometricAvailable(appContext)
            }.getOrDefault(false)
            val deviceWrapped = if (canDeviceGate) biometricHelper.wrapDekWithDeviceGate(dek) else null
            val verifier = VaultCryptoEngine.createVerifierBlob(dek)
            val now = System.currentTimeMillis()
            val metadata = VaultMetadataEntity(
                id = VaultMetadataEntity.PRIMARY_ID,
                encryptedDek = wrappedDek.encryptedKey,
                dekNonce = wrappedDek.nonce,
                salt = salt,
                argon2MemoryKb = params.memoryKb,
                argon2Iterations = params.iterations,
                argon2Parallelism = params.parallelism,
                verifierBlob = verifier,
                keystoreWrappedDek = deviceWrapped?.encryptedKey,
                keystoreDekNonce = deviceWrapped?.nonce,
                biometricEnabled = deviceWrapped != null,
                encryptionVersion = VaultCryptoEngine.ENVELOPE_VERSION,
                createdAt = now,
                updatedAt = now
            )
            dao.upsertMetadata(metadata)
            BrowserVaultKeyStore.setAutoVaultWithoutMaster(appContext, true)
            BrowserVaultKeyStore.sealBrowserDek(appContext, biometricHelper, dek)
            onMetadataUpdated(metadata)
            onLockStateChanged(VaultLockState.LOCKED)
            return dek.copyOf()
        } finally {
            kek.wipe()
            dek.wipe()
            randomChars.wipe()
        }
    }

    private suspend fun rewrapDekWithNewPassword(
        metadata: VaultMetadataEntity,
        dek: ByteArray,
        newPassword: CharArray
    ) {
        val newSalt = Argon2Kdf.generateSalt()
        val newParams = Argon2Params()
        val newKek = Argon2Kdf.deriveKey(newPassword, newSalt, newParams)
        try {
            val rewrapped = VaultCryptoEngine.wrapDekWithKek(dek, newKek)
            dao.upsertMetadata(
                metadata.copy(
                    encryptedDek = rewrapped.encryptedKey,
                    dekNonce = rewrapped.nonce,
                    salt = newSalt,
                    argon2MemoryKb = newParams.memoryKb,
                    argon2Iterations = newParams.iterations,
                    argon2Parallelism = newParams.parallelism,
                    updatedAt = System.currentTimeMillis()
                )
            )
            BrowserVaultKeyStore.setAutoVaultWithoutMaster(appContext, false)
            onSessionActivated(dek)
        } finally {
            newKek.wipe()
            newPassword.wipe()
        }
    }

    private suspend fun verifyAndActivate(dek: ByteArray, verifierBlob: ByteArray, errorMessage: String) {
        if (!VaultCryptoEngine.verifyDekWithCanary(dek, verifierBlob)) {
            dek.wipe()
            error(errorMessage)
        }
        onSessionActivated(dek)
    }

    private suspend fun persistBiometricWrap(metadata: VaultMetadataEntity, wrapped: WrappedKey) {
        val updated = metadata.copy(
            keystoreWrappedDek = wrapped.encryptedKey,
            keystoreDekNonce = wrapped.nonce,
            biometricEnabled = true,
            updatedAt = System.currentTimeMillis()
        )
        dao.upsertMetadata(updated)
        onMetadataUpdated(updated)
    }

    private fun generateRandomSecretChars(): CharArray {
        val randomSecret = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return CharArray(randomSecret.size) { i ->
            ((randomSecret[i].toInt() and 0x3F) + 33).toChar()
        }.also { randomSecret.wipe() }
    }
}
