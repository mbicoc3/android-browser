package com.example.feature.collections.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.database.entity.ImageCollectionEntity
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitFilterField
import com.example.core.ui.components.OrbitFloatingActionButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.ui.copyTextToClipboard
import com.example.feature.collections.model.CollectionScrapeState
import com.example.feature.collections.viewmodel.ImageCollectionsViewModel
import kotlinx.coroutines.launch

@Composable
fun ImageCollectionsScreen(
    viewModel: ImageCollectionsViewModel,
    onOpenUrl: (String) -> Unit,
    onDownloadUrl: (String) -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scrapeState by viewModel.scrapeState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var showAddDialog by remember { mutableStateOf(false) }
    var showManualScrapeSheet by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showBulkMoveDialog by remember { mutableStateOf(false) }
    var inspectingItem by remember { mutableStateOf<ImageCollectionEntity?>(null) }

    val selectionActive = state.selectedIds.isNotEmpty()
    if (selectionActive) {
        BackHandler { viewModel.clearSelection() }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            if (selectionActive) {
                OrbitTopBar(
                    title = "${state.selectedIds.size}",
                    subtitle = null,
                    onBackClick = viewModel::clearSelection,
                    backIcon = Icons.Outlined.Close,
                    actions = {
                        IconButton(
                            onClick = viewModel::selectAllVisible,
                            modifier = Modifier.testTag("collections_bulk_select_all")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SelectAll,
                                contentDescription = stringResource(R.string.collections_select_all)
                            )
                        }
                        IconButton(
                            onClick = { showBulkMoveDialog = true },
                            modifier = Modifier.testTag("collections_bulk_move")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.DriveFileMove,
                                contentDescription = stringResource(R.string.collections_move_to)
                            )
                        }
                        IconButton(
                            onClick = viewModel::deleteSelected,
                            modifier = Modifier.testTag("collections_bulk_delete")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.action_delete)
                            )
                        }
                    }
                )
            } else {
                OrbitTopBar(
                    title = stringResource(R.string.collections_title),
                    subtitle = null,
                    onBackClick = onBack,
                    actions = {
                        IconButton(
                            onClick = { showManualScrapeSheet = true },
                            modifier = Modifier.testTag("collections_scrape_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = stringResource(R.string.collections_deep_scrape)
                            )
                        }
                        if (state.totalCount > 0) {
                            IconButton(
                                onClick = { showClearDialog = true },
                                modifier = Modifier.testTag("collections_clear_all_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteSweep,
                                    contentDescription = stringResource(R.string.collections_clear_all)
                                )
                            }
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (!selectionActive) {
                OrbitFloatingActionButton(
                    onClick = { showAddDialog = true },
                    icon = Icons.Outlined.Add,
                    contentDescription = stringResource(R.string.collections_add),
                    modifier = Modifier.testTag("add_collection_image_fab")
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            OrbitFilterField(
                query = state.filterQuery,
                onQueryChange = viewModel::onQueryChange,
                placeholder = stringResource(R.string.collections_search),
                testTag = "collections_filter_input",
                modifier = Modifier.padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm)
            )

            if (state.collections.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = OrbitSpacing.md, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    items(
                        items = state.collections,
                        key = { it }
                    ) { folder ->
                        val count = state.folderCounts[folder] ?: 0
                        OrbitSegmentPill(
                            label = if (count > 0) "$folder ($count)" else folder,
                            selected = folder == state.selectedCollection,
                            onClick = { viewModel.onCollectionSelected(folder) },
                            modifier = Modifier.testTag("collection_folder_pill_$folder")
                        )
                    }
                }
            }

            val isFiltered = state.filterQuery.isNotBlank() || state.selectedCollection != "All"
            if (state.items.isEmpty()) {
                OrbitEmptyState(
                    title = if (isFiltered) {
                        stringResource(R.string.collections_filter_empty_title)
                    } else {
                        stringResource(R.string.collections_empty_title)
                    },
                    subtitle = null,
                    actionLabel = if (isFiltered) {
                        stringResource(R.string.action_clear_filters)
                    } else {
                        stringResource(R.string.collections_add)
                    },
                    onActionClick = {
                        if (isFiltered) {
                            viewModel.onQueryChange("")
                            viewModel.onCollectionSelected("All")
                        } else {
                            showAddDialog = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 72.dp)
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("collections_grid"),
                    contentPadding = PaddingValues(
                        start = OrbitSpacing.md,
                        end = OrbitSpacing.md,
                        top = OrbitSpacing.sm,
                        bottom = 88.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    items(
                        items = state.items,
                        key = { it.id },
                        contentType = { "collection_card" }
                    ) { item ->
                        val isSelected = item.id in state.selectedIds
                        CollectedImageCard(
                            item = item,
                            isSelected = isSelected,
                            selectionMode = selectionActive,
                            onClick = {
                                if (selectionActive) {
                                    viewModel.toggleItemSelection(item.id)
                                } else {
                                    inspectingItem = item
                                }
                            },
                            onLongClick = { viewModel.toggleItemSelection(item.id) },
                            onDelete = { viewModel.deleteItem(item.id) }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddCollectedImageDialog(
            existingCollections = state.collections,
            onDismiss = { showAddDialog = false },
            onDeepScrape = { rawUrl ->
                showAddDialog = false
                showManualScrapeSheet = false
                viewModel.scrapeUrl(rawUrl)
            },
            onConfirm = { title, imageUrl, collectionName ->
                viewModel.addImageUrl(
                    title = title,
                    rawImageUrl = imageUrl,
                    collectionName = collectionName
                )
                showAddDialog = false
            }
        )
    }

    if (showManualScrapeSheet || scrapeState !is CollectionScrapeState.Idle) {
        ScrapeImagesSheet(
            scrapeState = scrapeState,
            existingCollections = state.collections,
            onStartScrape = { url ->
                showManualScrapeSheet = false
                viewModel.scrapeUrl(url)
            },
            onRetryScrape = { url -> viewModel.scrapeUrl(url) },
            onSaveSelected = { candidates, folder ->
                showManualScrapeSheet = false
                viewModel.saveScrapedCandidates(candidates, folder)
            },
            onDismiss = {
                showManualScrapeSheet = false
                viewModel.dismissScrapeResults()
            }
        )
    }

    if (showBulkMoveDialog) {
        MoveCollectionDialog(
            existingCollections = state.collections,
            onConfirm = { folder ->
                showBulkMoveDialog = false
                viewModel.moveSelectedToCollection(folder)
            },
            onDismiss = { showBulkMoveDialog = false }
        )
    }

    inspectingItem?.let { item ->
        ImageCollectionDetailDialog(
            item = item,
            existingCollections = state.collections,
            onOpenImageUrl = onOpenUrl,
            onOpenSourcePage = onOpenUrl,
            onCopyUrl = { url ->
                copyTextToClipboard(context, "Image URL", url)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.msg_link_copied))
                }
            },
            onDownloadImage = { url ->
                onDownloadUrl(url)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.collections_download_started))
                }
            },
            onMoveToCollection = viewModel::moveToCollection,
            onDelete = viewModel::deleteItem,
            onDismiss = { inspectingItem = null }
        )
    }

    if (showClearDialog) {
        ClearCollectionsConfirmDialog(
            onConfirm = {
                viewModel.clearAll()
                showClearDialog = false
            },
            onDismiss = { showClearDialog = false }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CollectedImageCard(
    item: ImageCollectionEntity,
    isSelected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()
    val hostLabel = remember(item.imageUrl) {
        UrlUtils.extractHost(item.imageUrl).ifBlank { item.imageUrl }
    }

    OrbitSurfaceCard(
        selected = isSelected,
        modifier = Modifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("collection_item_${item.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(126.dp)
            ) {
                TemporaryThumbnailPreview(
                    imageUrl = item.imageUrl,
                    contentDescription = item.title,
                    maxDimensionPx = 280,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                OrbitBadgeChip(
                    text = item.collectionName,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                )
                if (selectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.onSurface
                                else palette.canvas.copy(alpha = 0.8f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = hostLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("delete_collection_item_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
