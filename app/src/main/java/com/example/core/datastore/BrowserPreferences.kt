package com.example.core.datastore

import androidx.compose.runtime.Immutable

import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.network.DohProvider

/**
 * Default Start Page background image URL.
 * Change this constant to manually update the default Start Page wallpaper image.
 */
const val DEFAULT_START_WALLPAPER_URL =
    "https://i.pinimg.com/1200x/ef/95/33/ef95331c8eed8c1d1513390b6572d2dc.jpg"

const val MAX_RECENT_WALLPAPERS = 8

data class BuiltInWallpaperPreset(
    val id: String,
    val imageUrl: String
)

val BUILT_IN_WALLPAPERS: List<BuiltInWallpaperPreset> = listOf(
    BuiltInWallpaperPreset(
        id = "default",
        imageUrl = DEFAULT_START_WALLPAPER_URL
    ),
    BuiltInWallpaperPreset(
        id = "alpine",
        imageUrl = "https://i.pinimg.com/736x/26/e6/d8/26e6d8bf62508660a2afb2871e7fa6b0.jpg"
    ),
    BuiltInWallpaperPreset(
        id = "aurora",
        imageUrl = "https://i.pinimg.com/1200x/c2/d7/91/c2d7915358345275aafa93256c0469e9.jpg"
    ),
    BuiltInWallpaperPreset(
        id = "galaxy",
        imageUrl = "https://i.pinimg.com/736x/96/20/fd/9620fd38fc1f695862f2c5be4ed86df2.jpg"
    ),
    BuiltInWallpaperPreset(
        id = "ocean",
        imageUrl = "https://i.pinimg.com/1200x/64/ab/81/64ab81575a515da204ea21ddf5bd34df.jpg"
    ),
    BuiltInWallpaperPreset(
        id = "falls",
        imageUrl = "https://i.pinimg.com/736x/6f/29/12/6f29129e807e4adb02a84ab03bd6f635.jpg"
    ),
    BuiltInWallpaperPreset(
        id = "dunes",
        imageUrl = "https://i.pinimg.com/1200x/8d/00/86/8d0086e45bde76bab3bcf75b604067cf.jpg"
    ),
    BuiltInWallpaperPreset(
        id = "horizon",
        imageUrl = "https://i.pinimg.com/736x/2f/95/01/2f95015b24f772bccd30daafd2ca55e7.jpg"
    )
)

val BUILT_IN_WALLPAPER_URLS: Set<String> = BUILT_IN_WALLPAPERS.mapTo(HashSet()) { it.imageUrl }

fun isBuiltInWallpaperUrl(raw: String): Boolean = raw.trim() in BUILT_IN_WALLPAPER_URLS

fun isSupportedWallpaperValue(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.startsWith("data:", ignoreCase = true)) return false
    if (trimmed.startsWith("/")) return true
    val isHttp = trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)
    return isHttp && !trimmed.any { it.isWhitespace() } && trimmed.substringAfter("://").isNotBlank()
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

enum class RamSaverLevel(
    val displayName: String,
    val maxLiveTabs: Int,
    val autoSleepTimeoutMs: Long,
    val summary: String
) {
    GENTLE(
        displayName = "Gentle",
        maxLiveTabs = 8,
        autoSleepTimeoutMs = 30 * 60_000L,
        summary = "Up to 8 live tabs · 30 min idle"
    ),
    BALANCED(
        displayName = "Balanced",
        maxLiveTabs = 5,
        autoSleepTimeoutMs = 10 * 60_000L,
        summary = "Up to 5 live tabs · 10 min idle"
    ),
    AGGRESSIVE(
        displayName = "Maximum",
        maxLiveTabs = 2,
        autoSleepTimeoutMs = 2 * 60_000L,
        summary = "Up to 2 live tabs · 2 min idle"
    );

    companion object {
        fun fromName(value: String?): RamSaverLevel =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: BALANCED
    }
}

enum class ShieldUpdateInterval(
    val days: Int,
    val displayName: String,
    val shortLabel: String
) {
    DAILY(days = 1, displayName = "Every day", shortLabel = "1d"),
    EVERY_3_DAYS(days = 3, displayName = "Every 3 days", shortLabel = "3d"),
    WEEKLY(days = 7, displayName = "Every 7 days", shortLabel = "7d"),
    BIWEEKLY(days = 14, displayName = "Every 14 days", shortLabel = "14d"),
    MONTHLY(days = 30, displayName = "Every 30 days", shortLabel = "30d"),
    MANUAL_ONLY(days = 0, displayName = "Manual only", shortLabel = "Manual");

    companion object {
        fun fromName(value: String?): ShieldUpdateInterval =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: WEEKLY

        fun fromDays(days: Int): ShieldUpdateInterval =
            entries.firstOrNull { it.days == days } ?: WEEKLY
    }
}

enum class SiteUnblockMode(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String
) {
    OFF(
        id = "off",
        displayName = "Off (Standard Network)",
        shortLabel = "Off",
        subtitle = "Use default ISP / standard GeckoView networking"
    ),
    DOH_ONLY(
        id = "doh_only",
        displayName = "Encrypted DNS (DoH)",
        shortLabel = "DoH",
        subtitle = "Bypass ISP DNS blocks inside GeckoView (TRR) without packet splitting"
    ),
    DOH_AND_DPI(
        id = "doh_and_dpi",
        displayName = "Full Unblock (DoH + Anti-DPI)",
        shortLabel = "DoH+DPI",
        subtitle = "Bypass DNS blocks & split TLS SNI / HTTP Host to beat ISP DPI"
    );

    val isEnabled: Boolean
        get() = this != OFF

    companion object {
        fun fromId(id: String?): SiteUnblockMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DOH_AND_DPI
    }
}

enum class BrowserAutofillMode(
    val displayName: String,
    val shortLabel: String,
    val subtitle: String
) {
    SMART(
        displayName = "Smart Hybrid",
        shortLabel = "Smart",
        subtitle = "Prefer OS Autofill when Orbit Vault has no saved logins for the site"
    ),
    SYSTEM_ONLY(
        displayName = "System Autofill Only",
        shortLabel = "System",
        subtitle = "Always let your Android Autofill provider handle logins and saves"
    ),
    ORBIT_VAULT_FIRST(
        displayName = "Orbit Vault First",
        shortLabel = "Orbit Vault",
        subtitle = "Show Orbit Vault prompt on every login form before OS Autofill"
    );

    companion object {
        fun fromName(value: String?): BrowserAutofillMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: SMART
    }
}

val DEFAULT_SPEED_DIAL_COLLECTIONS = listOf("Quick Access", "Work & Dev", "Media & Social", "Saved")

@Immutable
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
    val siteUnblockMode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI,
    val hideBarsOnScroll: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val downloadNotificationsEnabled: Boolean = true,
    val privateDownloadNotificationsEnabled: Boolean = false,
    val ramSaverEnabled: Boolean = true,
    val ramSaverLevel: RamSaverLevel = RamSaverLevel.BALANCED,
    val keepMobileSitesInBrowser: Boolean = true,
    val shieldUpdateInterval: ShieldUpdateInterval = ShieldUpdateInterval.WEEKLY,
    val shieldSyncWifiOnly: Boolean = true,
    val shieldUseNativeRust: Boolean = true,
    val systemAutofillEnabled: Boolean = true,
    val systemAutofillInPrivateTabs: Boolean = false,
    val browserAutofillMode: BrowserAutofillMode = BrowserAutofillMode.SMART,
    val httpsFirstMode: Boolean = true
)
