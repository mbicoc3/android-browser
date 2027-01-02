package com.example.feature.passwords.repository

import com.example.core.database.dao.PasswordVaultDao
import com.example.core.database.entity.BackupMetadataEntity
import com.example.core.database.entity.CredentialFolderEntity
import com.example.feature.passwords.crypto.wipe
import com.example.feature.passwords.domain.CredentialCsvCodec
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.CredentialFolder
import com.example.feature.passwords.model.VaultLockState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Handles portable encrypted backup/restore and CSV import/export for [LocalVaultRepository].
 */
internal class VaultTransferHelper(
    private val dao: PasswordVaultDao,
    private val lockStateProvider: () -> VaultLockState,
    private val unlockedCredentialsProvider: () -> List<Credential>,
    private val onSaveCredential: suspend (
        title: String,
        websiteUrl: String,
        username: String?,
        password: String,
        notes: String?,
        folderId: String?,
        isFavorite: Boolean
    ) -> Result<String>
) {

    suspend fun exportEncryptedBackup(passphrase: CharArray, fileName: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(lockStateProvider() == VaultLockState.UNLOCKED) { "Unlock vault before exporting backup" }
                require(passphrase.size >= 8) { "Backup passphrase must be at least 8 characters" }
                val folders = dao.getFoldersSnapshot().map { CredentialFolder(it.id, it.name, it.createdAt) }
                val creds = unlockedCredentialsProvider()
                val backupText = VaultBackupHelper.buildEncryptedBackup(passphrase, folders, creds)
                dao.insertBackupMetadata(
                    BackupMetadataEntity(
                        id = UUID.randomUUID().toString(),
                        fileName = fileName,
                        credentialCount = creds.size,
                        backupVersion = 1,
                        createdAt = System.currentTimeMillis()
                    )
                )
                backupText
            }.also {
                passphrase.wipe()
            }
        }

    suspend fun restoreEncryptedBackup(passphrase: CharArray, backupContent: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(lockStateProvider() == VaultLockState.UNLOCKED) {
                    "Unlock Local Vault first to merge restored backup"
                }
                val decoded = VaultBackupHelper.parseEncryptedBackup(passphrase, backupContent)
                val existingFolderIds = dao.getFoldersSnapshot().map { it.id }.toHashSet()
                decoded.folders.forEach { folder ->
                    if (folder.id !in existingFolderIds) {
                        dao.upsertFolder(CredentialFolderEntity(folder.id, folder.name, folder.createdAt))
                    }
                }
                val existingKeys = unlockedCredentialsProvider().map {
                    Triple(
                        DomainMatcher.normalizeDomain(it.websiteUrl),
                        it.username.orEmpty().trim().lowercase(),
                        it.password
                    )
                }.toHashSet()

                var imported = 0
                decoded.credentials.forEach { cred ->
                    val key = Triple(
                        DomainMatcher.normalizeDomain(cred.websiteUrl),
                        cred.username.orEmpty().trim().lowercase(),
                        cred.password
                    )
                    if (key !in existingKeys) {
                        onSaveCredential(
                            cred.title,
                            cred.websiteUrl,
                            cred.username,
                            cred.password,
                            cred.notes,
                            cred.folderId,
                            cred.isFavorite
                        ).getOrThrow()
                        existingKeys += key
                        imported++
                    }
                }
                imported
            }.also {
                passphrase.wipe()
            }
        }

    suspend fun importCsv(csvText: String): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            require(lockStateProvider() == VaultLockState.UNLOCKED) { "Unlock vault before importing CSV" }
            val parsed = CredentialCsvCodec.parseCsv(csvText, unlockedCredentialsProvider())
            var count = 0
            parsed.uniqueToImport.forEach { item ->
                onSaveCredential(
                    item.title,
                    item.websiteUrl,
                    item.username,
                    item.password,
                    item.notes,
                    null,
                    false
                ).getOrThrow()
                count++
            }
            count to parsed.skippedDuplicates
        }
    }

    fun exportPlaintextCsv(): Result<String> {
        if (lockStateProvider() != VaultLockState.UNLOCKED) {
            return Result.failure(IllegalStateException("Unlock vault before exporting"))
        }
        return Result.success(CredentialCsvCodec.exportCsv(unlockedCredentialsProvider()))
    }
}
