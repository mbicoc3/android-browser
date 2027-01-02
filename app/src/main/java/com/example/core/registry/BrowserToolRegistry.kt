package com.example.core.registry

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.RestorePage
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VpnKey
import com.example.core.navigation.BrowserRoutes

/**
 * Central Registry of Orbit Browser modules & tools.
 * Start Page, Tools Sheet, and Tools Hub read from this registry so adding new tools
 * later requires only registering a BrowserFeatureModule and its composable destination.
 */
object BrowserToolRegistry {

    const val ACTION_FIND_IN_PAGE = "action_find_in_page"
    const val ACTION_TOGGLE_DESKTOP = "action_toggle_desktop"
    const val ACTION_SHARE_PAGE = "action_share_page"
    const val ACTION_TOGGLE_INCOGNITO = "action_toggle_incognito"
    const val ACTION_OPEN_MINI_BROWSER = "action_open_mini_browser"
    const val ACTION_READER_MODE = "action_reader_mode"
    const val ACTION_QR_CODE = "action_qr_code"

    private val builtInModules: List<BrowserFeatureModule> = listOf(
        BrowserFeatureModule(
            id = "bookmarks",
            title = "Bookmarks",
            subtitle = "Saved sites & folders",
            route = BrowserRoutes.BOOKMARKS,
            icon = Icons.Outlined.BookmarkBorder,
            category = ToolCategory.NAVIGATION
        ),
        BrowserFeatureModule(
            id = "image_collections",
            title = "Collections",
            subtitle = "Collected image URLs & previews",
            route = BrowserRoutes.IMAGE_COLLECTIONS,
            icon = Icons.Outlined.CollectionsBookmark,
            category = ToolCategory.NAVIGATION
        ),
        BrowserFeatureModule(
            id = "history",
            title = "History",
            subtitle = "Recent browsing timeline",
            route = BrowserRoutes.HISTORY,
            icon = Icons.Outlined.History,
            category = ToolCategory.NAVIGATION
        ),
        BrowserFeatureModule(
            id = "downloads",
            title = "Downloads",
            subtitle = "WorkManager background queue",
            route = BrowserRoutes.DOWNLOADS,
            icon = Icons.Outlined.Download,
            category = ToolCategory.NAVIGATION
        ),
        BrowserFeatureModule(
            id = "offline_pages",
            title = "Offline Pages",
            subtitle = "Saved web archives for offline reading",
            route = BrowserRoutes.OFFLINE_PAGES,
            icon = Icons.Outlined.DownloadForOffline,
            category = ToolCategory.NAVIGATION
        ),
        BrowserFeatureModule(
            id = "session_snapshots",
            title = "Snapshots",
            subtitle = "",
            route = BrowserRoutes.SESSION_SNAPSHOTS,
            icon = Icons.Outlined.RestorePage,
            category = ToolCategory.NAVIGATION
        ),
        BrowserFeatureModule(
            id = ACTION_OPEN_MINI_BROWSER,
            title = "Mini Browser",
            subtitle = "Multitask in floating bottom sheet",
            route = null,
            icon = Icons.Outlined.PictureInPictureAlt,
            category = ToolCategory.UTILITIES,
            badgeText = "MULTI"
        ),
        BrowserFeatureModule(
            id = "extensions",
            title = "Extensions",
            subtitle = "Firefox & local .xpi add-ons",
            route = BrowserRoutes.EXTENSIONS,
            icon = Icons.Outlined.Extension,
            category = ToolCategory.UTILITIES,
            badgeText = "XPI"
        ),
        BrowserFeatureModule(
            id = "shield",
            title = "Ad & Tracker Shield",
            subtitle = "EasyPrivacy, AdGuard & cosmetic CSS",
            route = BrowserRoutes.SHIELD,
            icon = Icons.Outlined.Shield,
            category = ToolCategory.PRIVACY,
            badgeText = "ABP"
        ),
        BrowserFeatureModule(
            id = "tabs",
            title = "Tabs",
            subtitle = "Manage standard & private tabs",
            route = BrowserRoutes.TABS,
            icon = Icons.Outlined.FilterNone,
            category = ToolCategory.NAVIGATION
        ),
        BrowserFeatureModule(
            id = "site_unblock",
            title = "Site Unblock",
            subtitle = "Free DoH + Anti-DPI bypass (No VPN)",
            route = BrowserRoutes.SETTINGS,
            icon = Icons.Outlined.Public,
            category = ToolCategory.PRIVACY,
            badgeText = "FREE"
        ),
        BrowserFeatureModule(
            id = "site_data",
            title = "Site Data",
            subtitle = "Cookies, storage, IndexedDB & cache",
            route = BrowserRoutes.SITE_DATA,
            icon = Icons.Outlined.Storage,
            category = ToolCategory.PRIVACY,
            badgeText = "DATA"
        ),
        BrowserFeatureModule(
            id = "sandboxes",
            title = "Sandboxes",
            subtitle = "Isolated site sessions & profiles",
            route = BrowserRoutes.SANDBOXES,
            icon = Icons.Outlined.Layers,
            category = ToolCategory.PRIVACY,
            badgeText = "ISO"
        ),
        BrowserFeatureModule(
            id = "passwords",
            title = "Passwords",
            subtitle = "Encrypted vault, autofill & Proton Pass",
            route = BrowserRoutes.PASSWORDS,
            icon = Icons.Outlined.VpnKey,
            category = ToolCategory.PRIVACY,
            badgeText = "VAULT"
        ),
        BrowserFeatureModule(
            id = "privacy_vault",
            title = "Privacy Vault",
            subtitle = "Android Keystore AES-GCM notes",
            route = BrowserRoutes.PRIVACY_VAULT,
            icon = Icons.Outlined.Lock,
            category = ToolCategory.PRIVACY,
            badgeText = "AES"
        ),
        BrowserFeatureModule(
            id = ACTION_TOGGLE_INCOGNITO,
            title = "Incognito Tab",
            subtitle = "Open ephemeral private session",
            route = null,
            icon = Icons.Outlined.VisibilityOff,
            category = ToolCategory.PRIVACY,
            isInPageAction = true
        ),
        BrowserFeatureModule(
            id = ACTION_FIND_IN_PAGE,
            title = "Find in Page",
            subtitle = "Search text on active page",
            route = null,
            icon = Icons.Outlined.FindInPage,
            category = ToolCategory.UTILITIES,
            isInPageAction = true
        ),
        BrowserFeatureModule(
            id = ACTION_TOGGLE_DESKTOP,
            title = "Desktop Site",
            subtitle = "Switch user-agent viewport",
            route = null,
            icon = Icons.Outlined.Laptop,
            category = ToolCategory.UTILITIES,
            isInPageAction = true
        ),
        BrowserFeatureModule(
            id = ACTION_SHARE_PAGE,
            title = "Share Link",
            subtitle = "Send active URL to apps",
            route = null,
            icon = Icons.Outlined.Share,
            category = ToolCategory.UTILITIES,
            isInPageAction = true
        ),
        BrowserFeatureModule(
            id = ACTION_READER_MODE,
            title = "Reader Mode",
            subtitle = "Distraction-free article view",
            route = null,
            icon = Icons.AutoMirrored.Outlined.MenuBook,
            category = ToolCategory.UTILITIES,
            isInPageAction = true
        ),
        BrowserFeatureModule(
            id = ACTION_QR_CODE,
            title = "QR Code",
            subtitle = "Scan or share page QR",
            route = null,
            icon = Icons.Outlined.QrCode2,
            category = ToolCategory.UTILITIES,
            badgeText = "QR"
        ),
        BrowserFeatureModule(
            id = "settings",
            title = "Settings",
            subtitle = "Engine, shield & DataStore prefs",
            route = BrowserRoutes.SETTINGS,
            icon = Icons.Outlined.Settings,
            category = ToolCategory.UTILITIES
        ),
        BrowserFeatureModule(
            id = "tools_hub",
            title = "All Modules",
            subtitle = "Browse registered Orbit tools",
            route = BrowserRoutes.TOOLS_HUB,
            icon = Icons.Outlined.Apps,
            category = ToolCategory.UTILITIES
        )
    )

