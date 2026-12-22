package com.example.feature.extensions.model

import android.graphics.Bitmap
import org.mozilla.geckoview.GeckoSession

data class InstalledExtensionUi(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val creatorName: String? = null,
    val homepageUrl: String? = null,
    val enabled: Boolean = true,
    val allowedInPrivateBrowsing: Boolean = false,
    val optionsPageUrl: String? = null,
    val hasActionPopup: Boolean = false,
    val hasToolbarAction: Boolean = false,
    val badgeText: String? = null,
    val iconBitmap: Bitmap? = null
) {
    fun toolbarPillLabel(): String =
        if (!badgeText.isNullOrBlank()) "$name ($badgeText)" else name
}

data class ExtensionPermissionPromptUi(
    val requestId: String,
    val extensionId: String,
    val name: String,
    val version: String,
    val permissions: List<String>,
    val origins: List<String>,
    val isUpdate: Boolean = false,
    val isInstallPrompt: Boolean = false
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
