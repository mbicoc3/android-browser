package com.example.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.di.AppContainer
import com.example.core.navigation.BrowserRoutes
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.theme.ProvideOrbitWindowInfo
import com.example.feature.bookmarks.ui.BookmarksScreen
import com.example.feature.bookmarks.viewmodel.BookmarksViewModel
import com.example.feature.browser.ui.BrowserScreen
import com.example.feature.browser.ui.HomeCustomizeScreen
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.collections.ui.ImageCollectionsScreen
import com.example.feature.collections.viewmodel.ImageCollectionsViewModel
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.ui.DownloadsScreen
import com.example.feature.downloads.viewmodel.DownloadsViewModel
import com.example.feature.extensions.ui.ExtensionPermissionDialog
import com.example.feature.extensions.ui.ExtensionPopupSheet
import com.example.feature.extensions.ui.ExtensionsScreen
import com.example.feature.extensions.viewmodel.ExtensionsViewModel
import com.example.feature.history.ui.HistoryScreen
import com.example.feature.history.viewmodel.HistoryViewModel
import com.example.feature.offline.ui.OfflinePagesScreen
import com.example.feature.offline.viewmodel.OfflinePagesViewModel
import com.example.feature.passwords.ui.PasswordsScreen
import com.example.feature.passwords.viewmodel.PasswordsViewModel
import com.example.feature.sandbox.ui.SandboxesScreen
import com.example.feature.sandbox.viewmodel.SandboxesViewModel
import com.example.feature.settings.ui.SettingsScreen
import com.example.feature.settings.viewmodel.SettingsViewModel
import com.example.feature.shield.ui.ShieldScreen
import com.example.feature.shield.viewmodel.ShieldViewModel
import com.example.feature.snapshots.ui.SessionSnapshotsScreen
import com.example.feature.snapshots.viewmodel.SessionSnapshotsViewModel
import com.example.feature.sitedata.ui.SiteDataScreen
import com.example.feature.sitedata.viewmodel.SiteDataViewModel
import com.example.feature.tabs.ui.TabsScreen
import com.example.feature.tools.ui.ToolsHubScreen
import com.example.feature.vault.ui.PrivacyVaultScreen
import com.example.feature.vault.viewmodel.VaultViewModel
import kotlinx.coroutines.launch

