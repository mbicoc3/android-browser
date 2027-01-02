package com.example.feature.downloads.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.database.entity.DownloadEntity
import com.example.core.database.entity.DownloadStatus
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitFloatingActionButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitAdaptiveContainer
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.downloads.engine.DownloadOpenHelper
import com.example.feature.downloads.engine.DownloadOpenResult
import com.example.feature.downloads.model.DownloadFilter
import com.example.feature.downloads.viewmodel.DownloadsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onBack: () -> Unit,
    onInstallExtensionUri: ((Uri) -> Unit)? = null
) {
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showNewDownloadSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var pendingOpenChoice by remember { mutableStateOf<DownloadOpenResult.ChooseApp?>(null) }
    var openingItemId by remember { mutableStateOf<Long?>(null) }

    val missingMessage = stringResource(R.string.downloads_open_error_missing)
    val noAppMessage = stringResource(R.string.downloads_open_error_no_app)
    val openErrorMessage = stringResource(R.string.downloads_open_error_generic)
    val apkHintMessage = stringResource(R.string.downloads_open_apk_hint)
    val installingExtMessage = stringResource(R.string.downloads_open_installing_extension)
    val shareErrorMessage = stringResource(R.string.downloads_open_share_error)

    val handleOpenDownload: (DownloadEntity) -> Unit = { item ->
        if (openingItemId != item.id) {
            openingItemId = item.id
            scope.launch {
                try {
                    val preparedResult = withContext(Dispatchers.IO) {
                        DownloadOpenHelper.prepareDownloadForOpen(context, item)
                    }
                    val prepared = preparedResult.getOrNull()
                    if (prepared == null) {
                        snackbarHostState.showSnackbar(missingMessage)
                    } else {
                        when (val outcome = DownloadOpenHelper.openPreparedFile(context, prepared)) {
                            DownloadOpenResult.Opened -> Unit
                            is DownloadOpenResult.ChooseApp -> pendingOpenChoice = outcome
                            is DownloadOpenResult.InstallExtension -> {
                                if (onInstallExtensionUri != null) {
                                    snackbarHostState.showSnackbar(installingExtMessage)
                                    onInstallExtensionUri(outcome.uri)
                                } else {
                                    val fallbackApps = DownloadOpenHelper.queryViewerApps(context, prepared.uri, prepared.mimeType)
                                    if (fallbackApps.isNotEmpty()) {
                                        pendingOpenChoice = DownloadOpenResult.ChooseApp(prepared, fallbackApps)
                                    } else {
                                        snackbarHostState.showSnackbar(noAppMessage)
                                    }
                                }
                            }
                            DownloadOpenResult.FileMissing -> snackbarHostState.showSnackbar(missingMessage)
                            is DownloadOpenResult.NoViewerApp -> {
                                snackbarHostState.showSnackbar(if (outcome.isApk) apkHintMessage else noAppMessage)
                            }
                            is DownloadOpenResult.Error -> snackbarHostState.showSnackbar(openErrorMessage)
                        }
                    }
                } finally {
                    openingItemId = null
                }
            }
        }
    }

    val handleShareDownload: (DownloadEntity) -> Unit = { item ->
        scope.launch {
            val prepared = withContext(Dispatchers.IO) {
                DownloadOpenHelper.prepareDownloadForOpen(context, item).getOrNull()
            }
            if (prepared == null) {
                snackbarHostState.showSnackbar(missingMessage)
            } else if (!DownloadOpenHelper.sharePreparedFile(context, prepared)) {
                snackbarHostState.showSnackbar(shareErrorMessage)
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.setDownloadFolder(uri)
        }
    }

    val filteredDownloads = remember(downloads, selectedFilter) {
        when (selectedFilter) {
            DownloadFilter.ALL -> downloads
            DownloadFilter.ACTIVE -> downloads.filter {
                it.status == DownloadStatus.QUEUED.name || it.status == DownloadStatus.DOWNLOADING.name
            }
            DownloadFilter.PAUSED -> downloads.filter {
                it.status == DownloadStatus.PAUSED.name ||
                    it.status == DownloadStatus.FAILED.name ||
                    it.status == DownloadStatus.CANCELLED.name
            }
            DownloadFilter.COMPLETED -> downloads.filter {
                it.status == DownloadStatus.COMPLETED.name
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.downloads_title),
                subtitle = null,
                onBackClick = onBack,
                actions = {
                    if (downloads.any {
                            it.status == DownloadStatus.COMPLETED.name ||
                                it.status == DownloadStatus.FAILED.name ||
                                it.status == DownloadStatus.CANCELLED.name
                        }
                    ) {
                        IconButton(
                            onClick = viewModel::clearFinished,
                            modifier = Modifier.testTag("downloads_clear_finished_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CleaningServices,
                                contentDescription = stringResource(R.string.downloads_clear_finished)
                            )
                        }
                    }
                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.testTag("downloads_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = stringResource(R.string.downloads_settings_title)
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            OrbitFloatingActionButton(
                onClick = { showNewDownloadSheet = true },
                icon = Icons.Outlined.Add,
                contentDescription = stringResource(R.string.downloads_new),
                modifier = Modifier.testTag("add_download_fab")
            )
        }
    ) { innerPadding ->
        OrbitAdaptiveContainer(
            modifier = Modifier.padding(innerPadding),
            maxContentWidth = 840.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
            OrbitSurfaceCard(
                modifier = Modifier.padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.xs)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = OrbitSpacing.md, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(OrbitSpacing.sm))
                        Column {
                            Text(
                                text = prefs.downloadFolderLabel,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val summary = buildString {
                                append("${prefs.downloadChunkCount}x chunks")
                                append(" · ")
                                append(if (prefs.confirmBeforeDownload) "Confirm On" else "Auto Start")
                                if (prefs.downloadWifiOnly) append(" · Wi-Fi Only")
                            }
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OrbitSecondaryButton(
                        text = "Folder",
                        onClick = { folderPicker.launch(null) },
                        modifier = Modifier.testTag("downloads_select_folder_button")
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = OrbitSpacing.md, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
            ) {
                DownloadFilter.entries.forEach { filter ->
                    OrbitSegmentPill(
                        label = filter.label,
                        selected = selectedFilter == filter,
                        onClick = { viewModel.setFilter(filter) },
                        modifier = Modifier.testTag("downloads_filter_${filter.name.lowercase()}")
                    )
                }
            }

            if (filteredDownloads.isEmpty()) {
                val isFilteredEmpty = downloads.isNotEmpty() && selectedFilter != DownloadFilter.ALL
                OrbitEmptyState(
                    title = if (isFilteredEmpty) {
                        stringResource(R.string.downloads_filter_empty_title)
                    } else {
                        stringResource(R.string.downloads_empty_title)
                    },
                    subtitle = null,
                    actionLabel = if (isFilteredEmpty) {
                        stringResource(R.string.action_show_all)
                    } else {
                        stringResource(R.string.downloads_new)
                    },
                    onActionClick = {
                        if (isFilteredEmpty) {
                            viewModel.setFilter(DownloadFilter.ALL)
                        } else {
                            showNewDownloadSheet = true
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 72.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = OrbitSpacing.md,
                        end = OrbitSpacing.md,
                        top = OrbitSpacing.xs,
                        bottom = 96.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    items(filteredDownloads, key = { it.id }) { item ->
                        DownloadItemCard(
                            item = item,
                            onOpen = { handleOpenDownload(item) },
                            onShare = { handleShareDownload(item) },
                            onPause = { viewModel.pauseDownload(item) },
                            onResume = { viewModel.resumeDownload(item) },
                            onRetry = { viewModel.retryDownload(item) },
                            onCancel = { viewModel.cancelDownload(item) },
                            onDelete = { viewModel.deleteDownload(item) }
                        )
                    }
                }
            }
        }
        }
    }

    pendingOpenChoice?.let { choice ->
        DownloadOpenWithSheet(
            file = choice.file,
            apps = choice.apps,
            onSelectApp = { app ->
                pendingOpenChoice = null
                if (!DownloadOpenHelper.launchWithApp(context, choice.file, app)) {
                    scope.launch { snackbarHostState.showSnackbar(openErrorMessage) }
                }
            },
            onShare = {
                pendingOpenChoice = null
                if (!DownloadOpenHelper.sharePreparedFile(context, choice.file)) {
                    scope.launch { snackbarHostState.showSnackbar(shareErrorMessage) }
                }
            },
            onDismiss = { pendingOpenChoice = null }
        )
    }

    if (showNewDownloadSheet) {
        DownloadConfirmSheet(
            initialUrl = "",
            initialFileName = "",
            initialMimeType = null,
            preferences = prefs,
            allowEditingUrl = true,
            onFolderPicked = viewModel::setDownloadFolder,
            onConfirmBeforeDownloadChanged = viewModel::setConfirmBeforeDownload,
            onConfirmStart = { url, fileName, mimeType, chunkCount, folderUri, folderLabel, wifiOnly ->
                viewModel.startDownload(
                    url = url,
                    fileName = fileName,
                    mimeType = mimeType,
                    chunkCount = chunkCount,
                    folderUri = folderUri,
                    folderLabel = folderLabel,
                    wifiOnly = wifiOnly
                )
                showNewDownloadSheet = false
            },
            onDismiss = { showNewDownloadSheet = false }
        )
    }

    if (showSettingsSheet) {
        DownloadSettingsSheet(
            preferences = prefs,
            onFolderPicked = viewModel::setDownloadFolder,
            onResetFolder = viewModel::resetDownloadFolder,
            onConfirmBeforeDownloadChanged = viewModel::setConfirmBeforeDownload,
            onChunkCountChanged = viewModel::setDownloadChunkCount,
            onWifiOnlyChanged = viewModel::setDownloadWifiOnly,
            onDownloadNotificationsChanged = viewModel::setDownloadNotificationsEnabled,
            onDismiss = { showSettingsSheet = false }
        )
    }
}