    private val dynamicModules = mutableListOf<BrowserFeatureModule>()

    fun registerModule(module: BrowserFeatureModule) {
        if (builtInModules.none { it.id == module.id } && dynamicModules.none { it.id == module.id }) {
            dynamicModules.add(module)
        }
    }

    fun getAllModules(): List<BrowserFeatureModule> = builtInModules + dynamicModules

    fun getNavigationDestinations(): List<BrowserFeatureModule> =
        getAllModules().filter { it.route != null && it.id != "tools_hub" }

    private val quickSheetPriorityIds = listOf(
        "bookmarks",
        "history",
        "downloads",
        "tabs",
        ACTION_OPEN_MINI_BROWSER,
        "extensions",
        "passwords",
        "settings",
        ACTION_FIND_IN_PAGE,
        ACTION_READER_MODE,
        ACTION_QR_CODE,
        ACTION_TOGGLE_DESKTOP,
        ACTION_SHARE_PAGE,
        ACTION_TOGGLE_INCOGNITO,
        "offline_pages",
        "image_collections",
        "session_snapshots",
        "site_data",
        "shield",
        "site_unblock",
        "sandboxes",
        "privacy_vault",
        "tools_hub"
    )

    fun getQuickSheetTools(): List<BrowserFeatureModule> {
        val all = getAllModules()
        val byId = all.associateBy { it.id }
        val prioritized = quickSheetPriorityIds.mapNotNull { byId[it] }
        val remaining = all.filter { it.id !in quickSheetPriorityIds }
        return prioritized + remaining
    }

    fun getGroupedModules(): Map<ToolCategory, List<BrowserFeatureModule>> =
        getAllModules().groupBy { it.category }
}
