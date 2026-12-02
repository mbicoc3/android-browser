package com.example.feature.passwords.crypto

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.SecureRandom

/**
 * Seals and unseals a browser-scoped copy of the Local Vault DEK using hardware AndroidKeyStore
 * (with a private random fallback key when AndroidKeyStore is absent, e.g. JVM Robolectric tests).
 *
 * This lets browser Save, Update, and Autofill operate seamlessly outside the Vault without
 * exposing plaintext credentials or unlocking the Vault Manager UI (`VaultGateScreen`).
 */
object BrowserVaultKeyStore {

    private const val PREFS_NAME = "orbit_password_browser_bridge"
    private const val KEY_AUTO_WITHOUT_MASTER = "auto_vault_no_master"
    private const val KEY_REQUIRE_AUTH_AUTOFILL = "require_auth_browser_autofill"
    private const val ENVELOPE_FILE = "orbit_vault_browser_envelope.bin"
    private const val JVM_FALLBACK_WRAP_FILE = "orbit_vault_jvm_wrap.bin"
    private const val MODE_KEYSTORE = 1
    private const val MODE_LOCAL_WRAP = 2

    fun hasSealedBrowserDek(context: Context): Boolean =
        envelopeFile(context).let { it.exists() && it.length() > 16L }

    fun sealBrowserDek(
        context: Context,
        biometricHelper: VaultBiometricKeystoreHelper,
        dek: ByteArray
    ) {
        val ksWrapped = biometricHelper.wrapWithBrowserSessionKey(dek)
        val outFile = envelopeFile(context)
        outFile.parentFile?.mkdirs()

        if (ksWrapped != null) {
            writeEnvelope(outFile, MODE_KEYSTORE, ksWrapped)
            return
        }

        // Fallback only when AndroidKeyStore provider is unavailable (e.g. Robolectric JVM tests)
        val localWrapKey = getOrCreateLocalWrapKey(context)
        try {
            val wrapped = VaultCryptoEngine.wrapDekWithKek(dek, localWrapKey)
            writeEnvelope(outFile, MODE_LOCAL_WRAP, wrapped)
        } finally {
            localWrapKey.wipe()
        }
    }

    fun unsealBrowserDek(
        context: Context,
        biometricHelper: VaultBiometricKeystoreHelper
    ): ByteArray? {
        val inFile = envelopeFile(context)
        if (!inFile.exists() || inFile.length() <= 16L) return null
        return runCatching {
            val (mode, wrapped) = readEnvelope(inFile) ?: return null
            when (mode) {
                MODE_KEYSTORE -> biometricHelper.unwrapWithBrowserSessionKey(wrapped)
                MODE_LOCAL_WRAP -> {
                    val keyFile = localWrapFile(context)
                    if (!keyFile.exists() || keyFile.length() != 32L) return null
                    val wrapKey = keyFile.readBytes()
                    try {
                        VaultCryptoEngine.unwrapDekWithKek(wrapped, wrapKey)
                    } finally {
                        wrapKey.wipe()
                    }
                }
                else -> null
            }
        }.getOrNull()
    }

    fun isAutoVaultWithoutMaster(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_WITHOUT_MASTER, false)

    fun setAutoVaultWithoutMaster(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_WITHOUT_MASTER, value).apply()
    }

    fun isRequireAuthForBrowserAutofill(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REQUIRE_AUTH_AUTOFILL, false)

    fun setRequireAuthForBrowserAutofill(context: Context, required: Boolean) {
        prefs(context).edit().putBoolean(KEY_REQUIRE_AUTH_AUTOFILL, required).apply()
    }

    fun clearAll(context: Context, biometricHelper: VaultBiometricKeystoreHelper) {
        runCatching { biometricHelper.deleteBrowserSessionKey() }
        runCatching { envelopeFile(context).delete() }
        runCatching { localWrapFile(context).delete() }
        prefs(context).edit().remove(KEY_AUTO_WITHOUT_MASTER).apply()
    }

    private fun getOrCreateLocalWrapKey(context: Context): ByteArray {
        val file = localWrapFile(context)
        file.parentFile?.mkdirs()
        if (file.exists() && file.length() == 32L) {
            return file.readBytes()
        }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        file.writeBytes(key)
        return key
    }

    private fun writeEnvelope(file: File, mode: Int, wrapped: WrappedKey) {
        val tmp = File(file.parentFile, "${file.name}.${System.nanoTime()}.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { dos ->
            dos.writeInt(mode)
            dos.writeInt(wrapped.nonce.size)
            dos.write(wrapped.nonce)
            dos.writeInt(wrapped.encryptedKey.size)
            dos.write(wrapped.encryptedKey)
        }
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun readEnvelope(file: File): Pair<Int, WrappedKey>? {
        return DataInputStream(file.inputStream().buffered()).use { dis ->
            val mode = dis.readInt()
            val nonceLen = dis.readInt()
            if (nonceLen !in 8..64) return null
            val nonce = ByteArray(nonceLen).also { dis.readFully(it) }
            val cipherLen = dis.readInt()
            if (cipherLen !in 16..4096) return null
            val cipher = ByteArray(cipherLen).also { dis.readFully(it) }
            mode to WrappedKey(encryptedKey = cipher, nonce = nonce)
        }
    }

    private fun envelopeFile(context: Context): File =
        File(context.noBackupFilesDir, ENVELOPE_FILE)

    private fun localWrapFile(context: Context): File =
        File(context.noBackupFilesDir, JVM_FALLBACK_WRAP_FILE)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
