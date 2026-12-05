package com.example.feature.passwords.autofill

import android.view.autofill.AutofillId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class AutofillAuthMode {
    UNLOCK_AND_FILL,
    PICK_CREDENTIAL,
    SAVE_CREDENTIAL
}

data class PendingSystemSaveData(
    val title: String,
    val websiteUrl: String,
    val displayLabel: String,
    val username: String,
    val password: String
)

data class AutofillAuthSession(
    val token: String,
    val mode: AutofillAuthMode,
    val lookupUrls: List<String>,
    val displayLabel: String,
    val usernameId: AutofillId?,
    val passwordIds: List<AutofillId>,
    val primaryPasswordId: AutofillId?,
    val allowHttpUnlockShortcut: Boolean,
    val pendingSave: PendingSystemSaveData? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * In-memory transient session store for System Autofill auth/save flows.
 * Only an opaque random token crosses Binder [android.content.Intent] extras so
 * captured passwords or form metadata never touch system Intent logs or recents.
 */
object AutofillTransientSessionStore {

    private const val SESSION_TTL_MS = 5 * 60_000L
    private const val MAX_SESSIONS = 32
    private val sessions = ConcurrentHashMap<String, AutofillAuthSession>()

    fun createFillSession(
        form: ParsedAutofillForm,
        mode: AutofillAuthMode,
        allowHttpUnlockShortcut: Boolean = false
    ): String {
        pruneExpired()
        val token = UUID.randomUUID().toString()
        sessions[token] = AutofillAuthSession(
            token = token,
            mode = mode,
            lookupUrls = form.lookupUrls,
            displayLabel = form.displayLabel,
            usernameId = form.usernameId,
            passwordIds = form.passwordIds,
            primaryPasswordId = form.primaryPasswordId,
            allowHttpUnlockShortcut = allowHttpUnlockShortcut
        )
        return token
    }

    fun createSaveSession(
        form: ParsedAutofillForm,
        username: String,
        password: String
    ): String {
        pruneExpired()
        val token = UUID.randomUUID().toString()
        sessions[token] = AutofillAuthSession(
            token = token,
            mode = AutofillAuthMode.SAVE_CREDENTIAL,
            lookupUrls = form.lookupUrls,
            displayLabel = form.displayLabel,
            usernameId = form.usernameId,
            passwordIds = form.passwordIds,
            primaryPasswordId = form.primaryPasswordId,
            allowHttpUnlockShortcut = false,
            pendingSave = PendingSystemSaveData(
                title = form.displayLabel,
                websiteUrl = form.primarySaveUrl,
                displayLabel = form.displayLabel,
                username = username,
                password = password
            )
        )
        return token
    }

    fun peek(token: String?): AutofillAuthSession? {
        if (token.isNullOrBlank()) return null
        pruneExpired()
        return sessions[token]
    }

    fun remove(token: String?) {
        if (!token.isNullOrBlank()) {
            sessions.remove(token)
        }
    }

    fun clearAll() {
        sessions.clear()
    }

    private fun pruneExpired(nowMs: Long = System.currentTimeMillis()) {
        val it = sessions.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value.createdAtMs > SESSION_TTL_MS) {
                it.remove()
            }
        }
        if (sessions.size > MAX_SESSIONS) {
            val oldest = sessions.entries.sortedBy { it.value.createdAtMs }
                .take(sessions.size - MAX_SESSIONS)
            oldest.forEach { sessions.remove(it.key) }
        }
    }
}
