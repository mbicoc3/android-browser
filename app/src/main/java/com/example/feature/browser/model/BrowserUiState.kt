package com.example.feature.browser.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.example.core.common.FormatUtils
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.ui.theme.DEFAULT_TAB_GROUP_COLOR_HEX
import com.example.core.ui.theme.OrbitSpeedDialFallbackBg
import com.example.feature.sandbox.model.SandboxModel
import java.util.UUID

@Immutable
data class DirectImageInfo(
    val url: String,
    val width: Int,
    val height: Int,
    val mimeType: String = "image/*",
    val fileSizeBytes: Long? = null
) {
    val hasValidDimensions: Boolean
        get() = width > 0 && height > 0

    val hasFileSize: Boolean
        get() = fileSizeBytes != null && fileSizeBytes > 0L

    val dimensionLabel: String
        get() = if (hasValidDimensions) "${width}×${height}" else "Image"

    val fileSizeLabel: String?
        get() = fileSizeBytes?.takeIf { it > 0L }?.let { FormatUtils.formatByteSize(it) }

    val compactBadgeLabel: String
        get() = when {
            hasValidDimensions && fileSizeLabel != null -> "$dimensionLabel · $fileSizeLabel"
            fileSizeLabel != null -> "Image · $fileSizeLabel"
            else -> dimensionLabel
        }
}

@Immutable
data class OmniboxLocalMatch(
    val title: String,
    val url: String,
    val isBookmark: Boolean,
    val isShortcut: Boolean = false
)

@Immutable
data class BrowserTabModel(
    val id: String,
    val title: String = "Start Page",
    val url: String = UrlUtils.START_PAGE_URL,
    val isIncognito: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val blockedTrackersCount: Int = 0,
    val directImage: DirectImageInfo? = null,
    val sandboxId: String? = null,
    val sandboxName: String? = null,
    val sandboxProfileName: String? = null,
    val sandboxColorHex: Long? = null,
    val groupId: String? = null,
    val backToWebUrl: String? = null,
    val backToWebTitle: String? = null,
    val backToWebCanGoBack: Boolean = false,
    val backToWebCanGoForward: Boolean = false,
    val forwardToWebUrl: String? = null,
    val forwardToWebTitle: String? = null,
    val forwardToWebCanGoForward: Boolean = false,
    val forwardToStartPage: Boolean = false,
    val isSleeping: Boolean = false,
    val lastActiveAt: Long = System.currentTimeMillis()
)

@Immutable
data class TabGroupModel(
    val id: String,
    val title: String,
    val colorHex: Long = DEFAULT_TAB_GROUP_COLOR_HEX,
    val isCollapsed: Boolean = false,
    val isIncognito: Boolean = false,
    val position: Int = 0
)

@Immutable
data class SpeedDialShortcut(
    val id: Long = 0L,
    val title: String,
    val url: String,
    val shortBadge: String,
    val accentColor: Color,
    val iconPath: String = "",
    val iconUpdatedAt: Long = 0L,
    val collectionIndex: Int = 0,
    val containerColor: Color = OrbitSpeedDialFallbackBg
)

sealed interface WebCommand {
    data class LoadUrl(val tabId: String, val url: String) : WebCommand
    data class Reload(val tabId: String, val bypassCache: Boolean = false) : WebCommand
    data class StopLoading(val tabId: String) : WebCommand
    data class GoBack(val tabId: String) : WebCommand
    data class GoForward(val tabId: String) : WebCommand
    data class FindAll(val tabId: String, val query: String) : WebCommand
    data class FindNext(val tabId: String, val forward: Boolean) : WebCommand
    data class ClearMatches(val tabId: String) : WebCommand
    data class HibernateTab(val tabId: String) : WebCommand
    data class DestroyTab(val tabId: String) : WebCommand
}

@Immutable
data class BlockedSiteHint(
    val tabId: String,
    val url: String,
    val errorCode: Int,
    val description: String
)

@Immutable
data class ClosedTabRecord(
    val id: String = UUID.randomUUID().toString(),
    val tab: BrowserTabModel,
    val closedIndex: Int,
    val closedAt: Long = System.currentTimeMillis()
)

@Immutable
data class ClosedTabUndoEvent(
    val eventId: Long,
    val recordIds: List<String>,
    val count: Int,
    val title: String
)

@Immutable
data class BrowserUiState(
    val tabs: List<BrowserTabModel> = emptyList(),
    val tabGroups: List<TabGroupModel> = emptyList(),
    val activeTabId: String = "",
    val omniboxText: String = "",
    val isOmniboxFocused: Boolean = false,
    val omniboxCursorEndRequestId: Int = 0,
    val suggestions: List<String> = emptyList(),
    val localMatches: List<OmniboxLocalMatch> = emptyList(),
    val speedDialItems: List<SpeedDialShortcut> = emptyList(),
    val sandboxes: List<SandboxModel> = emptyList(),
    val isCurrentUrlBookmarked: Boolean = false,
    val findInPageVisible: Boolean = false,
    val findInPageQuery: String = "",
    val findMatchIndex: Int = 0,
    val findTotalMatches: Int = 0,
    val blockedSiteHint: BlockedSiteHint? = null,
    val recentlyClosedTabs: List<ClosedTabRecord> = emptyList(),
    val lastClosedUndoEvent: ClosedTabUndoEvent? = null,
    val miniBrowser: MiniBrowserUiState = MiniBrowserUiState(),
    val preferences: BrowserPreferences = BrowserPreferences(),
    val statusBanner: String? = null
) {
    val activeTab: BrowserTabModel?
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
}
