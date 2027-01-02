package com.example.feature.sandbox.model

import androidx.compose.runtime.Immutable

import androidx.compose.ui.graphics.Color
import com.example.core.ui.theme.DEFAULT_SANDBOX_COLOR_HEX
import com.example.core.ui.theme.OrbitPresetHexes

data class SandboxPresetColor(
    val id: String,
    val label: String,
    val colorHex: Long
) {
    val color: Color get() = Color(colorHex)
}

object SandboxPresets {
    val colors: List<SandboxPresetColor> = listOf(
        SandboxPresetColor(id = "cyan", label = "Cyan", colorHex = OrbitPresetHexes.Cyan),
        SandboxPresetColor(id = "emerald", label = "Emerald", colorHex = OrbitPresetHexes.Emerald),
        SandboxPresetColor(id = "violet", label = "Violet", colorHex = OrbitPresetHexes.Violet),
        SandboxPresetColor(id = "amber", label = "Amber", colorHex = OrbitPresetHexes.Amber),
        SandboxPresetColor(id = "rose", label = "Rose", colorHex = OrbitPresetHexes.Crimson),
        SandboxPresetColor(id = "indigo", label = "Indigo", colorHex = OrbitPresetHexes.Indigo)
    )

    val iconCategories: List<Pair<String, String>> = listOf(
        "work" to "Work",
        "personal" to "Personal",
        "dev" to "Dev",
        "finance" to "Finance",
        "social" to "Social",
        "shop" to "Shopping"
    )
}

@Immutable
data class SandboxModel(
    val id: String,
    val name: String,
    val profileName: String,
    val pinnedDomain: String = "",
    val startUrl: String = "",
    val colorHex: Long = DEFAULT_SANDBOX_COLOR_HEX,
    val iconKey: String = "work",
    val keepLongTerm: Boolean = true,
    val preferredCredentialId: String? = null,
    val createdAt: Long = 0L,
    val lastUsedAt: Long = 0L,
    val openTabCount: Int = 0
) {
    val accentColor: Color get() = Color(colorHex)
}

@Immutable
data class SandboxUiState(
    val sandboxes: List<SandboxModel> = emptyList(),
    val isMultiProfileSupported: Boolean = false,
    val isBusy: Boolean = false,
    val statusMessage: String? = null
)
