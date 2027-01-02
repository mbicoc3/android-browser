package com.example.feature.extensions.model

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

@Stable
data class InstalledExtensionUi(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val creatorName: String? = null,
    val homepageUrl: String? = null,
    val amoListingUrl: String? = null,
    val enabled: Boolean = true,
    val allowedInPrivateBrowsing: Boolean = false,
    val incognitoMode: String? = null,
    val optionsPageUrl: String? = null,
    val hasActionPopup: Boolean = false,
    val hasToolbarAction: Boolean = false,
    val badgeText: String? = null,
    val iconBitmap: Bitmap? = null,
    val isRecommended: Boolean = false,
    val signedState: Int = WebExtension.SignedStateFlags.UNKNOWN,
    val blocklistState: Int = WebExtension.BlocklistStateFlags.NOT_BLOCKED,
    val disabledFlags: Int = 0,
    val requiredPermissions: List<String> = emptyList(),
    val requiredOrigins: List<String> = emptyList(),
    val requiredDataCollectionPermissions: List<String> = emptyList(),
    val optionalPermissions: List<String> = emptyList(),
    val grantedOptionalPermissions: List<String> = emptyList(),
    val optionalOrigins: List<String> = emptyList(),
    val grantedOptionalOrigins: List<String> = emptyList(),
    val optionalDataCollectionPermissions: List<String> = emptyList(),
    val grantedOptionalDataCollectionPermissions: List<String> = emptyList()
) {
    fun toolbarPillLabel(): String =
        if (!badgeText.isNullOrBlank()) "$name ($badgeText)" else name

    val allowsPrivateBrowsingToggle: Boolean
        get() = !incognitoMode.equals("not_allowed", ignoreCase = true)

    val isBlocklisted: Boolean
        get() = blocklistState == WebExtension.BlocklistStateFlags.BLOCKED ||
            (disabledFlags and WebExtension.DisabledFlags.BLOCKLIST) != 0

    val isDisabledBySignature: Boolean
        get() = (disabledFlags and WebExtension.DisabledFlags.SIGNATURE) != 0

    val isDisabledByAppVersion: Boolean
        get() = (disabledFlags and WebExtension.DisabledFlags.APP_VERSION) != 0

    val isVerifiedSigned: Boolean
        get() = signedState == WebExtension.SignedStateFlags.SIGNED ||
            signedState == WebExtension.SignedStateFlags.SYSTEM ||
            signedState == WebExtension.SignedStateFlags.PRIVILEGED

    val hasAnyPermissions: Boolean
        get() = requiredPermissions.isNotEmpty() ||
            requiredOrigins.isNotEmpty() ||
            requiredDataCollectionPermissions.isNotEmpty() ||
            optionalPermissions.isNotEmpty() ||
            optionalOrigins.isNotEmpty() ||
            optionalDataCollectionPermissions.isNotEmpty()

    val hasOptionalPermissions: Boolean
        get() = optionalPermissions.isNotEmpty() ||
            optionalOrigins.isNotEmpty() ||
            optionalDataCollectionPermissions.isNotEmpty()
}

data class ExtensionPermissionPromptUi(
    val requestId: String,
    val extensionId: String,
    val name: String,
    val version: String,
    val permissions: List<String>,
    val origins: List<String>,
    val dataCollectionPermissions: List<String> = emptyList(),
    val isUpdate: Boolean = false,
    val isInstallPrompt: Boolean = false,
    val isOptionalPrompt: Boolean = false,
    val requestsTechnicalDataConsent: Boolean = false,
    val creatorName: String? = null,
    val isRecommended: Boolean = false,
    val isVerifiedSigned: Boolean = false
)

data class ExtensionPopupState(
    val extensionId: String,
    val title: String,
    val session: GeckoSession,
    val iconBitmap: Bitmap? = null,
    val optionsPageUrl: String? = null,
    val isLoading: Boolean = true,
    val progress: Int = 15
)

data class ExtensionsUiState(
    val extensions: List<InstalledExtensionUi> = emptyList(),
    val isLoading: Boolean = false,
    val isInstalling: Boolean = false,
    val statusMessage: String? = null,
    val pendingPrompt: ExtensionPermissionPromptUi? = null,
    val activePopup: ExtensionPopupState? = null
) {
    val activePopupCapableExtensions: List<InstalledExtensionUi>
        get() = extensions.filter { it.enabled && (it.hasActionPopup || !it.optionsPageUrl.isNullOrBlank()) }

    val activeEnabledExtensions: List<InstalledExtensionUi>
        get() = extensions.filter { it.enabled }
}
