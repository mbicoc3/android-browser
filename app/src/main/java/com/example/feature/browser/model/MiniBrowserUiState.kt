package com.example.feature.browser.model

const val MINI_BROWSER_SESSION_ID = "__orbit_mini_browser__"
const val MINI_BROWSER_MAX_TABS = 6

enum class MiniBrowserHeightMode(val viewportFraction: Float) {
    COMPACT(0.46f),
    TALL(0.68f),
    FULL(0.86f);

    fun next(): MiniBrowserHeightMode = when (this) {
        COMPACT -> TALL
        TALL -> FULL
        FULL -> COMPACT
    }
}

/**
 * Lightweight metadata record for a Mini Browser tab.
 * All Mini tabs multiplex onto a single GeckoView session to keep RAM usage flat.
 */
data class MiniBrowserTabItem(
    val id: String,
    val url: String = "",
    val title: String = "New Mini Tab",
    val isIncognito: Boolean = false,
    val isDesktopMode: Boolean = false
)

data class MiniBrowserUiState(
    val isSheetVisible: Boolean = false,
    val hasActiveSession: Boolean = false,
    val url: String = "",
    val title: String = "Mini Browser",
    val isIncognito: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isPinned: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isExpandedHeight: Boolean = false,
    val heightMode: MiniBrowserHeightMode = if (isExpandedHeight) {
        MiniBrowserHeightMode.TALL
    } else {
        MiniBrowserHeightMode.COMPACT
    },
    val findVisible: Boolean = false,
    val findQuery: String = "",
    val findMatchIndex: Int = 0,
    val findTotalMatches: Int = 0,
    val isBookmarked: Boolean = false,
    val miniTabs: List<MiniBrowserTabItem> = emptyList(),
    val activeMiniTabId: String = ""
)

sealed interface MiniWebCommand {
    data class LoadUrl(val url: String) : MiniWebCommand
    data object Reload : MiniWebCommand
    data object StopLoading : MiniWebCommand
    data object GoBack : MiniWebCommand
    data object GoForward : MiniWebCommand
    data class SetDesktopMode(val enabled: Boolean) : MiniWebCommand
    data class FindAll(val query: String) : MiniWebCommand
    data class FindNext(val forward: Boolean) : MiniWebCommand
    data object ClearFind : MiniWebCommand
    data object Destroy : MiniWebCommand
}
