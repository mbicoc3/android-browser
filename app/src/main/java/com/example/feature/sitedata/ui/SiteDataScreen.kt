package com.example.feature.sitedata.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitConfirmDialog
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitFilterField
import com.example.core.ui.components.OrbitPopupMenu
import com.example.core.ui.components.OrbitPopupMenuItem
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.LocalOrbitWindowInfo
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.core.webengine.SitePermissionsStore
import com.example.feature.sitedata.model.SiteFilterMode
import com.example.feature.sitedata.model.SiteSortOrder
import com.example.feature.sitedata.viewmodel.SiteDataViewModel

@Composable
fun SiteDataScreen(
    viewModel: SiteDataViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionsStore = remember(context) { SitePermissionsStore.getInstance(context) }
    val permissionsSnapshot by permissionsStore.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var confirmGlobalClear by remember { mutableStateOf(false) }
    var pendingClearSiteOrigin by remember { mutableStateOf<String?>(null) }
    var pendingReturnToList by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val windowInfo = LocalOrbitWindowInfo.current
    val useTwoPane = windowInfo.useTwoPaneLayout
    val isInDetail = state.selectedOrigin != null
    BackHandler(enabled = isInDetail && !useTwoPane) {
        viewModel.closeSiteDetail()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            OrbitTopBar(
                title = if (isInDetail && !useTwoPane) {
                    UrlUtils.extractHost(state.selectedOrigin)
                } else {
                    stringResource(R.string.site_data_title)
                },
                subtitle = null,
                onBackClick = {
                    if (isInDetail && !useTwoPane) {
                        viewModel.closeSiteDetail()
                    } else {
                        onBack()
                    }
                }
            )
        }
    ) { innerPadding ->
        val listPaneContent: @Composable (Modifier) -> Unit = { paneMod ->
            LazyColumn(
                modifier = paneMod.fillMaxSize(),
                contentPadding = PaddingValues(OrbitSpacing.md)
            ) {
                        item(key = "telemetry") {
                            StorageTelemetryCard(
                                metrics = state.metrics,
                                isSyncing = state.isSyncing,
                                onRefresh = viewModel::refreshOverview
                            )
                            Spacer(modifier = Modifier.height(OrbitSpacing.sm))
                        }

                        item(key = "global_cleanup") {
                            GlobalCategoryCleanupCard(
                                selection = state.globalSelection,
                                isClearing = state.isClearing,
                                onToggleCategory = viewModel::toggleGlobalCategory,
                                onClearSingleCategory = viewModel::clearSingleGlobalCategory,
                                onRequestClearSelected = { confirmGlobalClear = true }
                            )
                            Spacer(modifier = Modifier.height(OrbitSpacing.sm))
                        }

                        item(key = "default_permissions") {
                            DefaultSitePermissionsCard(
                                snapshot = permissionsSnapshot,
                                onSetDefault = permissionsStore::setGlobalDefault,
                                onResetAllSiteOverrides = permissionsStore::resetAllSiteOverrides
                            )
                            Spacer(modifier = Modifier.height(OrbitSpacing.medium))
                        }

                        item(key = "sites_header") {
                            OrbitSectionHeader(title = "Sites (${state.sites.size})")
                            Spacer(modifier = Modifier.height(OrbitSpacing.xs))
                        }

                        item(key = "search_field") {
                            OrbitFilterField(
                                query = state.searchQuery,
                                onQueryChange = viewModel::onSearchQueryChanged,
                                placeholder = stringResource(R.string.site_data_search),
                                testTag = "site_data_search_field"
                            )
                            Spacer(modifier = Modifier.height(OrbitSpacing.sm))
                        }

                        item(key = "filter_sort_row") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                            ) {
                                LazyRow(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(items = SiteFilterMode.entries, key = { it.name }) { mode ->
                                        OrbitSegmentPill(
                                            label = mode.label,
                                            selected = state.filterMode == mode,
                                            onClick = { viewModel.onFilterModeChanged(mode) },
                                            modifier = Modifier.testTag("filter_${mode.name.lowercase()}")
                                        )
                                    }
                                }
                                Box {
                                    OrbitActionPill(
                                        label = state.sortOrder.label,
                                        leadingIcon = Icons.Outlined.SwapVert,
                                        onClick = { showSortMenu = true },
                                        modifier = Modifier.testTag("site_data_sort_button")
                                    )
                                    OrbitPopupMenu(
                                        expanded = showSortMenu,
                                        onDismissRequest = { showSortMenu = false }
                                    ) {
                                        SiteSortOrder.entries.forEach { order ->
                                            val isSelected = state.sortOrder == order
                                            OrbitPopupMenuItem(
                                                text = order.label,
                                                active = isSelected,
                                                icon = if (isSelected) Icons.Outlined.Check else null,
                                                onClick = {
                                                    showSortMenu = false
                                                    viewModel.onSortOrderChanged(order)
                                                },
                                                modifier = Modifier.testTag("sort_${order.name.lowercase()}")
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(OrbitSpacing.sm))
                        }

                        if (state.sites.isEmpty()) {
                            val isFilteredEmpty = state.searchQuery.isNotBlank() ||
                                state.filterMode != SiteFilterMode.ALL
                            item(key = "empty_state") {
                                OrbitEmptyState(
                                    title = if (isFilteredEmpty) {
                                        stringResource(R.string.site_data_filter_empty_title)
                                    } else {
                                        stringResource(R.string.site_data_empty_title)
                                    },
                                    subtitle = null,
                                    actionLabel = if (isFilteredEmpty) {
                                        stringResource(R.string.action_clear_filters)
                                    } else null,
                                    onActionClick = if (isFilteredEmpty) {
                                        {
                                            viewModel.onSearchQueryChanged("")
                                            viewModel.onFilterModeChanged(SiteFilterMode.ALL)
                                        }
                                    } else null
                                )
                            }
                        } else {
                            itemsIndexed(state.sites, key = { _, site -> site.origin }) { idx, site ->
                                SiteSummaryRowCard(
                                    site = site,
                                    isFirst = idx == 0,
                                    isLast = idx == state.sites.lastIndex,
                                    onInspectClick = { viewModel.inspectSite(site.origin) },
                                    onQuickClearAll = {
                                        pendingClearSiteOrigin = site.origin
                                        pendingReturnToList = false
                                    }
                                )
                            }
                }
            }
        }

        val detailPaneContent: @Composable (String, Boolean, Modifier) -> Unit = { activeOrigin, handleBack, paneMod ->
            SiteDetailContent(
                origin = activeOrigin,
                inspection = state.siteInspection,
                isInspecting = state.isInspectingSite,
                isClearing = state.isClearing,
                onBackToList = viewModel::closeSiteDetail,
                onRefreshProbe = { viewModel.inspectSite(activeOrigin) },
                onClearCategory = { category, key ->
                    viewModel.clearSiteCategory(activeOrigin, category, key)
                },
                onRequestClearAllSite = {
                    pendingClearSiteOrigin = activeOrigin
                    pendingReturnToList = false
                },
                sitePermissionsSlot = {
                    SitePermissionsCard(
                        origin = activeOrigin,
                        snapshot = permissionsSnapshot,
                        onSetSitePermission = { type, decision ->
                            permissionsStore.setSiteDecision(activeOrigin, type, decision)
                        },
                        onResetSitePermissions = {
                            permissionsStore.resetSitePermissions(activeOrigin)
                        }
                    )
                },
                modifier = paneMod,
                enableBackHandler = handleBack
            )
        }

        if (useTwoPane) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
                    .testTag("site_data_two_pane_layout")
            ) {
                listPaneContent(Modifier.weight(0.46f))
                VerticalDivider(
                    thickness = OrbitBorders.Divider,
                    color = OrbitTheme.palette.hairline
                )
                Box(
                    modifier = Modifier
                        .weight(0.54f)
                        .fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    val activeOrigin = state.selectedOrigin
                    if (activeOrigin != null) {
                        detailPaneContent(activeOrigin, false, Modifier.fillMaxSize())
                    } else {
                        OrbitEmptyState(
                            title = stringResource(R.string.site_data_select_prompt_title),
                            subtitle = stringResource(R.string.site_data_select_prompt_subtitle),
                            modifier = Modifier.padding(OrbitSpacing.lg)
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding(),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp)
                ) {
                    val activeOrigin = state.selectedOrigin
                    if (activeOrigin != null) {
                        detailPaneContent(activeOrigin, true, Modifier.fillMaxSize())
                    } else {
                        listPaneContent(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }

    if (confirmGlobalClear) {
        OrbitConfirmDialog(
            title = "Clear Selected Data?",
            message = "${state.globalSelection.selectedCount} categories",
            confirmText = "Clear Now",
            dismissText = stringResource(R.string.action_cancel),
            onConfirm = {
                confirmGlobalClear = false
                viewModel.clearSelectedGlobalCategories()
            },
            onDismiss = { confirmGlobalClear = false }
        )
    }

    pendingClearSiteOrigin?.let { targetOrigin ->
        OrbitConfirmDialog(
            title = "Clear All Site Data?",
            message = UrlUtils.extractHost(targetOrigin),
            confirmText = "Clear All",
            dismissText = stringResource(R.string.action_cancel),
            onConfirm = {
                pendingClearSiteOrigin = null
                permissionsStore.resetSitePermissions(targetOrigin)
                viewModel.clearAllForSite(targetOrigin, returnToListAfter = pendingReturnToList)
            },
            onDismiss = { pendingClearSiteOrigin = null }
        )
    }
}
