package com.example.feature.browser.model

const val MINI_BROWSER_SESSION_ID = "__orbit_mini_browser__"

data class MiniBrowserUiState(
    val isSheetVisible: Boolean = false,
    val hasActiveSession: Boolean = false,
    val url: String = "",
    val title: String = "Mini Browser",
    val isIncognito: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isExpandedHeight: Boolean = false
)

sealed interface MiniWebCommand {
    data class LoadUrl(val url: String) : MiniWebCommand
    data object Reload : MiniWebCommand
    data object StopLoading : MiniWebCommand
    data object GoBack : MiniWebCommand
    data object GoForward : MiniWebCommand
    data object Destroy : MiniWebCommand
}
