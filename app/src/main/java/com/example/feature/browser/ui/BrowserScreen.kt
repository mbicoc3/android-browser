package com.example.feature.browser.ui

import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.UrlUtils
import com.example.core.database.entity.OfflinePageEntity
import com.example.core.datastore.StartBackgroundMode
import com.example.core.navigation.BrowserRoutes
import com.example.core.registry.BrowserFeatureModule
import com.example.core.ui.theme.isOrbitDarkTheme
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitPullRefreshWebView
import com.example.feature.browser.webview.OrbitWebViewPool
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebDownloadRequest
import com.example.feature.downloads.engine.DownloadFolderHelper
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.model.PendingDownloadRequest
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    webViewPool: OrbitWebViewPool,
    passwordCoordinator: BrowserPasswordCoordinator,
    localVaultRepository: LocalVaultRepository,
    biometricHelper: VaultBiometricKeystoreHelper,
    protonPassIntegration: ProtonPassIntegration,
    onToggleBlockTrackers: (Boolean) -> Unit,
    onToggleCosmeticFiltering: (Boolean) -> Unit,
    onSaveBookmark: (title: String, url: String) -> Unit,
    onCollectImage: (title: String, imageUrl: String, sourcePageUrl: String) -> Unit = { _, _, _ -> },
    onScrapeImages: (String) -> Unit = {},
    onSaveOfflinePage: suspend (webView: WebView, title: String, url: String) -> Result<OfflinePageEntity>,
    onDownloadFolderPicked: (Uri) -> Unit,
    onConfirmBeforeDownloadChanged: (Boolean) -> Unit,
    onEnqueueDownload: (
        url: String,
        fileName: String,
        mimeType: String?,
        chunkCount: Int,
        folderUri: String,
        folderLabel: String,
        wifiOnly: Boolean,
        isPrivateTab: Boolean,
        stagedFilePath: String?,
        userAgent: String?,
        refererUrl: String?,
        cookieHeader: String?
    ) -> Unit,
    onNavigateToRoute: (String) -> Unit,
    onOpenTabs: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val activeTab = state.activeTab
    val isStartPage = UrlUtils.isStartPage(activeTab?.url)
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val omniboxFocusRequester = remember { FocusRequester() }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val isImeVisible = imeBottomPx > 0
    val webChromeState = rememberBrowserWebChromeState(
        activeTabId = activeTab?.id,
        onOpenPopupUrl = { popupUrl ->
            viewModel.openUrlInNewTab(
                url = popupUrl,
                isIncognito = activeTab?.isIncognito == true,
                groupId = activeTab?.groupId
            )
        }
    )
    var showToolsSheet by remember { mutableStateOf(false) }
    var showSandboxPicker by remember { mutableStateOf(false) }
    var showCreateSandboxDialog by remember { mutableStateOf(false) }
    var isQuickPanelOpen by remember { mutableStateOf(false) }
    var contextMenuTarget by remember { mutableStateOf<WebContextMenuTarget?>(null) }
    var pendingDownload by remember { mutableStateOf<PendingDownloadRequest?>(null) }
    var pullRefreshFraction by remember { mutableFloatStateOf(0f) }
    var isPullRefreshing by remember { mutableStateOf(false) }

    val canAllowHideBars = state.preferences.hideBarsOnScroll &&
        !isStartPage &&
        !state.isOmniboxFocused &&
        !isQuickPanelOpen &&
        !state.findInPageVisible &&
        !isImeVisible
    var scrollBarsVisible by remember(activeTab?.id) { mutableStateOf(true) }

    LaunchedEffect(activeTab?.id, activeTab?.url) {
        scrollBarsVisible = true
    }

    LaunchedEffect(canAllowHideBars) {
        if (!canAllowHideBars) {
            scrollBarsVisible = true
        }
    }

    val latestIsStartPage = rememberUpdatedState(isStartPage)
    val latestActiveTabId = rememberUpdatedState(activeTab?.id)
    val latestPreviewEnabled = rememberUpdatedState(state.preferences.tabPreviewEnabled)

    val captureActiveTabPreviewNow: () -> Unit = remember(webViewPool) {
        {
            val tabId = latestActiveTabId.value
            if (tabId != null && !latestIsStartPage.value) {
                webViewPool.capturePreviewIfEnabled(
                    tabId = tabId,
                    enabled = latestPreviewEnabled.value,
                    force = true
                )
            }
        }
    }
    val pullRefreshCallbacks = remember {
        object : PullRefreshCallbacks {
            override fun onPullProgress(fraction: Float) {
                pullRefreshFraction = if (latestIsStartPage.value) 0f else fraction
            }

            override fun onPullTriggered() {
                pullRefreshFraction = 0f
                val tabId = latestActiveTabId.value
                if (!latestIsStartPage.value && tabId != null) {
                    isPullRefreshing = true
                    webViewPool.getIfPresent(tabId)?.reload()
                }
            }

            override fun onPullCancelled() {
                pullRefreshFraction = 0f
            }
        }
    }

    val handleDetailedDownload: (WebDownloadRequest) -> Unit = { request ->
        val guessed = DownloadUriHelper.safeGuessFileName(
            url = request.url,
            contentDisposition = request.contentDisposition,
            mimeType = request.mimeType,
            preferredName = request.suggestedFileName
        )
        if (state.preferences.confirmBeforeDownload) {
            pendingDownload = PendingDownloadRequest(
                url = request.url,
                suggestedFileName = guessed,
                mimeType = request.mimeType,
                stagedFilePath = request.stagedFilePath,
                knownSizeBytes = request.contentLength,
                userAgent = request.userAgent,
                refererUrl = request.refererUrl,
                cookieHeader = request.cookieHeader
            )
        } else {
            val prefs = state.preferences
            onEnqueueDownload(
                request.url,
                guessed,
                request.mimeType,
                prefs.downloadChunkCount,
                prefs.downloadFolderUri,
                prefs.downloadFolderLabel,
                prefs.downloadWifiOnly,
                activeTab?.isIncognito == true,
                request.stagedFilePath,
                request.userAgent,
                request.refererUrl,
                request.cookieHeader
            )
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Download started: $guessed (${prefs.downloadChunkCount}x)")
            }
        }
    }

    val handleInstantDownload: (String, String?, String?) -> Unit = { url, contentDisposition, mimeType ->
        val guessed = DownloadUriHelper.safeGuessFileName(url, contentDisposition, mimeType)
        val prefs = state.preferences
        onEnqueueDownload(
            url,
            guessed,
            mimeType,
            prefs.downloadChunkCount,
            prefs.downloadFolderUri,
            prefs.downloadFolderLabel,
            prefs.downloadWifiOnly,
            activeTab?.isIncognito == true,
            null,
            null,
            activeTab?.url,
            null
        )
        coroutineScope.launch {
            snackbarHostState.showSnackbar("Download started: $guessed (${prefs.downloadChunkCount}x)")
        }
    }

    val handleDownloadRequest: (String, String?, String?) -> Unit = { url, contentDisposition, mimeType ->
        val guessed = DownloadUriHelper.safeGuessFileName(url, contentDisposition, mimeType)
        handleDetailedDownload(
            WebDownloadRequest(
                url = url,
                contentDisposition = contentDisposition,
                mimeType = mimeType,
                suggestedFileName = guessed,
                refererUrl = activeTab?.url
            )
        )
    }

    val multiPurposeCallbacks = rememberOmniboxMultiPurposeCallbacks(
        context = context,
        activeTab = activeTab,
        isStartPage = isStartPage,
        focusManager = focusManager,
        snackbarHostState = snackbarHostState,
        coroutineScope = coroutineScope,
        viewModel = viewModel,
        onCloseQuickPanel = { isQuickPanelOpen = false },
        onRequestDownload = handleDownloadRequest,
        onCollectImage = onCollectImage,
        onRequestOmniboxFocus = { omniboxFocusRequester.requestFocus() },
        onBeforeTabSwitch = captureActiveTabPreviewNow,
        onNavigateToRoute = { route ->
            captureActiveTabPreviewNow()
            onNavigateToRoute(route)
        },
        onOpenTabs = {
            captureActiveTabPreviewNow()
            onOpenTabs()
        }
    )

    val pageMenuCallbacks = rememberBrowserPageMenuCallbacks(
        context = context,
        activeTab = activeTab,
        isStartPage = isStartPage,
        lastShareComponent = state.preferences.lastShareComponent,
        webViewPool = webViewPool,
        snackbarHostState = snackbarHostState,
        coroutineScope = coroutineScope,
        viewModel = viewModel,
        onSaveOfflinePage = onSaveOfflinePage,
        onCollectImage = onCollectImage,
        onScrapeImages = { targetUrl ->
            captureActiveTabPreviewNow()
            onScrapeImages(targetUrl)
        },
        onNavigateToRoute = { route ->
            captureActiveTabPreviewNow()
            onNavigateToRoute(route)
        },
        onOpenSandboxPicker = { showSandboxPicker = true }
    )

    LaunchedEffect(state.statusBanner) {
        val message = state.statusBanner
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.dismissBanner()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.webCommands.collect { command ->
            when (command) {
                is WebCommand.LoadUrl -> {
                    webViewPool.getSessionIfPresent(command.tabId)?.let { session ->
                        viewModel.clearPendingLoad(command.tabId, command.url)
                        session.loadUrl(command.url)
                    }
                }
                is WebCommand.Reload -> webViewPool.getSessionIfPresent(command.tabId)?.reload()
                is WebCommand.StopLoading -> webViewPool.getSessionIfPresent(command.tabId)?.stopLoading()
                is WebCommand.GoBack -> {
                    val wv = webViewPool.getIfPresent(command.tabId)
                    if (wv != null && wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        viewModel.handleWebViewCannotGoBack(command.tabId)
                    }
                }
                is WebCommand.GoForward -> webViewPool.getSessionIfPresent(command.tabId)?.goForward()
                is WebCommand.FindAll -> webViewPool.getSessionIfPresent(command.tabId)?.findAllAsync(command.query)
                is WebCommand.FindNext -> webViewPool.getSessionIfPresent(command.tabId)?.findNext(command.forward)
                is WebCommand.ClearMatches -> webViewPool.getSessionIfPresent(command.tabId)?.clearMatches()
                is WebCommand.HibernateTab -> Unit // Handled globally in MainActivity so Tabs & Settings screens work immediately
                is WebCommand.DestroyTab -> webViewPool.destroyTab(command.tabId)
            }
        }
    }

    BrowserPreviewSyncEffects(
        activeTab = activeTab,
        isStartPage = isStartPage,
        tabPreviewEnabled = state.preferences.tabPreviewEnabled,
        webViewPool = webViewPool,
        onCaptureNow = captureActiveTabPreviewNow
    )

    LaunchedEffect(isStartPage, activeTab?.id) {
        pullRefreshFraction = 0f
        isPullRefreshing = false
        (activeTab?.id?.let { webViewPool.getIfPresent(it) } as? OrbitPullRefreshWebView)
            ?.syncBarsHiddenState(false)
    }

    LaunchedEffect(isPullRefreshing, activeTab?.isLoading, isStartPage) {
        if (isStartPage) {
            pullRefreshFraction = 0f
            isPullRefreshing = false
        } else if (isPullRefreshing) {
            if (activeTab?.isLoading == true) {
                delay(900)
                isPullRefreshing = false
            } else {
                delay(450)
                if (activeTab?.isLoading != true) {
                    isPullRefreshing = false
                }
            }
        }
    }

    BackHandler(
        enabled = isQuickPanelOpen ||
            state.isOmniboxFocused ||
            state.findInPageVisible ||
            !isStartPage ||
            activeTab?.backToWebUrl != null
    ) {
        when {
            isQuickPanelOpen -> isQuickPanelOpen = false
            state.isOmniboxFocused -> focusManager.clearFocus()
            state.findInPageVisible -> viewModel.toggleFindInPage(false)
            else -> viewModel.goBack()
        }
    }

    val handleModuleAction: (BrowserFeatureModule) -> Unit = { module ->
        dispatchBrowserModuleAction(
            context = context,
            module = module,
            activeTab = activeTab,
            viewModel = viewModel,
            onBeforeTabChange = captureActiveTabPreviewNow,
            onNavigateToRoute = onNavigateToRoute
        )
    }

    val isDarkTheme = isOrbitDarkTheme(state.preferences.themeMode)
    val isLightSolidStart = state.preferences.startBackgroundMode == StartBackgroundMode.SOLID && !isDarkTheme
    val activeGroup = activeTab?.groupId?.let { gid -> state.tabGroups.firstOrNull { it.id == gid } }
    val activeGroupTabs = remember(activeGroup?.id, state.tabs) {
        if (activeGroup != null) state.tabs.filter { it.groupId == activeGroup.id } else emptyList()
    }

    val bottomChromeContent: @Composable () -> Unit = {
        BrowserBottomChromeSection(
            activeTab = activeTab,
            activeGroup = activeGroup,
            activeGroupTabs = activeGroupTabs,
            tabsCount = state.tabs.size,
            isStartPage = isStartPage,
            isLightSolidStart = isLightSolidStart,
            onSelectGroupTab = { targetTabId ->
                if (activeTab != null && targetTabId != activeTab.id) {
                    captureActiveTabPreviewNow()
                    viewModel.selectTab(targetTabId)
                }
            },
            onNewTabInGroup = { group ->
                captureActiveTabPreviewNow()
                viewModel.openUrlInNewTab(
                    url = UrlUtils.START_PAGE_URL,
                    isIncognito = group.isIncognito,
                    groupId = group.id
                )
            },
            onBack = { viewModel.goBack() },
            onForward = viewModel::goForward,
            onNewTab = {
                captureActiveTabPreviewNow()
                viewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL)
            },
            onGoHome = {
                if (!isStartPage) {
                    captureActiveTabPreviewNow()
                    viewModel.goHome()
                }
            },
            onOpenTabs = {
                captureActiveTabPreviewNow()
                onOpenTabs()
            },
            onNewIncognitoTab = {
                captureActiveTabPreviewNow()
                viewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = true)
            },
            onSwitchTab = { offset ->
                captureActiveTabPreviewNow()
                viewModel.switchTabByOffset(offset)
            },
            onOpenTools = { showToolsSheet = true }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val imeBottomDp = with(density) { imeBottomPx.toDp() }
        val omniboxPanelMaxHeight = (maxHeight - imeBottomDp - 120.dp).coerceIn(170.dp, 420.dp)

        if (activeTab != null && !isStartPage) {
            BrowserWebStage(
                context = context,
                activeTab = activeTab,
                preferences = state.preferences,
                viewModel = viewModel,
                webViewPool = webViewPool,
                webChromeUiHandlers = webChromeState.handlers,
                pullRefreshCallbacks = pullRefreshCallbacks,
                canAllowHideBars = canAllowHideBars,
                showBars = scrollBarsVisible,
                isImeVisible = isImeVisible,
                imeBottomPx = imeBottomPx,
                isOmniboxFocused = state.isOmniboxFocused,
                isQuickPanelOpen = isQuickPanelOpen,
                findInPageVisible = state.findInPageVisible,
                pullRefreshFraction = pullRefreshFraction,
                isPullRefreshing = isPullRefreshing,
                snackbarHostState = snackbarHostState,
                blockedSiteHint = state.blockedSiteHint?.takeIf { it.tabId == activeTab.id },
                onEnableUnblockAndRetry = viewModel::enableUnblockAndRetry,
                onDismissBlockedSiteHint = viewModel::dismissBlockedSiteHint,
                onContextMenuRequested = { target -> contextMenuTarget = target },
                onDownloadRequested = handleDownloadRequest,
                onDownloadRequestDetailed = handleDetailedDownload,
                onScrollBarsVisibilityChanged = { visible -> scrollBarsVisible = visible },
                topChrome = {
                    BrowserWebTopChrome(
                        activeTab = activeTab,
                        state = state,
                        omniboxPanelMaxHeight = omniboxPanelMaxHeight,
                        isQuickPanelOpen = isQuickPanelOpen,
                        omniboxFocusRequester = omniboxFocusRequester,
                        focusManager = focusManager,
                        viewModel = viewModel,
                        multiPurposeCallbacks = multiPurposeCallbacks,
                        pageMenuCallbacks = pageMenuCallbacks,
                        onCloseQuickPanel = { isQuickPanelOpen = false },
                        onToggleQuickPanel = { isQuickPanelOpen = !isQuickPanelOpen },
                        onBeforeTabLeave = captureActiveTabPreviewNow,
                        onOpenTabs = onOpenTabs,
                        onNavigateToRoute = onNavigateToRoute,
                        onDirectImageDownload = { url, mime ->
                            handleInstantDownload(url, null, mime)
                        }
                    )
                },
                bottomChrome = bottomChromeContent
            )
        } else {
            Scaffold(
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!isImeVisible) {
                        bottomChromeContent()
                    }
                }
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize()) {
                    StartPageContent(
                        isIncognito = activeTab?.isIncognito == true,
                        themeMode = state.preferences.themeMode,
                        backgroundMode = state.preferences.startBackgroundMode,
                        wallpaperUri = state.preferences.startWallpaperUri,
                        searchEngine = state.preferences.searchEngine,
                        blockTrackers = state.preferences.blockTrackers,
                        omniboxText = state.omniboxText,
                        isOmniboxFocused = state.isOmniboxFocused,
                        cursorEndRequestId = state.omniboxCursorEndRequestId,
                        suggestions = state.suggestions,
                        localMatches = state.localMatches,
                        speedDialItems = state.speedDialItems,
                        collectionNames = state.preferences.speedDialCollectionNames,
                        focusRequester = omniboxFocusRequester,
                        bottomBarPadding = innerPadding.calculateBottomPadding(),
                        onOmniboxTextChange = viewModel::onOmniboxTextChanged,
                        onOmniboxFocusChange = viewModel::onOmniboxFocusChanged,
                        onSubmitSearch = { input ->
                            focusManager.clearFocus()
                            viewModel.submitOmnibox(input)
                        },
                        onCycleSearchEngine = viewModel::cycleSearchEngine,
                        onShortcutClick = { url -> viewModel.loadUrlInActiveTab(url) },
                        onAddShortcut = viewModel::addSpeedDialShortcut,
                        onEditShortcut = viewModel::editSpeedDialShortcut,
                        onMoveShortcut = viewModel::moveSpeedDialToCollection,
                        onRefreshShortcutIcon = viewModel::refreshSpeedDialIcon,
                        onDeleteShortcut = viewModel::deleteSpeedDialShortcut,
                        onRenameCollection = viewModel::renameSpeedDialCollection,
                        onNavigateToRoute = onNavigateToRoute,
                        multiPurposeCallbacks = multiPurposeCallbacks
                    )
                }
            }
        }
    }

    BrowserOverlaysHost(
        context = context,
        activeTab = activeTab,
        isStartPage = isStartPage,
        preferences = state.preferences,
        viewModel = viewModel,
        webViewPool = webViewPool,
        snackbarHostState = snackbarHostState,
        coroutineScope = coroutineScope,
        showToolsSheet = showToolsSheet,
        onDismissToolsSheet = { showToolsSheet = false },
        sandboxes = state.sandboxes,
        showSandboxPicker = showSandboxPicker,
        onDismissSandboxPicker = { showSandboxPicker = false },
        showCreateSandboxDialog = showCreateSandboxDialog,
        onShowCreateSandboxDialog = { showCreateSandboxDialog = true },
        onDismissCreateSandboxDialog = { showCreateSandboxDialog = false },
        onOpenSandboxesManager = { onNavigateToRoute(BrowserRoutes.SANDBOXES) },
        contextMenuTarget = contextMenuTarget,
        onDismissContextMenu = { contextMenuTarget = null },
        pendingDownload = pendingDownload,
        onDismissPendingDownload = { shouldDiscardStaged ->
            val discarded = pendingDownload
            pendingDownload = null
            val stagedPath = discarded?.stagedFilePath
            if (shouldDiscardStaged && !stagedPath.isNullOrBlank()) {
                coroutineScope.launch(Dispatchers.IO) {
                    DownloadFolderHelper.deleteStagingFiles(stagedPath)
                }
            }
        },
        onToggleBlockTrackers = onToggleBlockTrackers,
        onToggleCosmeticFiltering = onToggleCosmeticFiltering,
        onSaveBookmark = onSaveBookmark,
        onCollectImage = onCollectImage,
        onScrapeImages = { targetUrl ->
            captureActiveTabPreviewNow()
            onScrapeImages(targetUrl)
        },
        onBeforeTabLeave = captureActiveTabPreviewNow,
        onDownloadFolderPicked = onDownloadFolderPicked,
        onConfirmBeforeDownloadChanged = onConfirmBeforeDownloadChanged,
        onRequestDownload = handleDownloadRequest,
        onEnqueueDownload = onEnqueueDownload,
        onModuleAction = handleModuleAction,
        passwordCoordinator = passwordCoordinator,
        localVaultRepository = localVaultRepository,
        biometricHelper = biometricHelper,
        protonPassIntegration = protonPassIntegration
    )

    webChromeState.customVideoView?.let { customView ->
        BrowserFullscreenVideoOverlay(
            customView = customView,
            onExitFullscreen = webChromeState.exitFullscreen
        )
    }

    BrowserJsDialogHost(
        request = webChromeState.activeJsDialog,
        onDismissed = webChromeState.dismissJsDialog
    )
}
