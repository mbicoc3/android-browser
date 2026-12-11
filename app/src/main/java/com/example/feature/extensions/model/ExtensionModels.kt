package com.example.feature.extensions.model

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
    val badgeText: String? = null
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
    val isUpdate: Boolean = false
)

data class ExtensionPopupState(
    val extensionId: String,
    val title: String,
    val session: GeckoSession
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
        get() = extensions.filter { it.enabled && it.hasActionPopup }
}
