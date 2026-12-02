package com.example.core.datastore

import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.network.DohProvider

/**
 * Default Start Page background image URL.
 * Change this constant to manually update the default Start Page wallpaper image.
 */
const val DEFAULT_START_WALLPAPER_URL =
    "https://i.pinimg.com/1200x/8d/00/86/8d0086e45bde76bab3bcf75b604067cf.jpg"

const val MAX_RECENT_WALLPAPERS = 8

data class BuiltInWallpaperPreset(
    val id: String,
    val label: String,
    val imageUrl: String
)

val BUILT_IN_WALLPAPERS: List<BuiltInWallpaperPreset> = listOf(
    BuiltInWallpaperPreset(
        id = "default",
        label = "Default",
        imageUrl = DEFAULT_START_WALLPAPER_URL
    ),
    BuiltInWallpaperPreset(
        id = "alpine",
        label = "Alpine",
        imageUrl = "https://images.unsplash.com/photo-1506744038136-46273834b3fb?auto=format&fit=crop&w=1440&q=85"
    ),
    BuiltInWallpaperPreset(
        id = "aurora",
        label = "Aurora",
        imageUrl = "https://images.unsplash.com/photo-1531366936337-7c912a4589a7?auto=format&fit=crop&w=1440&q=85"
    ),
    BuiltInWallpaperPreset(
        id = "galaxy",
        label = "Galaxy",
        imageUrl = "https://images.unsplash.com/photo-1506703719100-a0f3a48c0f86?auto=format&fit=crop&w=1440&q=85"
    ),
    BuiltInWallpaperPreset(
        id = "ocean",
        label = "Ocean",
        imageUrl = "https://images.unsplash.com/photo-1507525428034-b723cf961d3e?auto=format&fit=crop&w=1440&q=85"
    ),
    BuiltInWallpaperPreset(
        id = "falls",
        label = "Falls",
        imageUrl = "https://images.unsplash.com/photo-1433086966358-54859d0ed716?auto=format&fit=crop&w=1440&q=85"
    ),
    BuiltInWallpaperPreset(
        id = "dunes",
        label = "Dunes",
        imageUrl = "https://images.unsplash.com/photo-1509316975850-ff9c5deb0cd9?auto=format&fit=crop&w=1440&q=85"
    ),
    BuiltInWallpaperPreset(
        id = "horizon",
        label = "Horizon",
        imageUrl = "https://images.unsplash.com/photo-1508710285745-edc8137d6b5b?auto=format&fit=crop&w=1440&q=85"
    )
)

val BUILT_IN_WALLPAPER_URLS: Set<String> = BUILT_IN_WALLPAPERS.mapTo(HashSet()) { it.imageUrl }

fun isBuiltInWallpaperUrl(raw: String): Boolean = raw.trim() in BUILT_IN_WALLPAPER_URLS

fun isSupportedWallpaperValue(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.startsWith("data:", ignoreCase = true)) return false
    return trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("/")
}

enum class AppThemeMode(val displayName: String) {
    LIGHT("Light"),
    DARK("Dark"),
    SYSTEM("System Default");

    companion object {
        fun fromName(value: String?): AppThemeMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: LIGHT
    }
}

enum class StartBackgroundMode(val displayName: String) {
    SOLID("Solid Color"),
    IMAGE("Image Background");

    companion object {
        fun fromName(value: String?): StartBackgroundMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: IMAGE
    }
}

enum class TabViewMode(val displayName: String) {
    CARD("Card View"),
    LIST("List View");

    companion object {
        fun fromName(value: String?): TabViewMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: CARD
    }
}

val DEFAULT_SPEED_DIAL_COLLECTIONS = listOf("Quick Access", "Work & Dev", "Media & Social", "Saved")

data class BrowserPreferences(
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val startBackgroundMode: StartBackgroundMode = StartBackgroundMode.IMAGE,
    val startWallpaperUri: String = DEFAULT_START_WALLPAPER_URL,
    val recentWallpapers: List<String> = emptyList(),
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val homepageUrl: String = UrlUtils.START_PAGE_URL,
    val javaScriptEnabled: Boolean = true,
    val blockTrackers: Boolean = true,
    val cosmeticFilteringEnabled: Boolean = true,
    val forceDarkWeb: Boolean = false,
    val desktopModeDefault: Boolean = false,
    val clearHistoryOnExit: Boolean = false,
    val tabViewMode: TabViewMode = TabViewMode.CARD,
    val tabPreviewEnabled: Boolean = true,
    val downloadFolderUri: String = "",
    val downloadFolderLabel: String = "Downloads (Default)",
    val confirmBeforeDownload: Boolean = true,
    val downloadChunkCount: Int = 4,
    val downloadWifiOnly: Boolean = false,
    val lastShareComponent: String = "",
    val lastShareAppLabel: String = "",
    val speedDialCollectionNames: List<String> = DEFAULT_SPEED_DIAL_COLLECTIONS,
    val dohProvider: DohProvider = DohProvider.CLOUDFLARE,
    val hideBarsOnScroll: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val downloadNotificationsEnabled: Boolean = true,
    val privateDownloadNotificationsEnabled: Boolean = false
)
