package com.example.feature.snapshots.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.snapshots.model.SessionSnapshotModel
import com.example.feature.snapshots.repository.SessionSnapshotRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class SessionSnapshotsUiState(
    val items: List<SessionSnapshotModel> = emptyList(),
    val filterQuery: String = "",
    val totalCount: Int = 0
)

class SessionSnapshotsViewModel(
    private val repository: SessionSnapshotRepository
) : ViewModel() {

    private val filterQuery = MutableStateFlow("")

    val uiState: StateFlow<SessionSnapshotsUiState> = combine(
        repository.observeSnapshots(),
        filterQuery
    ) { all, query ->
        val trimmed = query.trim()
        val filtered = if (trimmed.isEmpty()) {
            all
        } else {
            all.filter { snapshot ->
                snapshot.name.contains(trimmed, ignoreCase = true) ||
                    snapshot.activeTabTitle.contains(trimmed, ignoreCase = true) ||
                    snapshot.payload.groups.any { it.title.contains(trimmed, ignoreCase = true) } ||
                    snapshot.payload.tabs.any {
                        it.title.contains(trimmed, ignoreCase = true) ||
                            it.url.contains(trimmed, ignoreCase = true)
                    }
            }
        }
        SessionSnapshotsUiState(
            items = filtered,
            filterQuery = query,
            totalCount = all.size
        )
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SessionSnapshotsUiState()
        )

    fun onQueryChange(query: String) {
        filterQuery.value = query
    }

    fun saveSnapshot(
        name: String,
        tabs: List<BrowserTabModel>,
        groups: List<TabGroupModel>,
        activeTabId: String
    ) {
        viewModelScope.launch {
            repository.createSnapshot(
                name = name,
                tabs = tabs,
                groups = groups,
                activeTabId = activeTabId
            )
        }
    }

    fun overwriteSnapshot(
        id: String,
        tabs: List<BrowserTabModel>,
        groups: List<TabGroupModel>,
        activeTabId: String
    ) {
        viewModelScope.launch {
            repository.overwriteSnapshot(
                id = id,
                tabs = tabs,
                groups = groups,
                activeTabId = activeTabId
            )
        }
    }

    fun renameSnapshot(id: String, newName: String) {
        viewModelScope.launch {
            repository.renameSnapshot(id, newName)
        }
    }

    fun deleteSnapshot(id: String) {
        viewModelScope.launch {
            repository.deleteSnapshot(id)
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            repository.deleteAll()
        }
    }
}
