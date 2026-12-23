package com.example.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.network.DohProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

class BrowserPreferencesDataStore(context: Context) {

    private val appContext = context.applicationContext
    private val dataStore: DataStore<Preferences> = getOrCreateDataStore(appContext)
    @Volatile private var lastWallpapersRaw: String? = null
    @Volatile private var lastWallpapersParsed: List<String> = emptyList()
    @Volatile private var lastCollectionsRaw: String? = null
    @Volatile private var lastCollectionsParsed: List<String> = DEFAULT_SPEED_DIAL_COLLECTIONS

    val preferencesFlow: Flow<BrowserPreferences> = dataStore.data.map { prefs ->
        val rawWallpaper = prefs[KEY_START_WALLPAPER_URI].orEmpty()
        val activeWallpaper = if (isSupportedWallpaperValue(rawWallpaper)) {
            rawWallpaper.trim()
        } else {
            DEFAULT_START_WALLPAPER_URL
        }
        BrowserPreferences(
            themeMode = AppThemeMode.fromName(prefs[KEY_THEME_MODE]),
            startBackgroundMode = StartBackgroundMode.fromName(prefs[KEY_START_BG_MODE]),
            startWallpaperUri = activeWallpaper,
            recentWallpapers = parseRecentWallpapersCached(prefs[KEY_RECENT_WALLPAPERS]),
            searchEngine = SearchEngine.fromId(prefs[KEY_SEARCH_ENGINE]),
            homepageUrl = prefs[KEY_HOMEPAGE_URL] ?: UrlUtils.START_PAGE_URL,
            javaScriptEnabled = prefs[KEY_JAVASCRIPT_ENABLED] ?: true,
            blockTrackers = prefs[KEY_BLOCK_TRACKERS] ?: true,
            cosmeticFilteringEnabled = prefs[KEY_COSMETIC_FILTERING] ?: true,
            forceDarkWeb = prefs[KEY_FORCE_DARK_WEB] ?: false,
            desktopModeDefault = prefs[KEY_DESKTOP_MODE_DEFAULT] ?: false,
            clearHistoryOnExit = prefs[KEY_CLEAR_HISTORY_ON_EXIT] ?: false,
            tabViewMode = TabViewMode.fromName(prefs[KEY_TAB_VIEW_MODE]),
            tabPreviewEnabled = prefs[KEY_TAB_PREVIEW_ENABLED] ?: true,
            downloadFolderUri = prefs[KEY_DOWNLOAD_FOLDER_URI].orEmpty(),
            downloadFolderLabel = prefs[KEY_DOWNLOAD_FOLDER_LABEL] ?: DEFAULT_DOWNLOAD_FOLDER_LABEL,
            confirmBeforeDownload = prefs[KEY_CONFIRM_BEFORE_DOWNLOAD] ?: true,
            downloadChunkCount = (prefs[KEY_DOWNLOAD_CHUNK_COUNT] ?: 4).coerceIn(1, 8),
            downloadWifiOnly = prefs[KEY_DOWNLOAD_WIFI_ONLY] ?: false,
            lastShareComponent = prefs[KEY_LAST_SHARE_COMPONENT].orEmpty(),
            lastShareAppLabel = prefs[KEY_LAST_SHARE_APP_LABEL].orEmpty(),
            speedDialCollectionNames = parseCollectionNamesCached(prefs[KEY_SPEED_DIAL_COLLECTIONS]),
            dohProvider = DohProvider.fromId(prefs[KEY_DOH_PROVIDER]),
            siteUnblockMode = SiteUnblockMode.fromId(prefs[KEY_SITE_UNBLOCK_MODE]),
            hideBarsOnScroll = prefs[KEY_HIDE_BARS_ON_SCROLL] ?: true,
            notificationsEnabled = prefs[KEY_NOTIFICATIONS_ENABLED] ?: true,
            downloadNotificationsEnabled = prefs[KEY_DOWNLOAD_NOTIFICATIONS_ENABLED] ?: true,
            privateDownloadNotificationsEnabled = prefs[KEY_PRIVATE_DOWNLOAD_NOTIFICATIONS_ENABLED] ?: false,
            ramSaverEnabled = prefs[KEY_RAM_SAVER_ENABLED] ?: true,
            ramSaverLevel = RamSaverLevel.fromName(prefs[KEY_RAM_SAVER_LEVEL]),
            keepMobileSitesInBrowser = prefs[KEY_KEEP_MOBILE_SITES_IN_BROWSER] ?: true,
            shieldUpdateInterval = ShieldUpdateInterval.fromName(prefs[KEY_SHIELD_UPDATE_INTERVAL]),
            shieldSyncWifiOnly = prefs[KEY_SHIELD_SYNC_WIFI_ONLY] ?: true,
            shieldUseNativeRust = prefs[KEY_SHIELD_USE_NATIVE_RUST] ?: true,
            systemAutofillEnabled = prefs[KEY_SYSTEM_AUTOFILL_ENABLED] ?: true,
            systemAutofillInPrivateTabs = prefs[KEY_SYSTEM_AUTOFILL_IN_PRIVATE_TABS] ?: false,
            browserAutofillMode = BrowserAutofillMode.fromName(prefs[KEY_BROWSER_AUTOFILL_MODE]),
            httpsFirstMode = prefs[KEY_HTTPS_FIRST_MODE] ?: true
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setStartBackgroundMode(mode: StartBackgroundMode) {
        dataStore.edit { it[KEY_START_BG_MODE] = mode.name }
    }

    suspend fun setStartWallpaperUri(uri: String): Set<String> {
        val trimmed = uri.trim()
        if (trimmed.isNotEmpty() && !isSupportedWallpaperValue(trimmed)) {
            return emptySet()
        }
        var keepSet = emptySet<String>()
        dataStore.edit { prefs ->
            val resolved = trimmed.ifBlank { DEFAULT_START_WALLPAPER_URL }
            prefs[KEY_START_WALLPAPER_URI] = resolved
            val existing = parseRecentWallpapers(prefs[KEY_RECENT_WALLPAPERS])
            val isUserAdded = trimmed.isNotBlank() && !isBuiltInWallpaperUrl(resolved)
            val updatedRecents = if (isUserAdded) {
                (listOf(resolved) + existing.filterNot { it == resolved })
                    .take(MAX_RECENT_WALLPAPERS)
            } else {
                existing
            }
            prefs[KEY_RECENT_WALLPAPERS] = serializeRecentWallpapers(updatedRecents)
            keepSet = buildManagedWallpaperKeepSet(resolved, updatedRecents)
        }
        return keepSet
    }

    suspend fun removeRecentWallpaper(uri: String): Set<String> {
        val target = uri.trim()
        var keepSet = emptySet<String>()
        dataStore.edit { prefs ->
            val updatedRecents = parseRecentWallpapers(prefs[KEY_RECENT_WALLPAPERS])
                .filterNot { it == target }
            prefs[KEY_RECENT_WALLPAPERS] = serializeRecentWallpapers(updatedRecents)
            val currentActive = prefs[KEY_START_WALLPAPER_URI].orEmpty().trim()
            val nextActive = if (currentActive == target) {
                updatedRecents.firstOrNull() ?: DEFAULT_START_WALLPAPER_URL
            } else {
                currentActive.ifBlank { DEFAULT_START_WALLPAPER_URL }
            }
            prefs[KEY_START_WALLPAPER_URI] = nextActive
            keepSet = buildManagedWallpaperKeepSet(nextActive, updatedRecents)
        }
        return keepSet
    }

    suspend fun clearRecentWallpapers(): Set<String> {
        var keepSet = emptySet<String>()
        dataStore.edit { prefs ->
            prefs[KEY_RECENT_WALLPAPERS] = "[]"
            val currentActive = prefs[KEY_START_WALLPAPER_URI].orEmpty().trim()
            val nextActive = if (currentActive.startsWith("/")) {
                DEFAULT_START_WALLPAPER_URL
            } else {
                currentActive.ifBlank { DEFAULT_START_WALLPAPER_URL }
            }
            prefs[KEY_START_WALLPAPER_URI] = nextActive
            keepSet = buildManagedWallpaperKeepSet(nextActive, emptyList())
        }
        return keepSet
    }

    suspend fun setSearchEngine(engine: SearchEngine) {
        dataStore.edit { it[KEY_SEARCH_ENGINE] = engine.id }
    }

    suspend fun setHomepageUrl(url: String) {
        dataStore.edit {
            it[KEY_HOMEPAGE_URL] = url.ifBlank { UrlUtils.START_PAGE_URL }
        }
    }

    suspend fun setJavaScriptEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_JAVASCRIPT_ENABLED] = enabled }
    }

    suspend fun setBlockTrackers(enabled: Boolean) {
        dataStore.edit { it[KEY_BLOCK_TRACKERS] = enabled }
    }

    suspend fun setCosmeticFilteringEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_COSMETIC_FILTERING] = enabled }
    }

    suspend fun setForceDarkWeb(enabled: Boolean) {
        dataStore.edit { it[KEY_FORCE_DARK_WEB] = enabled }
    }

    suspend fun setDesktopModeDefault(enabled: Boolean) {
        dataStore.edit { it[KEY_DESKTOP_MODE_DEFAULT] = enabled }
    }

    suspend fun setClearHistoryOnExit(enabled: Boolean) {
        dataStore.edit { it[KEY_CLEAR_HISTORY_ON_EXIT] = enabled }
    }

    suspend fun setTabViewMode(mode: TabViewMode) {
        dataStore.edit { it[KEY_TAB_VIEW_MODE] = mode.name }
    }

    suspend fun setTabPreviewEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_TAB_PREVIEW_ENABLED] = enabled }
    }

    suspend fun setDownloadFolder(uri: String, label: String) {
        dataStore.edit {
            it[KEY_DOWNLOAD_FOLDER_URI] = uri
            it[KEY_DOWNLOAD_FOLDER_LABEL] = label.ifBlank { DEFAULT_DOWNLOAD_FOLDER_LABEL }
        }
    }

    suspend fun resetDownloadFolder() {
        dataStore.edit {
            it[KEY_DOWNLOAD_FOLDER_URI] = ""
            it[KEY_DOWNLOAD_FOLDER_LABEL] = DEFAULT_DOWNLOAD_FOLDER_LABEL
        }
    }

    suspend fun setConfirmBeforeDownload(enabled: Boolean) {
        dataStore.edit { it[KEY_CONFIRM_BEFORE_DOWNLOAD] = enabled }
    }

    suspend fun setDownloadChunkCount(chunks: Int) {
        dataStore.edit { it[KEY_DOWNLOAD_CHUNK_COUNT] = chunks.coerceIn(1, 8) }
    }

    suspend fun setDownloadWifiOnly(wifiOnly: Boolean) {
        dataStore.edit { it[KEY_DOWNLOAD_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setLastShareTarget(componentFlatten: String, appLabel: String) {
        dataStore.edit {
            it[KEY_LAST_SHARE_COMPONENT] = componentFlatten
            it[KEY_LAST_SHARE_APP_LABEL] = appLabel
        }
    }

    suspend fun setSpeedDialCollectionName(index: Int, name: String) {
        if (index !in DEFAULT_SPEED_DIAL_COLLECTIONS.indices) return
        val clean = name.replace("|", " ").trim().take(20)
            .ifBlank { DEFAULT_SPEED_DIAL_COLLECTIONS[index] }
        dataStore.edit { prefs ->
            val current = parseCollectionNames(prefs[KEY_SPEED_DIAL_COLLECTIONS]).toMutableList()
            current[index] = clean
            prefs[KEY_SPEED_DIAL_COLLECTIONS] = current.joinToString("|")
        }
    }

    suspend fun setDohProvider(provider: DohProvider) {
        dataStore.edit { it[KEY_DOH_PROVIDER] = provider.id }
    }

    suspend fun setSiteUnblockMode(mode: SiteUnblockMode) {
        dataStore.edit { it[KEY_SITE_UNBLOCK_MODE] = mode.id }
    }

    suspend fun setHideBarsOnScroll(enabled: Boolean) {
        dataStore.edit { it[KEY_HIDE_BARS_ON_SCROLL] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setDownloadNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_DOWNLOAD_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setPrivateDownloadNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_PRIVATE_DOWNLOAD_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setRamSaverEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_RAM_SAVER_ENABLED] = enabled }
    }

    suspend fun setRamSaverLevel(level: RamSaverLevel) {
        dataStore.edit { it[KEY_RAM_SAVER_LEVEL] = level.name }
    }

    suspend fun setKeepMobileSitesInBrowser(enabled: Boolean) {
        dataStore.edit { it[KEY_KEEP_MOBILE_SITES_IN_BROWSER] = enabled }
    }

    suspend fun setShieldUpdateInterval(interval: ShieldUpdateInterval) {
        dataStore.edit { it[KEY_SHIELD_UPDATE_INTERVAL] = interval.name }
    }

    suspend fun setShieldSyncWifiOnly(wifiOnly: Boolean) {
        dataStore.edit { it[KEY_SHIELD_SYNC_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setShieldUseNativeRust(enabled: Boolean) {
        dataStore.edit { it[KEY_SHIELD_USE_NATIVE_RUST] = enabled }
    }

    suspend fun setSystemAutofillEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SYSTEM_AUTOFILL_ENABLED] = enabled }
    }

    suspend fun setSystemAutofillInPrivateTabs(enabled: Boolean) {
        dataStore.edit { it[KEY_SYSTEM_AUTOFILL_IN_PRIVATE_TABS] = enabled }
    }

    suspend fun setBrowserAutofillMode(mode: BrowserAutofillMode) {
        dataStore.edit { it[KEY_BROWSER_AUTOFILL_MODE] = mode.name }
    }

    suspend fun setHttpsFirstMode(enabled: Boolean) {
        dataStore.edit { it[KEY_HTTPS_FIRST_MODE] = enabled }
    }

    private fun parseRecentWallpapersCached(raw: String?): List<String> {
        if (raw == lastWallpapersRaw) return lastWallpapersParsed
        val parsed = parseRecentWallpapers(raw)
        lastWallpapersRaw = raw
        lastWallpapersParsed = parsed
        return parsed
    }

    private fun parseCollectionNamesCached(raw: String?): List<String> {
        if (raw == lastCollectionsRaw) return lastCollectionsParsed
        val parsed = parseCollectionNames(raw)
        lastCollectionsRaw = raw
        lastCollectionsParsed = parsed
        return parsed
    }

    private fun parseCollectionNames(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return DEFAULT_SPEED_DIAL_COLLECTIONS
        val parts = raw.split("|")
        return DEFAULT_SPEED_DIAL_COLLECTIONS.mapIndexed { idx, fallback ->
            parts.getOrNull(idx)?.trim()?.takeIf { it.isNotBlank() } ?: fallback
        }
    }

    companion object {
        const val DEFAULT_DOWNLOAD_FOLDER_LABEL = "Downloads (Default)"
        private const val DATASTORE_FILE_NAME = "orbit_browser_settings"
        private val storeInstances = ConcurrentHashMap<String, DataStore<Preferences>>()

        private fun getOrCreateDataStore(appContext: Context): DataStore<Preferences> {
            val file = appContext.preferencesDataStoreFile(DATASTORE_FILE_NAME)
            val key = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            return storeInstances.computeIfAbsent(key) {
                PreferenceDataStoreFactory.create(produceFile = { file })
            }
        }
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_START_BG_MODE = stringPreferencesKey("start_bg_mode")
        private val KEY_START_WALLPAPER_URI = stringPreferencesKey("start_wallpaper_uri")
        private val KEY_RECENT_WALLPAPERS = stringPreferencesKey("recent_wallpapers")
        private val KEY_SEARCH_ENGINE = stringPreferencesKey("search_engine")
        private val KEY_HOMEPAGE_URL = stringPreferencesKey("homepage_url")
        private val KEY_JAVASCRIPT_ENABLED = booleanPreferencesKey("javascript_enabled")
        private val KEY_BLOCK_TRACKERS = booleanPreferencesKey("block_trackers")
        private val KEY_COSMETIC_FILTERING = booleanPreferencesKey("cosmetic_filtering")
        private val KEY_FORCE_DARK_WEB = booleanPreferencesKey("force_dark_web")
        private val KEY_DESKTOP_MODE_DEFAULT = booleanPreferencesKey("desktop_mode_default")
        private val KEY_CLEAR_HISTORY_ON_EXIT = booleanPreferencesKey("clear_history_on_exit")
        private val KEY_TAB_VIEW_MODE = stringPreferencesKey("tab_view_mode")
        private val KEY_TAB_PREVIEW_ENABLED = booleanPreferencesKey("tab_preview_enabled")
        private val KEY_DOWNLOAD_FOLDER_URI = stringPreferencesKey("download_folder_uri")
        private val KEY_DOWNLOAD_FOLDER_LABEL = stringPreferencesKey("download_folder_label")
        private val KEY_CONFIRM_BEFORE_DOWNLOAD = booleanPreferencesKey("confirm_before_download")
        private val KEY_DOWNLOAD_CHUNK_COUNT = intPreferencesKey("download_chunk_count")
        private val KEY_DOWNLOAD_WIFI_ONLY = booleanPreferencesKey("download_wifi_only")
        private val KEY_LAST_SHARE_COMPONENT = stringPreferencesKey("last_share_component")
        private val KEY_LAST_SHARE_APP_LABEL = stringPreferencesKey("last_share_app_label")
        private val KEY_SPEED_DIAL_COLLECTIONS = stringPreferencesKey("speed_dial_collections")
        private val KEY_DOH_PROVIDER = stringPreferencesKey("doh_provider")
        private val KEY_SITE_UNBLOCK_MODE = stringPreferencesKey("site_unblock_mode")
        private val KEY_HIDE_BARS_ON_SCROLL = booleanPreferencesKey("hide_bars_on_scroll")
        private val KEY_NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        private val KEY_DOWNLOAD_NOTIFICATIONS_ENABLED = booleanPreferencesKey("download_notifications_enabled")
        private val KEY_PRIVATE_DOWNLOAD_NOTIFICATIONS_ENABLED = booleanPreferencesKey("private_download_notifications_enabled")
        private val KEY_RAM_SAVER_ENABLED = booleanPreferencesKey("ram_saver_enabled")
        private val KEY_RAM_SAVER_LEVEL = stringPreferencesKey("ram_saver_level")
        private val KEY_KEEP_MOBILE_SITES_IN_BROWSER = booleanPreferencesKey("keep_mobile_sites_in_browser")
        private val KEY_SHIELD_UPDATE_INTERVAL = stringPreferencesKey("shield_update_interval")
        private val KEY_SHIELD_SYNC_WIFI_ONLY = booleanPreferencesKey("shield_sync_wifi_only")
        private val KEY_SHIELD_USE_NATIVE_RUST = booleanPreferencesKey("shield_use_native_rust")
        private val KEY_SYSTEM_AUTOFILL_ENABLED = booleanPreferencesKey("system_autofill_enabled")
        private val KEY_SYSTEM_AUTOFILL_IN_PRIVATE_TABS = booleanPreferencesKey("system_autofill_in_private_tabs")
        private val KEY_BROWSER_AUTOFILL_MODE = stringPreferencesKey("browser_autofill_mode")
        private val KEY_HTTPS_FIRST_MODE = booleanPreferencesKey("https_first_mode")

        internal fun parseRecentWallpapers(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            val result = ArrayList<String>(array.length())
            val seen = HashSet<String>()
            for (idx in 0 until array.length()) {
                val item = array.optString(idx).trim()
                if (isSupportedWallpaperValue(item) && !isBuiltInWallpaperUrl(item) && seen.add(item)) {
                    result += item
                    if (result.size >= MAX_RECENT_WALLPAPERS) break
                }
            }
            return result
        }

        internal fun serializeRecentWallpapers(items: List<String>): String {
            val array = JSONArray()
            items.asSequence()
                .map { it.trim() }
                .filter { isSupportedWallpaperValue(it) && !isBuiltInWallpaperUrl(it) }
                .distinct()
                .take(MAX_RECENT_WALLPAPERS)
                .forEach { array.put(it) }
            return array.toString()
        }

        internal fun buildManagedWallpaperKeepSet(
            activeUri: String,
            recentUris: List<String>
        ): Set<String> {
            return (listOf(activeUri) + recentUris)
                .map { it.trim() }
                .filter { it.startsWith("/") }
                .toSet()
        }
    }
}
