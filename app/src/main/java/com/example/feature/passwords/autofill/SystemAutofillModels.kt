package com.example.feature.passwords.autofill

import android.view.autofill.AutofillId
import com.example.feature.passwords.model.AutofillMatchCandidate
import com.example.feature.passwords.model.VaultLockState

/**
 * Parsed login / signup / password-change targets extracted from an external Android [android.app.assist.AssistStructure].
 */
data class ParsedAutofillForm(
    val packageName: String,
    val isTrustedBrowser: Boolean,
    val webOriginUrl: String?,
    val webHost: String?,
    val appOriginUrl: String,
    val usernameId: AutofillId?,
    val usernameValue: String?,
    val passwordIds: List<AutofillId>,
    val primaryPasswordId: AutofillId?,
    val passwordValue: String?,
    val focusedId: AutofillId?,
    val isNewOrChangePassword: Boolean
) {
    /**
     * Ordered lookup URLs to match credentials against:
     * - For trusted browsers with a real web origin: web origin ONLY (never generic browser package).
     * - For native apps: strict `androidapp://<package>` ONLY so spoofed `webDomain` attributes
     *   in untrusted apps can never exfiltrate saved website passwords.
     */
    val lookupUrls: List<String>
        get() = if (isTrustedBrowser && !webOriginUrl.isNullOrBlank()) {
            listOf(webOriginUrl)
        } else {
            listOf(appOriginUrl)
        }

    val primarySaveUrl: String
        get() = if (isTrustedBrowser && !webOriginUrl.isNullOrBlank()) {
            webOriginUrl
        } else {
            appOriginUrl
        }

    val displayLabel: String
        get() = if (isTrustedBrowser && !webHost.isNullOrBlank()) {
            webHost
        } else {
            packageName
        }

    val hasFillableFields: Boolean
        get() = primaryPasswordId != null || usernameId != null
}

/**
 * Metadata-only result returned to [OrbitAutofillService] without decrypting vault entries while locked.
 */
data class SystemAutofillLookupResult(
    val lockState: VaultLockState,
    val isNeverSave: Boolean,
    val requiresAuthConfirmation: Boolean,
    val hasBlockedHttpMatches: Boolean,
    val lockedCandidateCount: Int,
    val unlockedMatches: List<AutofillMatchCandidate>,
    val canSilentlySaveOnSubmit: Boolean
)
