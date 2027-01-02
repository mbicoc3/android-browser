package com.example.feature.passwords.crypto

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.R
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protects an optional device-bound copy of the Local Vault DEK inside Android Keystore
 * for Phone Lock (PIN/Pattern/Password) and Biometric (Fingerprint/Face) unlock.
 */
class VaultBiometricKeystoreHelper(
    private val keyAlias: String = BIOMETRIC_KEY_ALIAS,
    private val deviceGateAlias: String = DEVICE_GATE_KEY_ALIAS,
    private val browserSessionAlias: String = BROWSER_SESSION_KEY_ALIAS,
    private val keyStoreOverride: KeyStore? = null
) {
    private val keyStore: KeyStore? by lazy {
        keyStoreOverride ?: runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        }.getOrNull()
    }

    fun isDeviceSecure(context: Context): Boolean = runCatching {
        val kg = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        kg?.isDeviceSecure == true
    }.getOrDefault(false)

    fun isDeviceLockOrBiometricAvailable(context: Context): Boolean = runCatching {
        val manager = BiometricManager.from(context)
        val combined = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        if (combined == BiometricManager.BIOMETRIC_SUCCESS) return true
        val strongOrWeak = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        strongOrWeak == BiometricManager.BIOMETRIC_SUCCESS || isDeviceSecure(context)
    }.getOrDefault(false)

    fun isBiometricHardwareAvailable(context: Context): Boolean =
        isDeviceLockOrBiometricAvailable(context)

    fun canShowBiometricPrompt(context: Context): Boolean =
        isDeviceLockOrBiometricAvailable(context)

    fun canUseCryptoObjectAuth(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false
        }
        val manager = BiometricManager.from(context)
        manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    fun hasDeviceGateKey(): Boolean = runCatching {
        val ks = keyStore ?: return false
        ks.containsAlias(deviceGateAlias)
    }.getOrDefault(false)

    fun prepareEncryptCipher(): Cipher? = runCatching {
        val key = getOrCreateSecretKey(regenerate = false)
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
    }.getOrElse {
        runCatching {
            val freshKey = getOrCreateSecretKey(regenerate = true)
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, freshKey)
            }
        }.getOrNull()
    }

    fun prepareDecryptCipher(nonce: ByteArray): Cipher? = runCatching {
        val key = getExistingSecretKey(keyAlias) ?: return null
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, nonce))
        }
    }.getOrNull()

    fun wrapDekWithCipher(dek: ByteArray, cipher: Cipher): WrappedKey {
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(dek)
        val wrapped = WrappedKey(encryptedKey = ciphertext, nonce = iv)
        deleteEntry(deviceGateAlias)
        return wrapped
    }

    fun unwrapDekWithCipher(wrappedKey: WrappedKey, cipher: Cipher): ByteArray {
        return cipher.doFinal(wrappedKey.encryptedKey)
    }

    fun wrapDekWithDeviceGate(dek: ByteArray): WrappedKey? {
        val wrapped = runCatching {
            val key = getOrCreateDeviceGateKey(regenerate = false)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, key)
            }
            WrappedKey(encryptedKey = cipher.doFinal(dek), nonce = cipher.iv)
        }.getOrElse {
            runCatching {
                val freshKey = getOrCreateDeviceGateKey(regenerate = true)
                val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, freshKey)
                }
                WrappedKey(encryptedKey = cipher.doFinal(dek), nonce = cipher.iv)
            }.getOrNull()
        }
        if (wrapped != null) {
            deleteEntry(keyAlias)
        }
        return wrapped
    }

    fun unwrapDekWithDeviceGate(wrappedKey: WrappedKey): ByteArray? = runCatching {
        val key = getExistingSecretKey(deviceGateAlias) ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, wrappedKey.nonce))
        }
        cipher.doFinal(wrappedKey.encryptedKey)
    }.getOrNull()

    fun wrapWithBrowserSessionKey(dek: ByteArray): WrappedKey? = runCatching {
        val key = getOrCreateUnauthenticatedKey(browserSessionAlias, regenerate = false)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
        WrappedKey(encryptedKey = cipher.doFinal(dek), nonce = cipher.iv)
    }.getOrElse {
        runCatching {
            val freshKey = getOrCreateUnauthenticatedKey(browserSessionAlias, regenerate = true)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, freshKey)
            }
            WrappedKey(encryptedKey = cipher.doFinal(dek), nonce = cipher.iv)
        }.getOrNull()
    }

    fun unwrapWithBrowserSessionKey(wrappedKey: WrappedKey): ByteArray? = runCatching {
        val key = getExistingSecretKey(browserSessionAlias) ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, wrappedKey.nonce))
        }
        cipher.doFinal(wrappedKey.encryptedKey)
    }.getOrNull()

    fun deleteBrowserSessionKey() {
        deleteEntry(browserSessionAlias)
    }

    fun deleteKey() {
        deleteEntry(keyAlias)
        deleteEntry(deviceGateAlias)
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        cipher: Cipher?,
        onSuccess: (Cipher?) -> Unit,
        onError: (String) -> Unit
    ) {
        runCatching {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        onSuccess(result.cryptoObject?.cipher ?: cipher)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                            errorCode != BiometricPrompt.ERROR_CANCELED
                        ) {
                            onError(errString.toString())
                        }
                    }
                }
            )

            val manager = BiometricManager.from(activity)
            val supportsDeviceCredential = isDeviceSecure(activity) ||
                manager.canAuthenticate(BiometricManager.Authenticators.DEVICE_CREDENTIAL) ==
                BiometricManager.BIOMETRIC_SUCCESS

            if (cipher != null) {
                val builder = BiometricPrompt.PromptInfo.Builder().setTitle(title)
                if (subtitle.isNotBlank()) builder.setSubtitle(subtitle)
                val promptInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsDeviceCredential) {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    ).build()
                } else {
                    builder
                        .setNegativeButtonText(negativeButtonText)
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .build()
                }
                prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
            } else {
                val builder = BiometricPrompt.PromptInfo.Builder().setTitle(title)
                if (subtitle.isNotBlank()) builder.setSubtitle(subtitle)
                val promptInfo = if (supportsDeviceCredential) {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    ).build()
                } else {
                    builder
                        .setNegativeButtonText(negativeButtonText)
                        .setAllowedAuthenticators(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                BiometricManager.Authenticators.BIOMETRIC_WEAK
                        ).build()
                }
                prompt.authenticate(promptInfo)
            }
        }.onFailure { err ->
            onError(err.message ?: activity.getString(R.string.vault_biometric_unavailable_error))
        }
    }

    private fun deleteEntry(alias: String) {
        runCatching {
            val ks = keyStore ?: return
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias)
            }
        }
    }

    private fun getExistingSecretKey(alias: String): SecretKey? {
        val ks = keyStore ?: return null
        val entry = ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun getOrCreateSecretKey(regenerate: Boolean): SecretKey {
        if (regenerate) {
            deleteEntry(keyAlias)
        } else {
            getExistingSecretKey(keyAlias)?.let { return it }
        }
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val builder = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
            )
        }
        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    private fun getOrCreateDeviceGateKey(regenerate: Boolean): SecretKey =
        getOrCreateUnauthenticatedKey(deviceGateAlias, regenerate)

    private fun getOrCreateUnauthenticatedKey(alias: String, regenerate: Boolean): SecretKey {
        if (regenerate) {
            deleteEntry(alias)
        } else {
            getExistingSecretKey(alias)?.let { return it }
        }
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val BIOMETRIC_KEY_ALIAS = "orbit_password_vault_bio_dek_v1"
        private const val DEVICE_GATE_KEY_ALIAS = "orbit_password_vault_device_gate_dek_v1"
        private const val BROWSER_SESSION_KEY_ALIAS = "orbit_password_vault_browser_session_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
