package com.example.feature.passwords.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.service.autofill.SaveInfo
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.example.R
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.VaultLockState

/**
 * Pure, unit-testable builder for [FillResponse] and [Dataset] objects compatible with
 * Android API 26–36. Caps Dataset count to stay safely under Binder transaction limits.
 */
@RequiresApi(Build.VERSION_CODES.O)
object OrbitAutofillPayloadBuilder {

    const val MAX_DATASETS = 16

    fun buildFillResponse(
        context: Context,
        form: ParsedAutofillForm,
        lookup: SystemAutofillLookupResult,
        authActivityClass: Class<*> = AutofillAuthActivity::class.java
    ): FillResponse? {
        if (!form.hasFillableFields) return null

        val responseBuilder = FillResponse.Builder()
        var datasetCount = 0

        when {
            lookup.lockState == VaultLockState.UNINITIALIZED -> {
                // Vault has not been set up yet: omit fill/unlock suggestion datasets so fields are
                // not nagged, while still attaching SaveInfo below for external-app Save Prompts.
            }
            !lookup.requiresAuthConfirmation && lookup.lockState == VaultLockState.UNLOCKED -> {
                lookup.unlockedMatches
                    .take(MAX_DATASETS)
                    .forEach { candidate ->
                        val cred = candidate.credential
                        buildCredentialDataset(
                            context = context,
                            credential = cred,
                            usernameId = form.usernameId,
                            passwordIds = form.passwordIds,
                            fallbackLabel = form.displayLabel
                        )?.let { dataset ->
                            responseBuilder.addDataset(dataset)
                            datasetCount++
                        }
                    }

                // Always offer a picker shortcut on login/password fields so users can pick another account
                if (form.primaryPasswordId != null) {
                    val token = AutofillTransientSessionStore.createFillSession(
                        form = form,
                        mode = AutofillAuthMode.PICK_CREDENTIAL,
                        allowHttpUnlockShortcut = lookup.hasBlockedHttpMatches
                    )
                    val pickerDataset = buildAuthDataset(
                        context = context,
                        title = if (datasetCount == 0) {
                            context.getString(R.string.autofill_pick_vault_title)
                        } else {
                            context.getString(R.string.autofill_more_accounts_title)
                        },
                        subtitle = if (lookup.hasBlockedHttpMatches) {
                            context.getString(R.string.autofill_http_blocked_subtitle, form.displayLabel)
                        } else {
                            context.getString(R.string.autofill_pick_vault_subtitle, form.displayLabel)
                        },
                        targetIds = collectTargetIds(form),
                        token = token,
                        authActivityClass = authActivityClass
                    )
                    if (pickerDataset != null) {
                        responseBuilder.addDataset(pickerDataset)
                        datasetCount++
                    }
                }
            }
            else -> {
                // Vault is LOCKED or strict autofill auth is enabled: gate behind explicit auth Activity
                val mode = if (lookup.lockedCandidateCount > 0) {
                    AutofillAuthMode.UNLOCK_AND_FILL
                } else {
                    AutofillAuthMode.PICK_CREDENTIAL
                }
                val token = AutofillTransientSessionStore.createFillSession(
                    form = form,
                    mode = mode,
                    allowHttpUnlockShortcut = lookup.hasBlockedHttpMatches
                )
                val title = when {
                    lookup.lockedCandidateCount > 0 -> context.getString(
                        R.string.autofill_unlock_saved_title,
                        lookup.lockedCandidateCount
                    )
                    lookup.hasBlockedHttpMatches -> context.getString(R.string.autofill_http_blocked_title)
                    else -> context.getString(R.string.autofill_unlock_vault_title)
                }
                val subtitle = context.getString(R.string.autofill_unlock_vault_subtitle, form.displayLabel)
                val authDataset = buildAuthDataset(
                    context = context,
                    title = title,
                    subtitle = subtitle,
                    targetIds = collectTargetIds(form),
                    token = token,
                    authActivityClass = authActivityClass
                )
                if (authDataset != null) {
                    responseBuilder.addDataset(authDataset)
                    datasetCount++
                }
            }
        }

        val saveInfo = buildSaveInfo(form, lookup)
        if (saveInfo != null) {
            responseBuilder.setSaveInfo(saveInfo)
        }

        if (datasetCount == 0 && saveInfo == null) {
            return null
        }
        return responseBuilder.build()
    }

    fun buildCredentialDataset(
        context: Context,
        credential: Credential,
        usernameId: AutofillId?,
        passwordIds: List<AutofillId>,
        fallbackLabel: String
    ): Dataset? {
        val subtitle = credential.username?.takeIf { it.isNotBlank() } ?: fallbackLabel
        val presentation = buildSuggestionRemoteViews(
            context = context,
            title = credential.title.ifBlank { fallbackLabel },
            subtitle = subtitle
        )
        val builder = Dataset.Builder(presentation)
        var attachedAny = false

        val cleanUser = credential.username?.trim().orEmpty()
        if (usernameId != null && cleanUser.isNotEmpty()) {
            builder.setValue(usernameId, AutofillValue.forText(cleanUser))
            attachedAny = true
        }
        if (credential.password.isNotEmpty()) {
            passwordIds.distinct().forEach { pwId ->
                builder.setValue(pwId, AutofillValue.forText(credential.password))
                attachedAny = true
            }
        }
        return if (attachedAny) builder.build() else null
    }

    private fun buildAuthDataset(
        context: Context,
        title: String,
        subtitle: String,
        targetIds: List<AutofillId>,
        token: String,
        authActivityClass: Class<*>
    ): Dataset? {
        if (targetIds.isEmpty()) return null
        val presentation = buildSuggestionRemoteViews(
            context = context,
            title = title,
            subtitle = subtitle
        )
        val authIntent = Intent(context, authActivityClass).apply {
            putExtra(EXTRA_SESSION_TOKEN, token)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(
            context,
            AutofillTransientSessionStore.allocateRequestCode(token),
            authIntent,
            flags
        )
        val builder = Dataset.Builder(presentation)
        targetIds.distinct().forEach { id ->
            builder.setValue(id, null)
        }
        builder.setAuthentication(pendingIntent.intentSender)
        return builder.build()
    }

    private fun buildSaveInfo(
        form: ParsedAutofillForm,
        lookup: SystemAutofillLookupResult
    ): SaveInfo? {
        if (lookup.isNeverSave) return null
        val primaryPwId = form.primaryPasswordId ?: return null
        val saveBuilder = SaveInfo.Builder(
            SaveInfo.SAVE_DATA_TYPE_PASSWORD,
            arrayOf(primaryPwId)
        )
        val optional = buildList {
            form.usernameId?.let { add(it) }
            form.passwordIds.filter { it != primaryPwId }.forEach { add(it) }
        }
        if (optional.isNotEmpty()) {
            saveBuilder.setOptionalIds(optional.toTypedArray())
        }
        return saveBuilder.build()
    }

    private fun collectTargetIds(form: ParsedAutofillForm): List<AutofillId> {
        return buildList {
            form.focusedId?.let { add(it) }
            form.usernameId?.let { add(it) }
            addAll(form.passwordIds)
        }.distinct()
    }

    fun buildSuggestionRemoteViews(
        context: Context,
        title: String,
        subtitle: String
    ): RemoteViews {
        return RemoteViews(context.packageName, R.layout.autofill_suggestion_item).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
        }
    }

    const val EXTRA_SESSION_TOKEN = "orbit_autofill_session_token"
}
