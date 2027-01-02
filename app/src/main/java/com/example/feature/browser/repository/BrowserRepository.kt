package com.example.feature.browser.repository

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.database.dao.BrowserTabDao
import com.example.core.database.dao.SiteRecordDao
import com.example.core.database.dao.SpeedDialDao
import com.example.core.database.dao.TabGroupDao
import com.example.core.database.entity.BrowserTabEntity
import com.example.core.database.entity.SiteRecordEntity
import com.example.core.database.entity.SpeedDialEntity
import com.example.core.database.entity.TabGroupEntity
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.network.FaviconExtractor
import com.example.core.network.FaviconHtmlParser
import com.example.core.network.SearchSuggestionApi
import com.example.core.ui.theme.OrbitPresetHexes
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.OmniboxLocalMatch
import com.example.feature.browser.model.SpeedDialShortcut
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class BrowserRepository(
    private val appContext: Context,
    private val tabDao: BrowserTabDao,
    private val speedDialDao: SpeedDialDao,
    private val siteRecordDao: SiteRecordDao,
    private val bookmarkRepository: BookmarkRepository,
    private val historyRepository: HistoryRepository,
    private val downloadRepository: DownloadRepository,
    private val preferencesDataStore: BrowserPreferencesDataStore,
    private val suggestionApi: SearchSuggestionApi,
    private val faviconExtractor: FaviconExtractor,
    private val tabGroupDao: TabGroupDao? = null,
    private val runInTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() }
) {
    val preferencesFlow: Flow<BrowserPreferences> = preferencesDataStore.preferencesFlow
    private val inFlightIconIds = ConcurrentHashMap.newKeySet<Long>()
    private val attemptedHosts = ConcurrentHashMap.newKeySet<String>()
    private val iconCacheRevision = MutableStateFlow(0L)
    private val tabWriteMutex = Mutex()
    private val siteWriteMutex = Mutex()

    fun observeSpeedDial(): Flow<List<SpeedDialShortcut>> =
        combine(speedDialDao.observeAll(), iconCacheRevision) { entities, revision ->
            entities.map { entity ->
                val validFile = entity.iconPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() && it.length() > 100L }
                val validIconPath = validFile?.absolutePath.orEmpty()
                val iconVersion = if (validFile != null) (validFile.lastModified() xor revision) else 0L
                SpeedDialShortcut(
                    id = entity.id,
                    title = entity.title,
                    url = entity.url,
                    shortBadge = FaviconHtmlParser.extractFirstLetterBadge(entity.title, entity.url),
                    accentColor = Color(entity.accentColorHex),
                    iconPath = validIconPath,
                    iconUpdatedAt = iconVersion,
                    collectionIndex = entity.collectionIndex.coerceIn(0, 3)
                )
            }
        }.flowOn(Dispatchers.IO)

    suspend fun ensureDefaultSpeedDial() {
        if (speedDialDao.count() == 0) {
            val defaults = listOf(
                SpeedDialEntity(title = "DuckDuckGo", url = "https://duckduckgo.com", shortBadge = "D", accentColorHex = OrbitPresetHexes.Orange, position = 0, collectionIndex = 0),
                SpeedDialEntity(title = "Wikipedia", url = "https://en.wikipedia.org", shortBadge = "W", accentColorHex = OrbitPresetHexes.Cyan, position = 1, collectionIndex = 0),
                SpeedDialEntity(title = "GitHub", url = "https://github.com", shortBadge = "G", accentColorHex = OrbitPresetHexes.Indigo, position = 2, collectionIndex = 0),
                SpeedDialEntity(title = "Android Dev", url = "https://developer.android.com", shortBadge = "A", accentColorHex = OrbitPresetHexes.Emerald, position = 3, collectionIndex = 0),
                SpeedDialEntity(title = "MDN Docs", url = "https://developer.mozilla.org", shortBadge = "M", accentColorHex = OrbitPresetHexes.Blue, position = 4, collectionIndex = 0),
                SpeedDialEntity(title = "Pinterest", url = "https://www.pinterest.com", shortBadge = "P", accentColorHex = OrbitPresetHexes.PinterestRed, position = 5, collectionIndex = 0),
                SpeedDialEntity(title = "Notion", url = "https://www.notion.so", shortBadge = "N", accentColorHex = OrbitPresetHexes.Sky, position = 6, collectionIndex = 0),
                SpeedDialEntity(title = "Hacker News", url = "https://news.ycombinator.com", shortBadge = "H", accentColorHex = OrbitPresetHexes.Amber, position = 7, collectionIndex = 0)
            )
            speedDialDao.insertAll(defaults)
        }
    }

    suspend fun syncMissingShortcutIcons() = withContext(Dispatchers.IO) {
        supervisorScope {
            val items = speedDialDao.getAllSnapshot()
            val semaphore = Semaphore(4)
            var updatedCachedAny = false
            items.forEach { entity ->
                val hasFile = entity.iconPath.isNotBlank() && File(entity.iconPath).exists()
                if (hasFile) return@forEach
                val host = UrlUtils.extractHost(entity.url).lowercase()
                if (host.isBlank()) return@forEach
                val cached = faviconExtractor.getCachedIconPathIfValid(appContext, entity.url)
                if (cached != null) {
                    speedDialDao.updateIconPath(entity.id, cached)
                    updatedCachedAny = true
                    return@forEach
                }
                if (!attemptedHosts.add(host) || !inFlightIconIds.add(entity.id)) return@forEach
                launch(Dispatchers.IO) {
                    semaphore.withPermit {
                        try {
                            val extracted = faviconExtractor.extractAndCacheIcon(appContext, entity.url)
                            if (!extracted.isNullOrBlank() && speedDialDao.getById(entity.id) != null) {
                                speedDialDao.updateIconPath(entity.id, extracted)
                                iconCacheRevision.update { it + 1L }
                            } else if (extracted.isNullOrBlank()) {
                                attemptedHosts.remove(host)
                            }
                        } finally {
                            inFlightIconIds.remove(entity.id)
                        }
                    }
                }
            }
            if (updatedCachedAny) {
                iconCacheRevision.update { it + 1L }
            }
        }
    }

    suspend fun addSpeedDial(
        title: String,
        rawUrl: String,
        collectionIndex: Int = 0
    ): Pair<Long, String>? {
        val resolved = UrlUtils.normalizeShortcutUrl(rawUrl) ?: return null
        val host = UrlUtils.extractHost(resolved).lowercase()
        if (host.isNotBlank()) attemptedHosts.remove(host)
        val cleanTitle = title.trim().ifBlank { UrlUtils.extractHost(resolved).removePrefix("www.") }
        val badge = FaviconHtmlParser.extractFirstLetterBadge(cleanTitle, resolved)
        val colorHex = FaviconHtmlParser.pickAccentColorHex(cleanTitle, resolved)
        val cachedIcon = faviconExtractor.getCachedIconPathIfValid(appContext, resolved).orEmpty()
        val position = speedDialDao.nextPosition()
        val insertedId = speedDialDao.insert(
            SpeedDialEntity(
                title = cleanTitle,
                url = resolved,
                shortBadge = badge,
                accentColorHex = colorHex,
                position = position,
                iconPath = cachedIcon,
                collectionIndex = collectionIndex.coerceIn(0, 3)
            )
        )
        iconCacheRevision.update { it + 1L }
        return insertedId to resolved
    }

    suspend fun editSpeedDial(
        id: Long,
        title: String,
        rawUrl: String,
        collectionIndex: Int
    ): Pair<String, Boolean>? {
        val existing = speedDialDao.getById(id) ?: return null
        val resolved = UrlUtils.normalizeShortcutUrl(rawUrl) ?: return null
        val oldHost = UrlUtils.extractHost(existing.url).lowercase()
        val newHost = UrlUtils.extractHost(resolved).lowercase()
        val hostChanged = !oldHost.equals(newHost, ignoreCase = true)

        if (newHost.isNotBlank()) attemptedHosts.remove(newHost)
        val cleanTitle = title.trim().ifBlank { UrlUtils.extractHost(resolved).removePrefix("www.") }
        val badge = FaviconHtmlParser.extractFirstLetterBadge(cleanTitle, resolved)
        val colorHex = if (hostChanged) {
            FaviconHtmlParser.pickAccentColorHex(cleanTitle, resolved)
        } else {
            existing.accentColorHex
        }
        val iconPath = if (hostChanged) {
            faviconExtractor.getCachedIconPathIfValid(appContext, resolved).orEmpty()
        } else {
            existing.iconPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?: faviconExtractor.getCachedIconPathIfValid(appContext, resolved).orEmpty()
        }

        speedDialDao.updateShortcut(
            id = id,
            title = cleanTitle,
            url = resolved,
            shortBadge = badge,
            accentColorHex = colorHex,
            iconPath = iconPath,
            collectionIndex = collectionIndex.coerceIn(0, 3)
        )
        iconCacheRevision.update { it + 1L }
        return resolved to (hostChanged || iconPath.isBlank())
    }

    suspend fun refreshSpeedDialIcon(id: Long, url: String, forceRefresh: Boolean = true): Boolean {
        val host = UrlUtils.extractHost(url).lowercase()
        if (host.isNotBlank()) attemptedHosts.remove(host)
        if (!inFlightIconIds.add(id)) return false
        return try {
            val path = faviconExtractor.extractAndCacheIcon(appContext, url, forceRefresh = forceRefresh)
            if (!path.isNullOrBlank() && speedDialDao.getById(id) != null) {
                speedDialDao.updateIconPath(id, path)
                iconCacheRevision.update { it + 1L }
                true
            } else {
                false
            }
        } finally {
            inFlightIconIds.remove(id)
        }
    }

    suspend fun moveSpeedDialToCollection(id: Long, collectionIndex: Int) {
        speedDialDao.updateCollection(id, collectionIndex.coerceIn(0, 3))
    }

    suspend fun setSpeedDialCollectionName(index: Int, name: String) {
        preferencesDataStore.setSpeedDialCollectionName(index, name)
    }

    suspend fun onLiveFaviconBitmap(pageUrl: String, bitmap: Bitmap) {
        val savedPath = faviconExtractor.saveLiveBitmapForUrl(appContext, pageUrl, bitmap) ?: return
        updateShortcutsMatchingHost(pageUrl, savedPath)
    }

    suspend fun onLiveFaviconUrls(pageUrl: String, iconUrls: List<String>) {
        val host = UrlUtils.extractHost(pageUrl).lowercase()
        if (host.isBlank()) return
        val existingCached = faviconExtractor.getCachedIconPathIfValid(appContext, pageUrl)
        val resolvedPath = existingCached ?: faviconExtractor.saveFromCandidateUrls(appContext, pageUrl, iconUrls)
        if (!resolvedPath.isNullOrBlank()) {
            updateShortcutsMatchingHost(pageUrl, resolvedPath)
        }
    }

    private suspend fun updateShortcutsMatchingHost(pageUrl: String, iconPath: String) {
        val targetHost = UrlUtils.extractHost(pageUrl).lowercase()
        if (targetHost.isBlank()) return
        var updatedAny = false
        speedDialDao.getAllSnapshot()
            .filter { UrlUtils.extractHost(it.url).equals(targetHost, ignoreCase = true) }
            .forEach { entity ->
                if (entity.iconPath != iconPath) speedDialDao.updateIconPath(entity.id, iconPath)
                updatedAny = true
            }
        if (updatedAny) iconCacheRevision.update { it + 1L }
    }

    suspend fun deleteSpeedDial(id: Long) {
        inFlightIconIds.remove(id)
        speedDialDao.deleteById(id)
    }

    suspend fun setSearchEngine(engine: SearchEngine) {
        preferencesDataStore.setSearchEngine(engine)
    }

    suspend fun setThemeMode(mode: com.example.core.datastore.AppThemeMode) {
        preferencesDataStore.setThemeMode(mode)
    }

    suspend fun setDohProvider(provider: com.example.core.network.DohProvider) {
        preferencesDataStore.setDohProvider(provider)
    }

    suspend fun setSiteUnblockMode(mode: com.example.core.datastore.SiteUnblockMode) {
        preferencesDataStore.setSiteUnblockMode(mode)
    }

    suspend fun setStartBackgroundMode(mode: com.example.core.datastore.StartBackgroundMode) {
        preferencesDataStore.setStartBackgroundMode(mode)
    }

    suspend fun setStartWallpaperUri(uri: String) {
        val keepSet = preferencesDataStore.setStartWallpaperUri(uri)
        if (keepSet.isNotEmpty() || uri.isBlank()) {
            WallpaperStorageHelper.pruneManagedWallpapers(appContext, keepSet)
        }
    }

    suspend fun removeRecentWallpaper(uri: String) {
        val keepSet = preferencesDataStore.removeRecentWallpaper(uri)
        if (uri.startsWith("/") && uri !in keepSet) {
            WallpaperStorageHelper.deleteManagedWallpaperFile(appContext, uri)
        }
        WallpaperStorageHelper.pruneManagedWallpapers(appContext, keepSet)
    }

    suspend fun clearRecentWallpapers() {
        val keepSet = preferencesDataStore.clearRecentWallpapers()
        WallpaperStorageHelper.pruneManagedWallpapers(appContext, keepSet)
    }

    fun observeIsBookmarked(url: String): Flow<Boolean> =
        bookmarkRepository.observeIsBookmarked(url)

    suspend fun loadSavedTabs(): List<BrowserTabEntity> = tabDao.getStandardTabsSnapshot()

    suspend fun saveStandardTab(tab: BrowserTabModel, isActive: Boolean, position: Int) {
        if (tab.isIncognito) return
        tabWriteMutex.withLock {
            tabDao.upsertTab(
                BrowserTabEntity(
                    id = tab.id,
                    title = tab.title,
                    url = tab.url,
                    isIncognito = false,
                    isDesktopMode = tab.isDesktopMode,
                    isActive = isActive,
                    position = position,
                    updatedAt = System.currentTimeMillis(),
                    sandboxId = tab.sandboxId,
                    groupId = tab.groupId
                )
            )
        }
    }

    suspend fun setActiveStandardTab(tabId: String) {
        tabWriteMutex.withLock {
            tabDao.setActiveTab(tabId)
        }
    }

    suspend fun syncStandardTabOrder(tabs: List<BrowserTabModel>, activeTabId: String?) {
        val standardTabs = tabs.filter { !it.isIncognito }
        if (standardTabs.isEmpty()) return
        val now = System.currentTimeMillis()
        tabWriteMutex.withLock {
            val resolvedActiveId = when {
                !activeTabId.isNullOrBlank() && standardTabs.any { it.id == activeTabId } -> activeTabId
                else -> {
                    val existingActiveId = tabDao.getStandardTabsSnapshot().firstOrNull { it.isActive }?.id
                    existingActiveId?.takeIf { id -> standardTabs.any { it.id == id } }
                        ?: standardTabs.maxByOrNull { it.lastActiveAt }?.id
                }
            }
            val entities = standardTabs.mapIndexed { idx, tab ->
                BrowserTabEntity(
                    id = tab.id,
                    title = tab.title,
                    url = tab.url,
                    isIncognito = false,
                    isDesktopMode = tab.isDesktopMode,
                    isActive = tab.id == resolvedActiveId,
                    position = idx,
                    updatedAt = tab.lastActiveAt.takeIf { it > 0L } ?: now,
                    sandboxId = tab.sandboxId,
                    groupId = tab.groupId
                )
            }
            tabDao.upsertAll(entities)
        }
    }

    suspend fun deleteStandardTab(tabId: String) {
        tabWriteMutex.withLock {
            tabDao.deleteTab(tabId)
        }
    }

    suspend fun deleteStandardTabs(tabIds: Collection<String>) {
        if (tabIds.isEmpty()) return
        val ids = tabIds.distinct()
        tabWriteMutex.withLock {
            if (ids.size == 1) {
                tabDao.deleteTab(ids.first())
            } else {
                tabDao.deleteTabs(ids)
            }
        }
    }

    suspend fun clearAllStandardTabs() {
        tabWriteMutex.withLock {
            tabDao.clearAllStandardTabs()
        }
    }

    suspend fun loadTabGroups(): List<TabGroupModel> =
        tabGroupDao?.getAllSnapshot().orEmpty().map { entity ->
            TabGroupModel(
                id = entity.id,
                title = entity.title,
                colorHex = entity.colorHex,
                isCollapsed = entity.isCollapsed,
                isIncognito = false,
                position = entity.position
            )
        }

    suspend fun saveTabGroup(group: TabGroupModel) {
        if (group.isIncognito) return
        val now = System.currentTimeMillis()
        tabWriteMutex.withLock {
            tabGroupDao?.upsertGroup(
                TabGroupEntity(
                    id = group.id,
                    title = group.title,
                    colorHex = group.colorHex,
                    isCollapsed = group.isCollapsed,
                    position = group.position,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
    }

    suspend fun deleteTabGroup(groupId: String) {
        tabWriteMutex.withLock {
            runInTransaction {
                tabDao.ungroupTabs(groupId)
                tabGroupDao?.deleteGroup(groupId)
            }
        }
    }

    suspend fun clearAllTabGroups() {
        tabWriteMutex.withLock {
            tabGroupDao?.clearAll()
        }
    }

    suspend fun replaceStandardSession(
        tabs: List<BrowserTabModel>,
        activeTabId: String,
        groups: List<TabGroupModel>
    ) {
        tabWriteMutex.withLock {
            val now = System.currentTimeMillis()
            val groupEntities = groups.filter { !it.isIncognito }.map { group ->
                TabGroupEntity(
                    id = group.id,
                    title = group.title,
                    colorHex = group.colorHex,
                    isCollapsed = group.isCollapsed,
                    position = group.position,
                    createdAt = now,
                    updatedAt = now
                )
            }
            val tabEntities = tabs.filter { !it.isIncognito }.mapIndexed { idx, tab ->
                BrowserTabEntity(
                    id = tab.id,
                    title = tab.title,
                    url = tab.url,
                    isIncognito = false,
                    isDesktopMode = tab.isDesktopMode,
                    isActive = tab.id == activeTabId,
                    position = idx,
                    updatedAt = now,
                    sandboxId = tab.sandboxId,
                    groupId = tab.groupId
                )
            }
            runInTransaction {
                tabDao.clearAllStandardTabs()
                tabGroupDao?.clearAll()
                if (groupEntities.isNotEmpty()) tabGroupDao?.upsertAll(groupEntities)
                if (tabEntities.isNotEmpty()) tabDao.upsertAll(tabEntities)
            }
        }
    }

    suspend fun appendStandardSession(
        tabs: List<BrowserTabModel>,
        startPosition: Int,
        activeTabId: String,
        groups: List<TabGroupModel>
    ) {
        tabWriteMutex.withLock {
            val now = System.currentTimeMillis()
            val groupEntities = groups.filter { !it.isIncognito }.map { group ->
                TabGroupEntity(
                    id = group.id,
                    title = group.title,
                    colorHex = group.colorHex,
                    isCollapsed = group.isCollapsed,
                    position = group.position,
                    createdAt = now,
                    updatedAt = now
                )
            }
            val tabEntities = tabs.filter { !it.isIncognito }.mapIndexed { idx, tab ->
                BrowserTabEntity(
                    id = tab.id,
                    title = tab.title,
                    url = tab.url,
                    isIncognito = false,
                    isDesktopMode = tab.isDesktopMode,
                    isActive = false,
                    position = startPosition + idx,
                    updatedAt = now,
                    sandboxId = tab.sandboxId,
                    groupId = tab.groupId
                )
            }
            runInTransaction {
                if (groupEntities.isNotEmpty()) tabGroupDao?.upsertAll(groupEntities)
                if (tabEntities.isNotEmpty()) tabDao.upsertAll(tabEntities)
                tabDao.setActiveTab(activeTabId)
            }
        }
    }

    suspend fun recordHistoryIfAllowed(title: String, url: String, isIncognito: Boolean) {
        if (isIncognito || UrlUtils.isStartPage(url)) return
        historyRepository.recordVisit(title, url)
        val origin = UrlUtils.extractOrigin(url) ?: return
        val cleanTitle = title.ifBlank { UrlUtils.extractHost(url) }
        siteWriteMutex.withLock {
            val existing = siteRecordDao.getByOrigin(origin)
            siteRecordDao.upsert(
                (existing ?: SiteRecordEntity(
                    origin = origin,
                    host = UrlUtils.extractHost(origin),
                    title = cleanTitle
                )).copy(
                    title = cleanTitle.ifBlank { existing?.title.orEmpty() },
                    lastVisitedAt = System.currentTimeMillis(),
                    visitCount = (existing?.visitCount ?: 0) + 1
                )
            )
        }
    }

    suspend fun toggleBookmark(title: String, url: String): Boolean {
        if (UrlUtils.isStartPage(url)) return false
        return bookmarkRepository.toggleBookmark(title, url)
    }

    suspend fun enqueueDownload(
        url: String,
        fileName: String?,
        mimeType: String? = null,
        isPrivateTab: Boolean = false,
        stagedFilePath: String? = null,
        userAgent: String? = null,
        refererUrl: String? = null,
        cookieHeader: String? = null
    ) {
        downloadRepository.enqueueDownload(
            url = url,
            suggestedFileName = fileName,
            mimeType = mimeType,
            isPrivateTab = isPrivateTab,
            stagedFilePath = stagedFilePath,
            userAgent = userAgent,
            refererUrl = refererUrl,
            cookieHeader = cookieHeader
        )
    }

    suspend fun searchLocalMatches(query: String): List<OmniboxLocalMatch> = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.length < 2 || trimmed.startsWith("/")) return@coroutineScope emptyList()
        val shortcutsDeferred = async(Dispatchers.IO) {
            runCatching { speedDialDao.getAllSnapshot() }.getOrDefault(emptyList())
        }
        val bookmarksDeferred = async(Dispatchers.IO) {
            runCatching { bookmarkRepository.searchQuick(trimmed) }.getOrDefault(emptyList())
        }
        val historyDeferred = async(Dispatchers.IO) {
            runCatching { historyRepository.searchQuick(trimmed) }.getOrDefault(emptyList())
        }

        val seenUrls = LinkedHashSet<String>()
        val results = ArrayList<OmniboxLocalMatch>(6)
        for (s in shortcutsDeferred.await()) {
            if (results.size >= 2) break
            if ((s.title.contains(trimmed, ignoreCase = true) || s.url.contains(trimmed, ignoreCase = true)) &&
                seenUrls.add(s.url)
            ) {
                results += OmniboxLocalMatch(
                    title = s.title.ifBlank { UrlUtils.extractHost(s.url) },
                    url = s.url,
                    isBookmark = false,
                    isShortcut = true
                )
            }
        }
        for (b in bookmarksDeferred.await()) {
            if (results.size >= 6) break
            if (seenUrls.add(b.url)) {
                results += OmniboxLocalMatch(title = b.title.ifBlank { UrlUtils.extractHost(b.url) }, url = b.url, isBookmark = true)
            }
        }
        for (h in historyDeferred.await()) {
            if (results.size >= 6) break
            if (seenUrls.add(h.url)) {
                results += OmniboxLocalMatch(title = h.title.ifBlank { UrlUtils.extractHost(h.url) }, url = h.url, isBookmark = false)
            }
        }
        results
    }

    suspend fun fetchSearchSuggestions(query: String): List<String> {
        val trimmed = query.trim()
        if (trimmed.length < 2 || trimmed.startsWith("/")) return emptyList()
        return runCatching {
            suggestionApi.getSuggestions(trimmed)
                .map { it.phrase }
                .filter { it.isNotBlank() }
                .take(6)
        }.getOrDefault(emptyList())
    }
}
