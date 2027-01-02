package com.example.feature.passwords.repository

import com.example.core.database.dao.PasswordVaultDao
import com.example.core.database.entity.CredentialEntity
import com.example.core.database.entity.PasswordHistoryEntity
import com.example.feature.passwords.crypto.VaultCryptoEngine
import com.example.feature.passwords.crypto.wipe
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.DecryptedPasswordHistoryItem
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Shared encryption, decryption, JSON serialization, password history,
 * and domain/username formatting helpers for [LocalVaultRepository].
 */
internal class VaultCredentialCodec {

    private val moshi: Moshi by lazy { Moshi.Builder().build() }
    private val stringMapAdapter by lazy {
        val type = Types.newParameterizedType(Map::class.java, String::class.java, String::class.java)
        moshi.adapter<Map<String, String>>(type)
    }
    private val stringListAdapter by lazy {
        val type = Types.newParameterizedType(List::class.java, String::class.java)
        moshi.adapter<List<String>>(type)
    }

    fun normalizeWebsiteAndDomain(websiteUrl: String): Pair<String, String> {
        val cleanUrl = websiteUrl.trim().let {
            if (it.contains("://")) it else "https://$it"
        }
        val normalizedDomain = DomainMatcher.normalizeDomain(cleanUrl)
            .ifBlank { cleanUrl.lowercase() }
        return cleanUrl to normalizedDomain
    }

    fun buildEncryptedCredentialEntity(
        dek: ByteArray,
        id: String,
        title: String,
        cleanUrl: String,
        normalizedDomain: String,
        username: String?,
        password: String,
        notes: String?,
        folderId: String?,
        isFavorite: Boolean,
        createdAt: Long,
        updatedAt: Long
    ): CredentialEntity {
        val payloadJson = stringMapAdapter.toJson(
            mapOf(
                "username" to username.orEmpty(),
                "password" to password,
                "websiteUrl" to cleanUrl,
                "notes" to notes.orEmpty()
            )
        )
        val encryptedBlob = VaultCryptoEngine.encryptSecretPayload(
            dek = dek,
            plaintext = payloadJson.toByteArray(StandardCharsets.UTF_8),
            aad = VaultCryptoEngine.buildCredentialAad(id, normalizedDomain, VaultCryptoEngine.ENVELOPE_VERSION),
            version = VaultCryptoEngine.ENVELOPE_VERSION
        )
        return CredentialEntity(
            id = id,
            title = title.trim().ifBlank { normalizedDomain },
            normalizedDomain = normalizedDomain,
            usernameHint = maskUsernameHint(username),
            folderId = folderId,
            isFavorite = isFavorite,
            encryptedPayload = encryptedBlob,
            encryptionVersion = VaultCryptoEngine.ENVELOPE_VERSION,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    suspend fun recordPasswordHistoryIfChanged(
        dao: PasswordVaultDao,
        dek: ByteArray,
        credentialId: String,
        previousPassword: String,
        newPassword: String,
        changedAt: Long
    ) {
        if (previousPassword == newPassword) return
        val histId = UUID.randomUUID().toString()
        val histBlob = VaultCryptoEngine.encryptSecretPayload(
            dek = dek,
            plaintext = previousPassword.toByteArray(StandardCharsets.UTF_8),
            aad = VaultCryptoEngine.buildHistoryAad(histId, credentialId, VaultCryptoEngine.ENVELOPE_VERSION)
        )
        dao.insertPasswordHistory(
            PasswordHistoryEntity(
                id = histId,
                credentialId = credentialId,
                encryptedPassword = histBlob,
                encryptionVersion = VaultCryptoEngine.ENVELOPE_VERSION,
                changedAt = changedAt
            )
        )
        dao.trimPasswordHistory(credentialId, keepCount = 10)
    }

    fun decryptAllEntities(dek: ByteArray, entities: List<CredentialEntity>): List<Credential> =
        entities.mapNotNull { decryptEntity(dek, it) }

    fun decryptEntity(dek: ByteArray, entity: CredentialEntity): Credential? {
        return runCatching {
            val plain = VaultCryptoEngine.decryptSecretPayload(
                dek = dek,
                blob = entity.encryptedPayload,
                aad = VaultCryptoEngine.buildCredentialAad(
                    entity.id,
                    entity.normalizedDomain,
                    entity.encryptionVersion
                )
            )
            val json = String(plain, StandardCharsets.UTF_8)
            plain.wipe()
            val payload = stringMapAdapter.fromJson(json).orEmpty()
            Credential(
                id = entity.id,
                title = entity.title,
                username = payload["username"]?.takeIf { it.isNotBlank() },
                password = payload["password"].orEmpty(),
                websiteUrl = payload["websiteUrl"]?.takeIf { it.isNotBlank() } ?: "https://${entity.normalizedDomain}",
                notes = payload["notes"]?.takeIf { it.isNotBlank() },
                folderId = entity.folderId,
                isFavorite = entity.isFavorite,
                createdAt = entity.createdAt,
                updatedAt = entity.updatedAt
            )
        }.getOrNull()
    }

    fun decryptPasswordHistory(
        dek: ByteArray,
        items: List<PasswordHistoryEntity>
    ): List<DecryptedPasswordHistoryItem> = items.mapNotNull { item ->
        runCatching {
            val plain = VaultCryptoEngine.decryptSecretPayload(
                dek = dek,
                blob = item.encryptedPassword,
                aad = VaultCryptoEngine.buildHistoryAad(item.id, item.credentialId, item.encryptionVersion)
            )
            val password = String(plain, StandardCharsets.UTF_8)
            plain.wipe()
            DecryptedPasswordHistoryItem(
                id = item.id,
                password = password,
                changedAt = item.changedAt
            )
        }.getOrNull()
    }

    fun parseNeverSaveDomains(json: String): List<String> =
        runCatching { stringListAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())

    fun encodeNeverSaveDomains(domains: List<String>): String =
        stringListAdapter.toJson(domains)

    fun maskUsernameHint(username: String?): String? {
        val clean = username?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val atIdx = clean.indexOf('@')
        if (atIdx > 1) {
            val local = clean.substring(0, atIdx)
            val domain = clean.substring(atIdx)
            return "${local.take(2)}***$domain"
        }
        return if (clean.length <= 2) "***" else "${clean.take(2)}***"
    }
}
