package com.example.feature.settings.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.common.SearchEngine
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitRadioOptionRow
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.webengine.WebEngineBackend
import com.example.feature.browser.ui.RecentWallpapersSection
import com.example.feature.browser.ui.SetWallpaperUrlDialog
import com.example.feature.browser.ui.WallpaperAdjustDialog
import com.example.feature.browser.ui.WallpaperAdjustInput
import com.example.feature.browser.webview.PoolMemoryStats
import com.example.feature.passwords.autofill.SystemAutofillHelper
import com.example.feature.settings.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenSiteData: () -> Unit,
    onOpenShield: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenPasswords: () -> Unit,
    memoryStats: PoolMemoryStats = PoolMemoryStats(),
    liveTabsCount: Int = 1,
    sleepingTabsCount: Int = 0,
    awakeBackgroundTabsCount: Int = 0,
    onSleepBackgroundTabsNow: () -> Unit = {},
    onBack: () -> Unit
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val crashDiagnostics by viewModel.crashDiagnostics.collectAsStateWithLifecycle()
    val privateDnsStatus by viewModel.privateDnsStatus.collectAsStateWithLifecycle()
    val dohTestState by viewModel.dohTestState.collectAsStateWithLifecycle()
    val siteUnblockStatus by viewModel.siteUnblockStatus.collectAsStateWithLifecycle()
    val unblockTestState by viewModel.unblockTestState.collectAsStateWithLifecycle()
    val notificationPermission by viewModel.notificationPermission.collectAsStateWithLifecycle()
    val statusMessage by viewModel.cleanupScheduledMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var systemAutofillStatus by remember { mutableStateOf(SystemAutofillHelper.getStatus(context)) }
    var adjustInput by remember { mutableStateOf<WallpaperAdjustInput?>(null) }
    var showImageUrlDialog by remember { mutableStateOf(false) }
    val wallpaperPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            adjustInput = WallpaperAdjustInput.LocalUri(uri)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemAutofillStatus = SystemAutofillHelper.getStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(statusMessage) {
        if (!statusMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(statusMessage!!)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.settings_title),
                subtitle = null,
                onBackClick = onBack
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("settings_list"),
            contentPadding = PaddingValues(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            item {
                OrbitSectionHeader(title = "Appearance & Theme")
            }
            item {
                OrbitSurfaceCard {
                    Column(modifier = Modifier.padding(OrbitSpacing.xs)) {
                        com.example.core.datastore.AppThemeMode.entries.forEach { mode ->
                            OrbitRadioOptionRow(
                                title = if (mode == com.example.core.datastore.AppThemeMode.LIGHT) {
                                    "${mode.displayName} (Default)"
                                } else {
                                    mode.displayName
                                },
                                selected = prefs.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                radioTestTag = "theme_mode_${mode.name.lowercase()}"
                            )
                        }
                    }
                }
            }

            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_start_bg_section))
            }
            item {
                val localWallpaper = remember(prefs.startWallpaperUri) {
                    if (prefs.startWallpaperUri.startsWith("/")) {
                        java.io.File(prefs.startWallpaperUri).takeIf { it.exists() }
                    } else null
                }
                OrbitSurfaceCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(OrbitSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                    ) {
                        Text(
                            text = when {
                                prefs.startBackgroundMode == com.example.core.datastore.StartBackgroundMode.SOLID ->
                                    "Solid Color"
                                localWallpaper != null ->
                                    "Custom Image (${com.example.core.common.FormatUtils.formatByteSize(localWallpaper.length())})"
                                prefs.startWallpaperUri == com.example.core.datastore.DEFAULT_START_WALLPAPER_URL ->
                                    "Default Image"
                                else ->
                                    if (com.example.core.datastore.isBuiltInWallpaperUrl(prefs.startWallpaperUri)) "Built-in Image" else "Custom Image URL"
                            },
                            style = MaterialTheme.typography.titleSmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                        ) {
                            OrbitSecondaryButton(
                                text = "Solid",
                                icon = Icons.Rounded.FormatColorFill,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                onClick = {
                                    viewModel.setStartBackgroundMode(com.example.core.datastore.StartBackgroundMode.SOLID)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_bg_solid_button")
                            )
                            OrbitSecondaryButton(
                                text = stringResource(R.string.customize_pick_local_image),
                                icon = Icons.Rounded.Image,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                onClick = {
                                    wallpaperPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_bg_local_button")
                            )
                            OrbitSecondaryButton(
                                text = stringResource(R.string.customize_url_label),
                                icon = Icons.Rounded.Link,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                onClick = { showImageUrlDialog = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_bg_url_button")
                            )
                        }
                        RecentWallpapersSection(
                            recentWallpapers = prefs.recentWallpapers,
                            activeWallpaperUri = prefs.startWallpaperUri,
                            backgroundMode = prefs.startBackgroundMode,
                            onSelectRecent = viewModel::applyWallpaperUrlOrPreset,
                            onRemoveRecent = viewModel::removeRecentWallpaper,
                            onClearAll = viewModel::clearRecentWallpapers
                        )
                        val hasCustomBackground =
                            prefs.startBackgroundMode != com.example.core.datastore.StartBackgroundMode.IMAGE ||
                                (prefs.startWallpaperUri.isNotBlank() &&
                                    prefs.startWallpaperUri != com.example.core.datastore.DEFAULT_START_WALLPAPER_URL)
                        if (hasCustomBackground) {
                            OrbitSecondaryButton(
                                text = "Reset Default",
                                icon = Icons.Rounded.Refresh,
                                onClick = viewModel::resetWallpaperToDefault,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_bg_reset_button")
                            )
                        }
                    }
                }
            }

            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_search_engine))
            }
            item {
                OrbitSurfaceCard {
                    Column(modifier = Modifier.padding(OrbitSpacing.xs)) {
                        SearchEngine.entries.forEach { engine ->
                            OrbitRadioOptionRow(
                                title = engine.displayName,
                                leadingIcon = Icons.Rounded.Search,
                                selected = prefs.searchEngine == engine,
                                onClick = { viewModel.setSearchEngine(engine) },
                                radioTestTag = "search_engine_${engine.id}"
                            )
                        }
                    }
                }
            }

            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_privacy))
            }
            item {
                OrbitSettingSwitchRow(
                    title = "Tracker & Ad Shield",
                    icon = Icons.Rounded.Shield,
                    checked = prefs.blockTrackers,
                    onCheckedChange = viewModel::setBlockTrackers,
                    testTag = "setting_block_trackers"
                )
            }
            item {
                OrbitSettingSwitchRow(
                    title = "Cosmetic Element Filtering",
                    icon = Icons.Rounded.AutoFixHigh,
                    checked = prefs.cosmeticFilteringEnabled,
                    onCheckedChange = viewModel::setCosmeticFilteringEnabled,
                    testTag = "setting_cosmetic_filtering"
                )
            }
            item {
                OrbitSurfaceCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(OrbitSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                    ) {
                        OrbitSecondaryButton(
                            text = "Manage Filter Lists (${prefs.shieldUpdateInterval.shortLabel} · ${if (prefs.shieldSyncWifiOnly) "Wi-Fi" else "Any"})",
                            icon = Icons.Rounded.Shield,
                            onClick = onOpenShield,
                            modifier = Modifier.fillMaxWidth().testTag("settings_open_shield_button")
                        )
                        OrbitSecondaryButton(
                            text = "Password Manager & Autofill Vault",
                            icon = Icons.Rounded.Key,
                            onClick = onOpenPasswords,
                            modifier = Modifier.fillMaxWidth().testTag("settings_open_passwords_button")
                        )
                        if (systemAutofillStatus.isSupported) {
                            OrbitSecondaryButton(
                                text = if (systemAutofillStatus.isOrbitEnabled) {
                                    "${stringResource(R.string.autofill_settings_title)} · ${stringResource(R.string.autofill_status_active)}"
                                } else {
                                    stringResource(R.string.autofill_action_enable)
                                },
                                icon = Icons.Rounded.Key,
                                onClick = {
                                    runCatching { context.startActivity(SystemAutofillHelper.buildRequestSetAutofillIntent(context)) }
                                        .onFailure { viewModel.reportStatusMessage("System Autofill settings unavailable on this device") }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("settings_system_autofill_button")
                            )
                        }
                    }
                }
            }
            item {
                OrbitSectionHeader(title = "Site Unblock · DoH & Private DNS")
            }
            item {
                DnsPrivacySection(
                    selectedDohProvider = prefs.dohProvider,
                    dohTestState = dohTestState,
                    privateDnsStatus = privateDnsStatus,
                    onSelectDohProvider = viewModel::setDohProvider,
                    onTestDoh = viewModel::testDohResolution,
                    onOpenPrivateDnsSettings = viewModel::openPrivateDnsSettings,
                    onNotify = viewModel::reportStatusMessage,
                    selectedUnblockMode = prefs.siteUnblockMode,
                    siteUnblockStatus = siteUnblockStatus,
                    unblockTestState = unblockTestState,
                    onSelectUnblockMode = viewModel::setSiteUnblockMode,
                    onTestUnblockEngine = viewModel::testSiteUnblockEngine
                )
            }
            item {
                OrbitSettingSwitchRow(
                    title = "Enable JavaScript",
                    icon = Icons.Rounded.Code,
                    checked = prefs.javaScriptEnabled,
                    onCheckedChange = viewModel::setJavaScriptEnabled,
                    testTag = "setting_javascript"
                )
            }
            item {
                OrbitSettingSwitchRow(
                    title = "Clear History on Exit",
                    icon = Icons.Rounded.DeleteSweep,
                    checked = prefs.clearHistoryOnExit,
                    onCheckedChange = viewModel::setClearHistoryOnExit,
                    testTag = "setting_clear_on_exit"
                )
            }

            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_engine))
            }
            item {
                OrbitSurfaceCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(OrbitSpacing.md)
                    ) {
                        Text(
                            text = "Active Backend: ${WebEngineBackend.ANDROID_SYSTEM_WEBVIEW.displayName}",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
            }
            item {
                OrbitSettingSwitchRow(
                    title = "Force Dark Web Pages",
                    icon = Icons.Rounded.DarkMode,
                    checked = prefs.forceDarkWeb,
                    onCheckedChange = viewModel::setForceDarkWeb,
                    testTag = "setting_force_dark_web"
                )
            }
            item {
                OrbitSettingSwitchRow(
                    title = "Desktop Mode by Default",
                    icon = Icons.Rounded.DesktopWindows,
                    checked = prefs.desktopModeDefault,
                    onCheckedChange = viewModel::setDesktopModeDefault,
                    testTag = "setting_desktop_default"
                )
            }
            item {
                OrbitSettingSwitchRow(
                    title = stringResource(R.string.settings_keep_mobile_in_browser),
                    subtitle = stringResource(R.string.settings_keep_mobile_in_browser_subtitle),
                    icon = Icons.Rounded.PhoneAndroid,
                    checked = prefs.keepMobileSitesInBrowser,
                    onCheckedChange = viewModel::setKeepMobileSitesInBrowser,
                    testTag = "setting_keep_mobile_in_browser"
                )
            }
            item {
                OrbitSettingSwitchRow(
                    title = "Tab Card Previews",
                    icon = Icons.Rounded.PhotoLibrary,
                    checked = prefs.tabPreviewEnabled,
                    onCheckedChange = viewModel::setTabPreviewEnabled,
                    testTag = "setting_tab_previews"
                )
            }
            item {
                OrbitSettingSwitchRow(
                    title = stringResource(R.string.settings_hide_bars_on_scroll),
                    icon = Icons.Rounded.UnfoldLess,
                    checked = prefs.hideBarsOnScroll,
                    onCheckedChange = viewModel::setHideBarsOnScroll,
                    testTag = "setting_hide_bars_on_scroll"
                )
            }

            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_memory_section))
            }
            item {
                MemorySaverSettingsSection(
                    preferences = prefs,
                    memoryStats = memoryStats,
                    liveTabsCount = liveTabsCount,
                    sleepingTabsCount = sleepingTabsCount,
                    awakeBackgroundTabsCount = awakeBackgroundTabsCount,
                    onRamSaverEnabledChange = viewModel::setRamSaverEnabled,
                    onRamSaverLevelChange = viewModel::setRamSaverLevel,
                    onSleepBackgroundTabsNow = onSleepBackgroundTabsNow
                )
            }

            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_notifications))
            }
            item {
                NotificationSettingsSection(
                    preferences = prefs,
                    permissionSnapshot = notificationPermission,
                    onRefreshPermissionStatus = viewModel::refreshNotificationPermission,
                    onNotificationsEnabledChange = viewModel::setNotificationsEnabled,
                    onDownloadNotificationsEnabledChange = viewModel::setDownloadNotificationsEnabled,
                    onPrivateDownloadNotificationsEnabledChange = viewModel::setPrivateDownloadNotificationsEnabled,
                    onOpenSystemSettings = viewModel::openSystemNotificationSettings,
                    onSendTestNotification = viewModel::sendTestNotification,
                    onPermissionResult = viewModel::onNotificationPermissionResult
                )
            }

            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_maintenance))
            }
            item {
                OrbitSurfaceCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(OrbitSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                    ) {
                        OrbitSecondaryButton(
                            text = "Downloads (${prefs.downloadFolderLabel} · ${prefs.downloadChunkCount}x)",
                            icon = Icons.Rounded.Download,
                            onClick = onOpenDownloads,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_open_downloads_button")
                        )
                        OrbitSecondaryButton(
                            text = "Manage Site Data, Cookies & Cache",
                            icon = Icons.Rounded.Storage,
                            onClick = onOpenSiteData,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_open_site_data_button")
                        )
                        OrbitPrimaryButton(
                            text = stringResource(R.string.settings_run_cleanup),
                            icon = Icons.Rounded.CleaningServices,
                            onClick = viewModel::triggerImmediateMaintenance,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_maintenance_button")
                        )
                    }
                }
            }

            item {
                SettingsDiagnosticsSection(
                    crashDiagnostics = crashDiagnostics,
                    onClearCrashLogs = viewModel::clearCrashLogs
                )
            }
        }
    }

    if (showImageUrlDialog) {
        SetWallpaperUrlDialog(
            initialUrl = prefs.startWallpaperUri,
            onDismiss = { showImageUrlDialog = false },
            onApplyDirectUrl = { newUrl ->
                showImageUrlDialog = false
                viewModel.applyWallpaperUrlOrPreset(newUrl)
            },
            onCropUrl = { newUrl ->
                showImageUrlDialog = false
                adjustInput = WallpaperAdjustInput.WebUrl(newUrl)
            }
        )
    }

    adjustInput?.let { pendingInput ->
        WallpaperAdjustDialog(
            input = pendingInput,
            onSaved = { savedPath ->
                adjustInput = null
                viewModel.applySavedExternalWallpaper(savedPath)
            },
            onError = { msg -> viewModel.reportStatusMessage(msg) },
            onDismiss = { adjustInput = null }
        )
    }
}
