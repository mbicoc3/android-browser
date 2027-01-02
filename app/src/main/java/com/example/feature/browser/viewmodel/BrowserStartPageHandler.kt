package com.example.feature.browser.viewmodel

import com.example.core.common.SearchEngine
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.repository.BrowserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles Start Page Speed Dial shortcuts, search engine selection,
 * theme mode, and custom wallpaper management.
 */
internal class BrowserStartPageHandler(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<BrowserUiState>,
    private val repository: BrowserRepository,
    private val isRobolectricRuntime: () -> Boolean
) {

    fun observeSpeedDial() {
        scope.launch {
            withContext(Dispatchers.IO) {
                repository.ensureDefaultSpeedDial()
            }
            if (!isRobolectricRuntime()) {
                launch(Dispatchers.IO) {
                    delay(350)
                    repository.syncMissingShortcutIcons()
                }
            }
            repository.observeSpeedDial().collectLatest { shortcuts ->
                uiState.update { it.copy(speedDialItems = shortcuts) }
            }
        }
    }

    fun addSpeedDialShortcut(title: String, rawUrl: String, collectionIndex: Int = 0) {
        if (rawUrl.isBlank()) return
        scope.launch {
            val added = repository.addSpeedDial(
                title = title,
                rawUrl = rawUrl,
                collectionIndex = collectionIndex
            )
            if (added == null) {
                uiState.update { it.copy(statusBanner = "Enter a valid website URL") }
                return@launch
            }
            val (insertedId, resolvedUrl) = added
            uiState.update { it.copy(statusBanner = "Added to Speed Dial") }
            if (!isRobolectricRuntime()) {
                repository.refreshSpeedDialIcon(insertedId, resolvedUrl, forceRefresh = false)
            }
        }
    }

    fun editSpeedDialShortcut(id: Long, title: String, rawUrl: String, collectionIndex: Int) {
        if (rawUrl.isBlank()) return
        scope.launch {
            val result = repository.editSpeedDial(
                id = id,
                title = title,
                rawUrl = rawUrl,
                collectionIndex = collectionIndex
            )
            if (result == null) {
                uiState.update { it.copy(statusBanner = "Enter a valid website URL") }
                return@launch
            }
            val (resolvedUrl, needsIconRefresh) = result
            uiState.update { it.copy(statusBanner = "Shortcut updated") }
            if (needsIconRefresh && !isRobolectricRuntime()) {
                repository.refreshSpeedDialIcon(id, resolvedUrl, forceRefresh = false)
            }
        }
    }

    fun moveSpeedDialToCollection(id: Long, collectionIndex: Int) {
        scope.launch {
            repository.moveSpeedDialToCollection(id, collectionIndex)
            val names = uiState.value.preferences.speedDialCollectionNames
            val targetName = names.getOrNull(collectionIndex.coerceIn(0, 3)) ?: "Collection"
            uiState.update { it.copy(statusBanner = "Moved to $targetName") }
        }
    }

    fun refreshSpeedDialIcon(id: Long, url: String) {
        scope.launch {
            val updated = repository.refreshSpeedDialIcon(id, url, forceRefresh = true)
            uiState.update {
                it.copy(statusBanner = if (updated) "Shortcut icon updated" else "Using letter fallback icon")
            }
        }
    }

    fun renameSpeedDialCollection(index: Int, name: String) {
        scope.launch {
            repository.setSpeedDialCollectionName(index, name)
        }
    }

    fun deleteSpeedDialShortcut(id: Long) {
        scope.launch {
            repository.deleteSpeedDial(id)
            uiState.update { it.copy(statusBanner = "Removed shortcut") }
        }
    }

    fun cycleSearchEngine() {
        val entries = SearchEngine.entries
        val currentIdx = entries.indexOf(uiState.value.preferences.searchEngine)
        val next = entries[(currentIdx + 1) % entries.size]
        scope.launch {
            repository.setSearchEngine(next)
            uiState.update { it.copy(statusBanner = "Search engine: ${next.displayName}") }
        }
    }

    fun setSearchEngine(engine: SearchEngine) {
        if (uiState.value.preferences.searchEngine == engine) return
        scope.launch {
            repository.setSearchEngine(engine)
            uiState.update { it.copy(statusBanner = "Search engine: ${engine.displayName}") }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        scope.launch {
            repository.setThemeMode(mode)
            uiState.update { it.copy(statusBanner = "Theme: ${mode.displayName}") }
        }
    }

    fun setStartBackgroundMode(mode: StartBackgroundMode) {
        scope.launch {
            repository.setStartBackgroundMode(mode)
            uiState.update { it.copy(statusBanner = "Start background: ${mode.displayName}") }
        }
    }

    fun updateStartWallpaperUri(uri: String) {
        scope.launch {
            repository.setStartWallpaperUri(uri)
            if (uri.isNotBlank()) {
                repository.setStartBackgroundMode(StartBackgroundMode.IMAGE)
            }
            uiState.update {
                it.copy(
                    statusBanner = if (uri.isBlank()) "Default wallpaper restored" else "Start wallpaper updated"
                )
            }
        }
    }

    fun removeRecentWallpaper(uri: String) {
        scope.launch {
            repository.removeRecentWallpaper(uri)
        }
    }

    fun clearRecentWallpapers() {
        scope.launch {
            repository.clearRecentWallpapers()
            uiState.update { it.copy(statusBanner = "Recent backgrounds cleared") }
        }
    }
}
