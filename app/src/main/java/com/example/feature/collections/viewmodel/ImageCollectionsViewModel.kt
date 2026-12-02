package com.example.feature.collections.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.database.entity.ImageCollectionEntity
import com.example.core.network.NetworkClientFactory
import com.example.feature.collections.model.CollectionScrapeState
import com.example.feature.collections.model.ScrapedImageCandidate
import com.example.feature.collections.repository.ImageCollectionRepository
import com.example.feature.collections.scraper.DeepImageScraper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ImageCollectionsUiState(
    val items: List<ImageCollectionEntity> = emptyList(),
    val collections: List<String> = listOf("All"),
    val folderCounts: Map<String, Int> = emptyMap(),
    val selectedCollection: String = "All",
    val filterQuery: String = "",
    val totalCount: Int = 0,
    val selectedIds: Set<Long> = emptySet()
)

class ImageCollectionsViewModel(
    private val repository: ImageCollectionRepository,
    private val deepImageScraper: DeepImageScraper? = null,
    initialScrapeUrl: String? = null
) : ViewModel() {

    private val scraper: DeepImageScraper by lazy {
        deepImageScraper ?: DeepImageScraper(NetworkClientFactory.createOkHttpClient())
    }

    private val filterQuery = MutableStateFlow("")
    private val selectedCollection = MutableStateFlow("All")
    private val selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val _scrapeState = MutableStateFlow<CollectionScrapeState>(CollectionScrapeState.Idle)
    val scrapeState: StateFlow<CollectionScrapeState> = _scrapeState.asStateFlow()

    private var activeScrapeJob: Job? = null

    val uiState: StateFlow<ImageCollectionsUiState> = combine(
        repository.observeAll(),
        filterQuery,
        selectedCollection,
        selectedIds
    ) { all, query, activeCollection, currentSelection ->
        val counts = linkedMapOf<String, Int>()
        counts["All"] = all.size
        all.forEach { entity ->
            counts[entity.collectionName] = (counts[entity.collectionName] ?: 0) + 1
        }
        val collections = listOf("All") + counts.keys.filter { it != "All" }.sorted()
        val resolvedSelection = if (activeCollection in collections) activeCollection else "All"
        val trimmedQuery = query.trim()

        val filtered = all.filter { item ->
            val matchesCollection = resolvedSelection == "All" ||
                item.collectionName.equals(resolvedSelection, ignoreCase = true)
            val matchesQuery = trimmedQuery.isEmpty() ||
                item.title.contains(trimmedQuery, ignoreCase = true) ||
                item.imageUrl.contains(trimmedQuery, ignoreCase = true) ||
                item.sourcePageUrl.contains(trimmedQuery, ignoreCase = true) ||
                item.collectionName.contains(trimmedQuery, ignoreCase = true)
            matchesCollection && matchesQuery
        }

        val validIds = all.mapTo(HashSet(all.size)) { it.id }
        val activeSelection = currentSelection.filterTo(HashSet()) { it in validIds }

        ImageCollectionsUiState(
            items = filtered,
            collections = collections,
            folderCounts = counts,
            selectedCollection = resolvedSelection,
            filterQuery = query,
            totalCount = all.size,
            selectedIds = activeSelection
        )
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ImageCollectionsUiState()
        )

    init {
        if (!initialScrapeUrl.isNullOrBlank()) {
            scrapeUrl(initialScrapeUrl)
        }
    }

    fun onQueryChange(query: String) {
        filterQuery.value = query
    }

    fun onCollectionSelected(collectionName: String) {
        selectedCollection.value = collectionName
    }

    fun addImageUrl(
        title: String,
        rawImageUrl: String,
        sourcePageUrl: String = "",
        collectionName: String = ImageCollectionRepository.DEFAULT_COLLECTION
    ) {
        val trimmed = rawImageUrl.trim()
        if (trimmed.isBlank()) return
        val normalizedUrl = if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            UrlUtils.resolveInputToUrl(trimmed, SearchEngine.DUCKDUCKGO)
        }
        viewModelScope.launch {
            repository.collectImage(
                title = title,
                imageUrl = normalizedUrl,
                sourcePageUrl = sourcePageUrl,
                collectionName = collectionName
            )
        }
    }

    fun scrapeUrl(
        rawUrl: String,
        maxDepth: Int = DeepImageScraper.DEFAULT_MAX_DEPTH
    ) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return
        activeScrapeJob?.cancel()
        _scrapeState.value = CollectionScrapeState.Scraping(
            rootUrl = trimmed,
            pagesScanned = 0,
            foundCount = 0
        )
        activeScrapeJob = viewModelScope.launch {
            runCatching {
                scraper.scrape(
                    rawUrl = trimmed,
                    maxDepth = maxDepth,
                    onProgress = { pages, found ->
                        _scrapeState.value = CollectionScrapeState.Scraping(
                            rootUrl = trimmed,
                            pagesScanned = pages,
                            foundCount = found
                        )
                    }
                )
            }.onSuccess { output ->
                if (output.candidates.isEmpty()) {
                    _scrapeState.value = CollectionScrapeState.Error(
                        rootUrl = output.rootUrl,
                        message = "No images found"
                    )
                } else {
                    _scrapeState.value = CollectionScrapeState.Results(
                        rootUrl = output.rootUrl,
                        candidates = output.candidates,
                        pagesScanned = output.pagesScanned
                    )
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
                _scrapeState.value = CollectionScrapeState.Error(
                    rootUrl = trimmed,
                    message = err.message ?: "Scrape failed"
                )
            }
        }
    }

    fun cancelScrape() {
        activeScrapeJob?.cancel()
        activeScrapeJob = null
        _scrapeState.value = CollectionScrapeState.Idle
    }

    fun dismissScrapeResults() {
        activeScrapeJob?.cancel()
        activeScrapeJob = null
        _scrapeState.value = CollectionScrapeState.Idle
    }

    fun saveScrapedCandidates(
        candidates: List<ScrapedImageCandidate>,
        collectionName: String
    ) {
        if (candidates.isEmpty()) {
            _scrapeState.value = CollectionScrapeState.Idle
            return
        }
        viewModelScope.launch {
            repository.collectImages(
                items = candidates.map { Triple(it.title, it.imageUrl, it.sourcePageUrl) },
                collectionName = collectionName
            )
            _scrapeState.value = CollectionScrapeState.Idle
        }
    }

    fun toggleItemSelection(id: Long) {
        val current = selectedIds.value
        selectedIds.value = if (id in current) current - id else current + id
    }

    fun selectAllVisible() {
        selectedIds.value = uiState.value.items.mapTo(HashSet()) { it.id }
    }

    fun clearSelection() {
        selectedIds.value = emptySet()
    }

    fun deleteSelected() {
        val targets = selectedIds.value
        if (targets.isEmpty()) return
        selectedIds.value = emptySet()
        viewModelScope.launch {
            repository.deleteByIds(targets)
        }
    }

    fun moveSelectedToCollection(collectionName: String) {
        val targets = selectedIds.value
        if (targets.isEmpty()) return
        selectedIds.value = emptySet()
        viewModelScope.launch {
            repository.moveToCollectionBulk(targets, collectionName)
        }
    }

    fun moveToCollection(id: Long, collectionName: String) {
        viewModelScope.launch {
            repository.moveToCollection(id, collectionName)
        }
    }

    fun deleteItem(id: Long) {
        viewModelScope.launch {
            repository.deleteById(id)
        }
    }

    fun clearAll() {
        selectedIds.value = emptySet()
        viewModelScope.launch {
            repository.deleteAll()
        }
    }
}
