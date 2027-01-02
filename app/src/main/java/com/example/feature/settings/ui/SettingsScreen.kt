package com.example.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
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
import com.example.core.ui.components.OrbitGroupDivider
import com.example.core.ui.components.OrbitGroupedSwitchRow
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitRadioOptionRow
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSettingNavRow
import com.example.core.ui.components.OrbitSurfaceCard
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import com.example.core.ui.components.OrbitCategoryRailItem
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.LocalOrbitWindowInfo
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.core.webengine.WebEngineBackend
import com.example.feature.browser.webview.PoolMemoryStats
import com.example.feature.passwords.autofill.SystemAutofillHelper
import com.example.feature.passwords.ui.BrowserAutofillSettingsSection
import com.example.feature.settings.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenSiteData: () -> Unit,
    onOpenShield: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenPasswords: () -> Unit,
    onOpenExtensions: () -> Unit = {},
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
        val message = statusMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearStatusMessage()
        }
    }

    val windowInfo = LocalOrbitWindowInfo.current
    val useTwoPane = windowInfo.useTwoPaneLayout
    var selectedCategoryName by rememberSaveable {
        mutableStateOf(SettingsCategory.APPEARANCE.name)
    }
    val selectedCategory = remember(selectedCategoryName) {
        SettingsCategory.entries.firstOrNull { it.name == selectedCategoryName }
            ?: SettingsCategory.APPEARANCE
    }
    val showCategory: (SettingsCategory) -> Boolean = { category ->
        !useTwoPane || selectedCategory == category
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
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (useTwoPane) {
                Column(
                    modifier = Modifier
                        .width(248.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.sm)
                        .testTag("settings_category_rail"),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                ) {
                    SettingsCategory.entries.forEach { category ->
                        OrbitCategoryRailItem(
                            title = stringResource(category.titleRes),
                            icon = category.icon,
                            selected = selectedCategory == category,
                            onClick = { selectedCategoryName = category.name },
                            modifier = Modifier.testTag("settings_category_${category.name.lowercase()}")
                        )
                    }
                }
                VerticalDivider(
                    thickness = OrbitBorders.Divider,
                    color = OrbitTheme.palette.hairline
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.TopCenter
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)
                        .testTag("settings_list"),
                    contentPadding = PaddingValues(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    if (showCategory(SettingsCategory.APPEARANCE)) {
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
                SettingsStartBackgroundSection(
                    prefs = prefs,
                    onSetStartBackgroundMode = viewModel::setStartBackgroundMode,
                    onApplyWallpaperUrlOrPreset = viewModel::applyWallpaperUrlOrPreset,
                    onApplySavedExternalWallpaper = viewModel::applySavedExternalWallpaper,
                    onRemoveRecentWallpaper = viewModel::removeRecentWallpaper,
                    onClearRecentWallpapers = viewModel::clearRecentWallpapers,
                    onResetWallpaperToDefault = viewModel::resetWallpaperToDefault,
                    onReportStatusMessage = viewModel::reportStatusMessage
                )
            }

            }

            if (showCategory(SettingsCategory.PRIVACY)) {
            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_search_engine))
            }
            item {
                OrbitSurfaceCard {
                    Column(modifier = Modifier.padding(OrbitSpacing.xs)) {
                        SearchEngine.entries.forEach { engine ->
                            OrbitRadioOptionRow(
                                title = engine.displayName,
                                leadingIcon = Icons.Outlined.Search,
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
                OrbitSurfaceCard {
                    Column {
                        OrbitGroupedSwitchRow(
                            title = "Tracker & Ad Shield",
                            icon = Icons.Outlined.Shield,
                            checked = prefs.blockTrackers,
                            onCheckedChange = viewModel::setBlockTrackers,
                            testTag = "setting_block_trackers"
                        )
                        OrbitGroupDivider()
                        OrbitGroupedSwitchRow(
                            title = "Cosmetic Element Filtering",
                            icon = Icons.Outlined.AutoFixHigh,
                            checked = prefs.cosmeticFilteringEnabled,
                            onCheckedChange = viewModel::setCosmeticFilteringEnabled,
                            testTag = "setting_cosmetic_filtering"
                        )
                        OrbitGroupDivider()
                        OrbitGroupedSwitchRow(
                            title = stringResource(R.string.settings_https_first_title),
                            icon = Icons.Outlined.Lock,
                            checked = prefs.httpsFirstMode,
                            onCheckedChange = viewModel::setHttpsFirstMode,
                            infoText = stringResource(R.string.settings_https_first_subtitle),
                            infoTestTag = "info_https_first_mode",
                            testTag = "setting_https_first_mode"
                        )
                        OrbitGroupDivider()
                        OrbitSettingNavRow(
                            title = "Manage Filter Lists",
                            trailingText = "${prefs.shieldUpdateInterval.shortLabel} · ${if (prefs.shieldSyncWifiOnly) "Wi-Fi" else "Any"}",
                            icon = Icons.Outlined.Shield,
                            onClick = onOpenShield,
                            testTag = "settings_open_shield_button"
                        )
                        OrbitGroupDivider()
                        OrbitSettingNavRow(
                            title = "Password Manager & Autofill Vault",
                            icon = Icons.Outlined.Key,
                            onClick = onOpenPasswords,
                            testTag = "settings_open_passwords_button"
                        )
                    }
                }
            }
            item {
                BrowserAutofillSettingsSection(
                    prefs = prefs,
                    systemAutofillStatus = systemAutofillStatus,
                    onSystemAutofillEnabledChange = viewModel::setSystemAutofillEnabled,
                    onSystemAutofillInPrivateTabsChange = viewModel::setSystemAutofillInPrivateTabs,
                    onBrowserAutofillModeChange = viewModel::setBrowserAutofillMode,
                    onOpenSystemAutofillSettings = {
                        if (!SystemAutofillHelper.openSystemAutofillSettings(context)) {
                            viewModel.reportStatusMessage("System Autofill settings unavailable on this device")
                        }
                    }
                )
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
                OrbitSurfaceCard {
                    Column {
                        OrbitGroupedSwitchRow(
                            title = "Enable JavaScript",
                            icon = Icons.Outlined.Code,
                            checked = prefs.javaScriptEnabled,
                            onCheckedChange = viewModel::setJavaScriptEnabled,
                            testTag = "setting_javascript"
                        )
                        OrbitGroupDivider()
                        OrbitGroupedSwitchRow(
                            title = "Clear History on Exit",
                            icon = Icons.Outlined.DeleteSweep,
                            checked = prefs.clearHistoryOnExit,
                            onCheckedChange = viewModel::setClearHistoryOnExit,
                            testTag = "setting_clear_on_exit"
                        )
                    }
                }
            }

            }

            if (showCategory(SettingsCategory.ENGINE)) {
            item {
                OrbitSectionHeader(title = stringResource(R.string.settings_engine))
            }
            item {
                SettingsEngineCard(onOpenExtensions = onOpenExtensions)
            }
            item {
                OrbitSurfaceCard {
                    Column {
                        OrbitGroupedSwitchRow(
                            title = "Force Dark Web Pages",
                            icon = Icons.Outlined.DarkMode,
                            checked = prefs.forceDarkWeb,
                            onCheckedChange = viewModel::setForceDarkWeb,
                            testTag = "setting_force_dark_web"
                        )
                        OrbitGroupDivider()
                        OrbitGroupedSwitchRow(
                            title = "Desktop Mode by Default",
                            icon = Icons.Outlined.DesktopWindows,
                            checked = prefs.desktopModeDefault,
                            onCheckedChange = viewModel::setDesktopModeDefault,
                            testTag = "setting_desktop_default"
                        )
                        OrbitGroupDivider()
                        OrbitGroupedSwitchRow(
                            title = stringResource(R.string.settings_keep_mobile_in_browser),
                            icon = Icons.Outlined.PhoneAndroid,
                            checked = prefs.keepMobileSitesInBrowser,
                            onCheckedChange = viewModel::setKeepMobileSitesInBrowser,
                            infoText = stringResource(R.string.settings_keep_mobile_in_browser_subtitle),
                            infoTestTag = "info_keep_mobile_in_browser",
                            testTag = "setting_keep_mobile_in_browser"
                        )
                        OrbitGroupDivider()
                        OrbitGroupedSwitchRow(
                            title = "Tab Card Previews",
                            icon = Icons.Outlined.PhotoLibrary,
                            checked = prefs.tabPreviewEnabled,
                            onCheckedChange = viewModel::setTabPreviewEnabled,
                            testTag = "setting_tab_previews"
                        )
                        OrbitGroupDivider()
                        OrbitGroupedSwitchRow(
                            title = stringResource(R.string.settings_hide_bars_on_scroll),
                            icon = Icons.Outlined.UnfoldLess,
                            checked = prefs.hideBarsOnScroll,
                            onCheckedChange = viewModel::setHideBarsOnScroll,
                            testTag = "setting_hide_bars_on_scroll"
                        )
                    }
                }
            }

            }

            if (showCategory(SettingsCategory.SYSTEM)) {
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
                    Column {
                        OrbitSettingNavRow(
                            title = stringResource(R.string.downloads_title),
                            subtitle = prefs.downloadFolderLabel,
                            trailingText = "${prefs.downloadChunkCount}x",
                            icon = Icons.Outlined.Download,
                            onClick = onOpenDownloads,
                            testTag = "settings_open_downloads_button"
                        )
                        OrbitGroupDivider()
                        OrbitSettingNavRow(
                            title = stringResource(R.string.settings_site_permissions_title),
                            icon = Icons.Outlined.Storage,
                            onClick = onOpenSiteData,
                            infoText = stringResource(R.string.settings_site_permissions_subtitle),
                            infoTestTag = "info_site_permissions",
                            testTag = "settings_open_site_data_button"
                        )
                        OrbitGroupDivider(insetStart = false)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm)
                        ) {
                            OrbitPrimaryButton(
                                text = stringResource(R.string.settings_run_cleanup),
                                icon = Icons.Outlined.CleaningServices,
                                onClick = viewModel::triggerImmediateMaintenance,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("run_maintenance_button")
                            )
                        }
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
            }
        }
    }
}

private enum class SettingsCategory(
    val titleRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    APPEARANCE(R.string.settings_cat_appearance, Icons.Outlined.Palette),
    PRIVACY(R.string.settings_cat_privacy, Icons.Outlined.Shield),
    ENGINE(R.string.settings_cat_engine, Icons.Outlined.Tune),
    SYSTEM(R.string.settings_cat_system, Icons.Outlined.Memory)
}

@Composable
internal fun SettingsEngineCard(
    onOpenExtensions: () -> Unit
) {
    OrbitSurfaceCard {
        Column {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.sm)
            ) {
                Text(
                    text = "Active Backend: ${WebEngineBackend.MOZILLA_GECKOVIEW.displayName}",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            OrbitGroupDivider(insetStart = false)
            OrbitSettingNavRow(
                title = stringResource(R.string.settings_manage_extensions),
                icon = Icons.Outlined.Extension,
                onClick = onOpenExtensions,
                testTag = "settings_open_extensions_button"
            )
        }
    }
}