@Composable
fun OrbitNavHost(
    navController: NavHostController,
    container: AppContainer,
    browserViewModel: BrowserViewModel,
    tabsStateProvider: () -> Pair<List<com.example.feature.browser.model.BrowserTabModel>, String>,
    sessionPool: OrbitSessionPool,
    externalOpenRequestId: Int = 0,
    pendingNavigateRoute: String? = null,
    onConsumedNavigateRoute: () -> Unit = {}
) {
    val extensionState by container.extensionManager.uiState.collectAsStateWithLifecycle()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val isBrowserRouteActive = currentBackStackEntry?.destination?.route == BrowserRoutes.BROWSER
    val coroutineScope = rememberCoroutineScope()
    val navigateSingleTop: (String) -> Unit = { route ->
        navController.navigate(route) {
            launchSingleTop = true
        }
    }
    val navigateBackToBrowser: () -> Unit = {
        if (!navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)) {
            navigateSingleTop(BrowserRoutes.BROWSER)
        }
    }

    LaunchedEffect(externalOpenRequestId) {
        if (externalOpenRequestId > 0) {
            navigateBackToBrowser()
        }
    }

    LaunchedEffect(pendingNavigateRoute) {
        val target = pendingNavigateRoute
        if (!target.isNullOrBlank()) {
            navigateSingleTop(target)
            onConsumedNavigateRoute()
        }
    }

    ProvideOrbitWindowInfo {
    NavHost(
        navController = navController,
        startDestination = BrowserRoutes.BROWSER
    ) {
        composable(BrowserRoutes.BROWSER) {
            BrowserScreen(
                viewModel = browserViewModel,
                sessionPool = sessionPool,
                passwordCoordinator = container.browserPasswordCoordinator,
                localVaultRepository = container.localVaultRepository,
                biometricHelper = container.vaultBiometricHelper,
                protonPassIntegration = container.protonPassIntegration,
                onToggleBlockTrackers = { enabled ->
                    coroutineScope.launch {
                        container.preferencesDataStore.setBlockTrackers(enabled)
                    }
                },
                onToggleCosmeticFiltering = { enabled ->
                    coroutineScope.launch {
                        container.preferencesDataStore.setCosmeticFilteringEnabled(enabled)
                    }
                },
                onSaveBookmark = { title, url ->
                    coroutineScope.launch {
                        container.bookmarkRepository.addOrUpdate(title, url)
                    }
                },
                onCollectImage = { title, imageUrl, sourcePageUrl ->
                    coroutineScope.launch {
                        container.imageCollectionRepository.collectImage(
                            title = title,
                            imageUrl = imageUrl,
                            sourcePageUrl = sourcePageUrl
                        )
                    }
                },
                onSaveOfflinePage = { session, title, url ->
                    container.offlinePagesRepository.saveCurrentWebPage(session, title, url)
                },
                onDownloadFolderPicked = { uri ->
                    coroutineScope.launch {
                        container.downloadRepository.setDownloadFolder(uri)
                    }
                },
                onConfirmBeforeDownloadChanged = { enabled ->
                    coroutineScope.launch {
                        container.downloadRepository.setConfirmBeforeDownload(enabled)
                    }
                },
                onEnqueueDownload = { url, fileName, mimeType, chunkCount, folderUri, folderLabel, wifiOnly, isPrivateTab, stagedFilePath, userAgent, refererUrl, cookieHeader ->
                    coroutineScope.launch {
                        container.downloadRepository.enqueueDownload(
                            url = url,
                            suggestedFileName = fileName,
                            mimeType = mimeType,
                            chunkCountOverride = chunkCount,
                            targetFolderUriOverride = folderUri,
                            targetFolderLabelOverride = folderLabel,
                            wifiOnlyOverride = wifiOnly,
                            isPrivateTab = isPrivateTab,
                            stagedFilePath = stagedFilePath,
                            userAgent = userAgent,
                            refererUrl = refererUrl,
                            cookieHeader = cookieHeader
                        )
                    }
                },
                onScrapeImages = { targetUrl ->
                    navigateSingleTop(BrowserRoutes.imageCollectionsRoute(targetUrl))
                },
                onInstallExtensionFromUrl = container.extensionManager::installFromUrl,
                activePopupExtensions = extensionState.activePopupCapableExtensions,
                enabledExtensions = extensionState.activeEnabledExtensions,
                onOpenExtensionPopup = container.extensionManager::openExtensionAction,
                onOpenExtensionOptions = container.extensionManager::openExtensionOptions,
                extensionStatusMessage = if (isBrowserRouteActive) extensionState.statusMessage else null,
                onClearExtensionStatusMessage = container.extensionManager::clearStatusMessage,
                mediaDownloaderFeature = container.mediaDownloader,
                imageExportFeature = container.imageExporter,
                onNavigateToRoute = navigateSingleTop,
                onOpenTabs = { navigateSingleTop(BrowserRoutes.TABS) }
            )
        }

        composable(BrowserRoutes.TABS) {
            val browserState by browserViewModel.uiState.collectAsStateWithLifecycle()
            val preferences = browserState.preferences
            val previewVersions by sessionPool.previewStore.tabVersions.collectAsStateWithLifecycle()
            val tabs = browserState.tabs.ifEmpty { tabsStateProvider().first }
            val activeTabId = browserState.activeTabId.ifBlank { tabsStateProvider().second }
            TabsScreen(
                tabs = tabs,
                activeTabId = activeTabId,
                tabViewMode = preferences.tabViewMode,
                tabPreviewEnabled = preferences.tabPreviewEnabled,
                themeMode = preferences.themeMode,
                startBackgroundMode = preferences.startBackgroundMode,
                startWallpaperUri = preferences.startWallpaperUri,
                previewProvider = { tabId, url ->
                    previewVersions[tabId].let { sessionPool.getPreviewBitmap(tabId, url) }
                },
                onChangeViewMode = { mode ->
                    coroutineScope.launch {
                        container.preferencesDataStore.setTabViewMode(mode)
                    }
                },
                onSelectTab = { tabId ->
                    browserViewModel.selectTab(tabId)
                    navController.popBackStack()
                },
                onCloseTab = browserViewModel::closeTab,
                onCloseTabs = browserViewModel::closeTabs,
                onNewTab = { isIncognito ->
                    browserViewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito)
                    navController.popBackStack()
                },
                onCloseAll = {
                    browserViewModel.closeAllTabs()
                    navController.popBackStack()
                },
                onOpenSandboxes = { navigateSingleTop(BrowserRoutes.SANDBOXES) },
                onOpenSnapshots = { navigateSingleTop(BrowserRoutes.SESSION_SNAPSHOTS) },
                tabGroups = browserState.tabGroups,
                onNewTabInGroup = { groupId, isIncognito ->
                    browserViewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito, groupId = groupId)
                    navController.popBackStack()
                },
                onCreateGroupForTab = browserViewModel::createGroupForTab,
                onCreateGroupForTabs = browserViewModel::createGroupForTabs,
                onAssignTabToGroup = browserViewModel::assignTabToGroup,
                onAssignTabsToGroup = browserViewModel::assignTabsToGroup,
                onRemoveTabFromGroup = browserViewModel::removeTabFromGroup,
                onRemoveTabsFromGroups = browserViewModel::removeTabsFromGroups,
                onRenameRecolorGroup = browserViewModel::renameAndRecolorGroup,
                onToggleGroupCollapsed = browserViewModel::toggleGroupCollapsed,
                onUngroupTabs = browserViewModel::ungroupAllInGroup,
                onCloseGroup = browserViewModel::closeGroupAndTabs,
                onAutoGroupTabs = browserViewModel::autoGroupTabsByDomain,
                onSleepInactiveTabs = { isInc -> browserViewModel.sleepAllInactiveTabs(isInc) },
                onSleepTabs = browserViewModel::sleepTabs,
                recentlyClosedTabs = browserState.recentlyClosedTabs,
                lastClosedUndoEvent = browserState.lastClosedUndoEvent,
                onUndoCloseTab = { browserViewModel.undoLastCloseTab() },
                onRestoreClosedTab = { recordId ->
                    val restoredId = browserViewModel.restoreClosedTab(recordId)
                    if (restoredId != null) {
                        navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                    }
                },
                onRemoveRecentlyClosedTab = browserViewModel::removeRecentlyClosedTab,
                onClearRecentlyClosedTabs = browserViewModel::clearRecentlyClosedTabs,
                onDismissClosedUndoEvent = browserViewModel::dismissClosedUndoEvent,
                onCloseDuplicateTabs = browserViewModel::closeDuplicateTabs,
                onDuplicateTabs = { ids -> browserViewModel.duplicateTabs(ids) },
                onRestoreLastClosedTab = {
                    val restoredId = browserViewModel.restoreLastClosedTab()
                    if (restoredId != null) {
                        navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                    }
                },
                statusBanner = browserState.statusBanner,
                onDismissBanner = browserViewModel::dismissBanner,
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.BOOKMARKS) {
            val vm: BookmarksViewModel = viewModel(factory = container.bookmarksViewModelFactory())
            BookmarksScreen(
                viewModel = vm,
                onOpenUrl = { url ->
                    browserViewModel.loadUrlInActiveTab(url)
                    navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.SESSION_SNAPSHOTS) {
            val vm: SessionSnapshotsViewModel = viewModel(factory = container.sessionSnapshotsViewModelFactory())
            val browserState by browserViewModel.uiState.collectAsStateWithLifecycle()
            SessionSnapshotsScreen(
                viewModel = vm,
                liveTabs = browserState.tabs,
                liveGroups = browserState.tabGroups,
                liveActiveTabId = browserState.activeTabId,
                onRestoreSnapshot = { snapshot, replaceCurrent ->
                    browserViewModel.restoreSessionSnapshot(snapshot, replaceCurrent)
                    navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                },
                onOpenSingleUrl = { url ->
                    browserViewModel.openUrlInNewTab(url, isIncognito = false)
                    navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = BrowserRoutes.IMAGE_COLLECTIONS_PATTERN,
            arguments = listOf(
                navArgument("scrapeUrl") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val scrapeUrlArg = backStackEntry.arguments?.getString("scrapeUrl")
            val vm: ImageCollectionsViewModel = viewModel(
                factory = container.imageCollectionsViewModelFactory(scrapeUrlArg)
            )
            ImageCollectionsScreen(
                viewModel = vm,
                onOpenUrl = { url ->
                    browserViewModel.loadUrlInActiveTab(url)
                    navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                },
                onDownloadUrl = { url ->
                    val fileName = DownloadUriHelper.safeGuessFileName(url, null, null)
                    coroutineScope.launch {
                        container.downloadRepository.enqueueDownload(
                            url = url,
                            suggestedFileName = fileName
                        )
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.HISTORY) {
            val vm: HistoryViewModel = viewModel(factory = container.historyViewModelFactory())
            HistoryScreen(
                viewModel = vm,
                onOpenUrl = { url ->
                    browserViewModel.loadUrlInActiveTab(url)
                    navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.OFFLINE_PAGES) {
            val vm: OfflinePagesViewModel = viewModel(factory = container.offlinePagesViewModelFactory())
            OfflinePagesScreen(
                viewModel = vm,
                onOpenOfflineUrl = { fileUrl ->
                    browserViewModel.loadUrlInActiveTab(fileUrl)
                    navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.DOWNLOADS) {
            val vm: DownloadsViewModel = viewModel(factory = container.downloadsViewModelFactory())
            DownloadsScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onInstallExtensionUri = { uri ->
                    container.extensionManager.installFromContentUri(uri)
                    navigateSingleTop(BrowserRoutes.EXTENSIONS)
                }
            )
        }

        composable(BrowserRoutes.PRIVACY_VAULT) {
            val vm: VaultViewModel = viewModel(factory = container.vaultViewModelFactory())
            PrivacyVaultScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.PASSWORDS) {
            val vm: PasswordsViewModel = viewModel(factory = container.passwordsViewModelFactory())
            PasswordsScreen(
                viewModel = vm,
                biometricHelper = container.vaultBiometricHelper,
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.SHIELD) {
            val vm: ShieldViewModel = viewModel(factory = container.shieldViewModelFactory())
            ShieldScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = BrowserRoutes.SITE_DATA_PATTERN,
            arguments = listOf(
                navArgument("origin") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val originArg = backStackEntry.arguments?.getString("origin")
            val vm: SiteDataViewModel = viewModel(
                factory = container.siteDataViewModelFactory(
                    sessionPool = sessionPool,
                    initialOrigin = originArg
                )
            )
            SiteDataScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.SANDBOXES) {
            val vm: SandboxesViewModel = viewModel(factory = container.sandboxesViewModelFactory())
            SandboxesScreen(
                viewModel = vm,
                nextSuggestedColorHex = container.sandboxRepository::nextSuggestedColorHex,
                onOpenSandboxTab = { sandbox ->
                    browserViewModel.openUrlInSandbox(sandbox.startUrl, sandbox)
                    navController.popBackStack(BrowserRoutes.BROWSER, inclusive = false)
                },
                onBeforeDeleteCloseTabs = { sandboxId ->
                    browserViewModel.closeTabsForSandbox(sandboxId)
                },
                onAfterClearSandboxData = { sandboxId ->
                    browserViewModel.onSandboxDataCleared(sandboxId)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.SETTINGS) {
            val vm: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory())
            val browserState by browserViewModel.uiState.collectAsStateWithLifecycle()
            val memoryStats by sessionPool.memoryStats.collectAsStateWithLifecycle()
            val sleepingTabsCount = browserState.tabs.count { it.isSleeping }
            val liveTabsCount = (browserState.tabs.size - sleepingTabsCount).coerceAtLeast(0)
            val awakeBackgroundTabsCount = browserState.tabs.count {
                it.id != browserState.activeTabId && !it.isSleeping && !UrlUtils.isStartPage(it.url)
            }
            SettingsScreen(
                viewModel = vm,
                onOpenSiteData = { navigateSingleTop(BrowserRoutes.SITE_DATA) },
                onOpenShield = { navigateSingleTop(BrowserRoutes.SHIELD) },
                onOpenDownloads = { navigateSingleTop(BrowserRoutes.DOWNLOADS) },
                onOpenPasswords = { navigateSingleTop(BrowserRoutes.PASSWORDS) },
                onOpenExtensions = { navigateSingleTop(BrowserRoutes.EXTENSIONS) },
                memoryStats = memoryStats,
                liveTabsCount = liveTabsCount,
                sleepingTabsCount = sleepingTabsCount,
                awakeBackgroundTabsCount = awakeBackgroundTabsCount,
                onSleepBackgroundTabsNow = {
                    val putToSleep = browserViewModel.sleepAllInactiveTabs(null)
                    vm.reportStatusMessage(
                        if (putToSleep > 0) "Put $putToSleep background tab(s) to sleep"
                        else "All background web tabs are already sleeping"
                    )
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.CUSTOMIZE_HOME) {
            val browserState by browserViewModel.uiState.collectAsStateWithLifecycle()
            val preferences = browserState.preferences
            HomeCustomizeScreen(
                themeMode = preferences.themeMode,
                backgroundMode = preferences.startBackgroundMode,
                wallpaperUri = preferences.startWallpaperUri,
                recentWallpapers = preferences.recentWallpapers,
                onThemeModeSelected = browserViewModel::setThemeMode,
                onBackgroundModeSelected = browserViewModel::setStartBackgroundMode,
                onWallpaperUriSelected = browserViewModel::updateStartWallpaperUri,
                onRemoveRecentWallpaper = browserViewModel::removeRecentWallpaper,
                onClearRecentWallpapers = browserViewModel::clearRecentWallpapers,
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.EXTENSIONS) {
            val vm: ExtensionsViewModel = viewModel(factory = container.extensionsViewModelFactory())
            ExtensionsScreen(
                viewModel = vm,
                onBrowseAmo = { amoUrl ->
                    if (navController.currentBackStackEntry?.destination?.route == BrowserRoutes.EXTENSIONS) {
                        browserViewModel.openUrlInNewTab(amoUrl, isIncognito = false)
                        navigateBackToBrowser()
                    }
                },
                onBrowseDesktopAmo = { desktopAmoUrl ->
                    if (navController.currentBackStackEntry?.destination?.route == BrowserRoutes.EXTENSIONS) {
                        browserViewModel.openUrlInNewTab(desktopAmoUrl, isIncognito = false, isDesktopMode = true)
                        navigateBackToBrowser()
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(BrowserRoutes.TOOLS_HUB) {
            ToolsHubScreen(
                onOpenRoute = navigateSingleTop,
                onTriggerInPageTool = { module ->
                    when (module.id) {
                        BrowserToolRegistry.ACTION_TOGGLE_INCOGNITO -> {
                            browserViewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = true)
                        }
                        BrowserToolRegistry.ACTION_FIND_IN_PAGE -> {
                            browserViewModel.toggleFindInPage(true)
                        }
                        BrowserToolRegistry.ACTION_TOGGLE_DESKTOP -> {
                            browserViewModel.toggleDesktopModeForActiveTab()
                        }
                    }
                    navigateBackToBrowser()
                },
                onBack = { navController.popBackStack() }
            )
        }
    }
    }

    extensionState.pendingPrompt?.let { prompt ->
        ExtensionPermissionDialog(
            prompt = prompt,
            onAllow = { container.extensionManager.resolvePermissionPrompt(prompt.requestId, allow = true) },
            onAllowWithPrivateOption = { allowPrivate ->
                container.extensionManager.resolvePermissionPrompt(
                    requestId = prompt.requestId,
                    allow = true,
                    allowInPrivateBrowsing = allowPrivate
                )
            },
            onAllowWithOptions = { allowPrivate, allowTechnicalData ->
                container.extensionManager.resolvePermissionPrompt(
                    requestId = prompt.requestId,
                    allow = true,
                    allowInPrivateBrowsing = allowPrivate,
                    allowTechnicalData = allowTechnicalData
                )
            },
            onDeny = { container.extensionManager.resolvePermissionPrompt(prompt.requestId, allow = false) }
        )
    }

    extensionState.activePopup?.let { popup ->
        ExtensionPopupSheet(
            popupState = popup,
            onDismiss = container.extensionManager::closePopup,
            onReload = container.extensionManager::reloadPopup,
            onOpenOptions = if (!popup.optionsPageUrl.isNullOrBlank()) {
                { container.extensionManager.openExtensionOptions(popup.extensionId) }
            } else {
                null
            },
            onRegisterChromeHandlers = container.extensionManager::setPopupChromeHandlers
        )
    }
}
