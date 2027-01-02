package com.example.feature.browser.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.isOrbitDarkTheme
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoWebEngineSession
import com.example.core.webengine.OrbitGeckoContainer
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.OrbitViewportMetrics
import com.example.core.webengine.WebEngineSession
import com.example.R
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.downloads.engine.DownloadFolderHelper
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.model.PendingDownloadRequest
import com.example.feature.extensions.model.InstalledExtensionUi
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool,
    passwordCoordinator: BrowserPasswordCoordinator,
    localVaultRepository: LocalVaultRepository,
    biometricHelper: VaultBiometricKeystoreHelper,
    protonPassIntegration: ProtonPassIntegration,
    onToggleBlockTrackers: (Boolean) -> Unit,
    onToggleCosmeticFiltering: (Boolean) -> Unit,
    onSaveBookmark: (title: String, url: String) -> Unit,
    onCollectImage: (title: String, imageUrl: String, sourcePageUrl: String) -> Unit = { _, _, _ -> },
    onScrapeImages: (String) -> Unit = {},
    onSaveOfflinePage: suspend (session: WebEngineSession, title: String, url: String) -> Result<OfflinePageEntity>,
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
    onInstallExtensionFromUrl: (String) -> Unit = {},
    activePopupExtensions: List<InstalledExtensionUi> = emptyList(),
    enabledExtensions: List<InstalledExtensionUi> = activePopupExtensions,
    onOpenExtensionPopup: (String) -> Unit = {},
    onOpenExtensionOptions: (String) -> Unit = {},
    extensionStatusMessage: String? = null,
    onClearExtensionStatusMessage: () -> Unit = {},
    mediaDownloaderFeature: com.example.feature.media.MediaDownloaderFeature? = null,
    imageExportFeature: com.example.feature.imageexport.ImageExportFeature? = null,
    onNavigateToRoute: (String) -> Unit,
    onOpenTabs: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val mediaPipState by com.example.core.webengine.OrbitMediaPipController.state.collectAsStateWithLifecycle()
    val activeTab = state.activeTab
    val isStartPage = UrlUtils.isStartPage(activeTab?.url)
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val omniboxFocusRequester = remember { FocusRequester() }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var miniGeckoView by remember { mutableStateOf<com.example.core.webengine.OrbitGeckoView?>(null) }
    val imeLiveInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val minKeyboardPx = with(density) { 80.dp.roundToPx() }
    val navMarginPx = with(density) { 16.dp.roundToPx() }
    val rawImePx by remember(imeLiveInsets, density) {
        derivedStateOf { imeLiveInsets.getBottom(density) }
    }
    val navBottomPx by remember(navInsets, density) {
        derivedStateOf { navInsets.getBottom(density) }
    }
    val imeBottomPx by remember(minKeyboardPx, navMarginPx) {
        derivedStateOf {
            OrbitViewportMetrics.resolveLiveImeBottomPx(
                rawImePx = rawImePx,
                navBottomPx = navBottomPx,
                minKeyboardPx = minKeyboardPx,
                navMarginPx = navMarginPx
            )
        }
    }
    val isImeVisible by remember {
        derivedStateOf { imeBottomPx > 0 }
    }
    val webChromeState = rememberBrowserWebChromeState(
        activeTabId = activeTab?.id,
        onOpenPopupUrl = { popupUrl ->
            val isPrivate = activeTab?.isIncognito == true
            viewModel.openUrlInNewTab(
                url = popupUrl,
                isIncognito = isPrivate,
                groupId = activeTab?.groupId,
                sandboxId = if (isPrivate) null else activeTab?.sandboxId,
                sandboxName = if (isPrivate) null else activeTab?.sandboxName,
                sandboxProfileName = if (isPrivate) null else activeTab?.sandboxProfileName,
                sandboxColorHex = if (isPrivate) null else activeTab?.sandboxColorHex
            )
        },
        onOpenPopupSession = { popupUri ->
            val initialUrl = popupUri.trim()
                .takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }
                ?: UrlUtils.POPUP_BLANK_URL
            val isPrivate = activeTab?.isIncognito == true
            val createdTab = viewModel.openExtensionCreatedTab(
                url = initialUrl,
                selectTab = true,
                isIncognito = isPrivate,
                sandboxId = if (isPrivate) null else activeTab?.sandboxId,
                sandboxName = if (isPrivate) null else activeTab?.sandboxName,
                sandboxProfileName = if (isPrivate) null else activeTab?.sandboxProfileName,
                sandboxColorHex = if (isPrivate) null else activeTab?.sandboxColorHex,
                groupId = activeTab?.groupId,
                isDesktopMode = activeTab?.isDesktopMode
            )
            sessionPool.createDeferredExtensionTabSession(
                context = context,
                tab = createdTab,
                preferences = state.preferences,
                callbacks = viewModel,
                initialDispatchedUrl = initialUrl.takeIf { it != UrlUtils.POPUP_BLANK_URL },
                openerTabId = activeTab?.id
            )
        },
        onCloseTabRequested = {
            activeTab?.id?.let(viewModel::closeTab)
        },
        onCloseSpecificTabRequested = { tabId ->
            viewModel.closeTab(tabId)
        },
        onInstallExtensionFromUrl = onInstallExtensionFromUrl
    )
    var showToolsSheet by remember { mutableStateOf(false) }
    var showSandboxPicker by remember { mutableStateOf(false) }
    var showCreateSandboxDialog by remember { mutableStateOf(false) }
    var showMediaDetector by remember { mutableStateOf(false) }
    var showReaderMode by remember { mutableStateOf(false) }
    var showQrCodeSheet by remember { mutableStateOf(false) }
    var qrInitialTab by remember { mutableStateOf(com.example.feature.qrcode.ui.QrSheetTab.SCAN) }
    var isQuickPanelOpen by remember { mutableStateOf(false) }
    var contextMenuTarget by remember { mutableStateOf<WebContextMenuTarget?>(null) }
    var pendingDownload by remember { mutableStateOf<PendingDownloadRequest?>(null) }
    var pullRefreshFraction by remember { mutableFloatStateOf(0f) }
    var isPullRefreshing by remember { mutableStateOf(false) }
    var activeWebContainer by remember { mutableStateOf<OrbitGeckoContainer?>(null) }

    val canAllowHideBars = state.preferences.hideBarsOnScroll &&
        !isStartPage &&
        !state.isOmniboxFocused &&
        !isQuickPanelOpen &&
        !state.findInPageVisible &&
        !isImeVisible &&
        !webChromeState.isFullscreenVideo &&
        !mediaPipState.isInPipMode

    LaunchedEffect(activeTab?.id, isStartPage) {
        val visibleMediaTabId = if (isStartPage) null else activeTab?.id
        com.example.core.webengine.OrbitMediaPipController.clearIfNotTab(visibleMediaTabId)
    }

    val latestIsStartPage = rememberUpdatedState(isStartPage)
    val latestActiveTabId = rememberUpdatedState(activeTab?.id)
    val latestPreviewEnabled = rememberUpdatedState(state.preferences.tabPreviewEnabled)

    val captureActiveTabPreviewNow: () -> Unit = remember(sessionPool) {
        {
            val tabId = latestActiveTabId.value
            if (tabId != null && !latestIsStartPage.value) {
                sessionPool.capturePreviewIfEnabled(tabId = tabId, enabled = latestPreviewEnabled.value, force = true)
            }
        }
    }
    val pullRefreshCallbacks = remember(sessionPool) {
        object : PullRefreshCallbacks {
            override fun onPullProgress(fraction: Float) {
                pullRefreshFraction = if (latestIsStartPage.value) 0f else fraction
            }
            override fun onPullTriggered() {
                pullRefreshFraction = 0f
                val tabId = latestActiveTabId.value
                if (!latestIsStartPage.value && tabId != null) {
                    isPullRefreshing = true
                    sessionPool.getSessionIfPresent(tabId)?.reload()
                }
            }
            override fun onPullCancelled() {
                pullRefreshFraction = 0f
            }
        }
    }

    val handleDetailedDownload: (EngineDownloadRequest) -> Unit = { request ->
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
            val isImage = DownloadUriHelper.isImageDownloadTarget(request.url, request.mimeType, guessed)
            val effectiveChunks = if (isImage) 1 else prefs.downloadChunkCount
            onEnqueueDownload(
                request.url, guessed, request.mimeType, effectiveChunks,
                prefs.downloadFolderUri, prefs.downloadFolderLabel, prefs.downloadWifiOnly,
                activeTab?.isIncognito == true, request.stagedFilePath,
                request.userAgent, request.refererUrl, request.cookieHeader
            )
            val msg = if (effectiveChunks > 1) "Download started: $guessed (${effectiveChunks}x)" else "Download started: $guessed"
            coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
        }
    }

    val handleInstantDownload: (String, String?, String?) -> Unit = { url, disp, mime ->
        val guessed = DownloadUriHelper.safeGuessFileName(url, disp, mime)
        val prefs = state.preferences
        val isImage = DownloadUriHelper.isImageDownloadTarget(url, mime, guessed)
        val effectiveChunks = if (isImage) 1 else prefs.downloadChunkCount
        onEnqueueDownload(
            url, guessed, mime, effectiveChunks, prefs.downloadFolderUri,
            prefs.downloadFolderLabel, prefs.downloadWifiOnly, activeTab?.isIncognito == true,
            null, null, activeTab?.url, null
        )
        val msg = if (effectiveChunks > 1) "Download started: $guessed (${effectiveChunks}x)" else "Download started: $guessed"
        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
    }

    val handleDownloadRequest: (String, String?, String?) -> Unit = { url, disp, mime ->
        handleDetailedDownload(
            EngineDownloadRequest(
                url = url,
                contentDisposition = disp,
                mimeType = mime,
                suggestedFileName = DownloadUriHelper.safeGuessFileName(url, disp, mime),
                refererUrl = activeTab?.url
            )
        )
    }

    val multiPurposeCallbacks = rememberOmniboxMultiPurposeCallbacks(
        context = context, activeTab = activeTab, isStartPage = isStartPage, focusManager = focusManager,
        snackbarHostState = snackbarHostState, coroutineScope = coroutineScope, viewModel = viewModel,
        onCloseQuickPanel = { isQuickPanelOpen = false }, onRequestDownload = handleDownloadRequest,
        onCollectImage = onCollectImage, onRequestOmniboxFocus = { omniboxFocusRequester.requestFocus() },
        onBeforeTabSwitch = captureActiveTabPreviewNow,
        onNavigateToRoute = { route -> captureActiveTabPreviewNow(); onNavigateToRoute(route) },
        onOpenTabs = { captureActiveTabPreviewNow(); onOpenTabs() }
    )

    val triggerSystemAutofill: () -> Unit = {
        val container = activeWebContainer
        val tab = activeTab
        if (container != null && tab != null && !isStartPage) {
            passwordCoordinator.suppressFormFocusTemporarily(tab.id)
            container.requestSystemAutofillWhenFocused { triggered ->
                if (!triggered) {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(
                            context.getString(R.string.autofill_trigger_unavailable)
                        )
                    }
                }
            }
        }
    }

    val pageMenuCallbacks = rememberBrowserPageMenuCallbacks(
        context = context, activeTab = activeTab, isStartPage = isStartPage,
        lastShareComponent = state.preferences.lastShareComponent, sessionPool = sessionPool,
        snackbarHostState = snackbarHostState, coroutineScope = coroutineScope, viewModel = viewModel,
        onSaveOfflinePage = onSaveOfflinePage, onCollectImage = onCollectImage,
        onScrapeImages = { targetUrl -> captureActiveTabPreviewNow(); onScrapeImages(targetUrl) },
        onDetectMedia = if (mediaDownloaderFeature != null) { { showMediaDetector = true } } else null,
        onOpenReaderMode = if (com.example.feature.reader.engine.ReaderModeExtractor.isLikelyReadablePage(activeTab?.url)) {
            { showReaderMode = true }
        } else null,
        onOpenQrCode = {
            qrInitialTab = if (isStartPage) {
                com.example.feature.qrcode.ui.QrSheetTab.SCAN
            } else {
                com.example.feature.qrcode.ui.QrSheetTab.CREATE
            }
            showQrCodeSheet = true
        },
        onNavigateToRoute = { route -> captureActiveTabPreviewNow(); onNavigateToRoute(route) },
        onOpenSandboxPicker = { showSandboxPicker = true },
        onOpenMiniBrowser = { viewModel.openMiniBrowser() },
        onTriggerSystemAutofill = triggerSystemAutofill,
        onBeforeTabSwitch = captureActiveTabPreviewNow
    ).copy(
        onOpenExtensionAction = onOpenExtensionPopup,
        onOpenExtensionOptions = onOpenExtensionOptions
    )

    LaunchedEffect(state.statusBanner) {
        val message = state.statusBanner
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.dismissBanner()
        }
    }

    LaunchedEffect(extensionStatusMessage) {
        val extMsg = extensionStatusMessage
        if (!extMsg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(extMsg)
            onClearExtensionStatusMessage()
        }
    }

    com.example.feature.tabs.ui.ClosedTabUndoSnackbarEffect(
        event = state.lastClosedUndoEvent,
        snackbarHostState = snackbarHostState,
        onUndo = { viewModel.undoLastCloseTab() },
        onDismiss = viewModel::dismissClosedUndoEvent
    )

    BrowserWebCommandsEffect(viewModel = viewModel, sessionPool = sessionPool)
    BrowserMiniCommandsEffect(viewModel = viewModel, sessionPool = sessionPool)

    BrowserPreviewSyncEffects(
        activeTab = activeTab,
        isStartPage = isStartPage,
        tabPreviewEnabled = state.preferences.tabPreviewEnabled,
        sessionPool = sessionPool,
        onCaptureNow = captureActiveTabPreviewNow
    )

    LaunchedEffect(isStartPage, activeTab?.id) {
        pullRefreshFraction = 0f
        isPullRefreshing = false
    }

    LaunchedEffect(isPullRefreshing, activeTab?.isLoading, isStartPage) {
        if (isStartPage) {
            pullRefreshFraction = 0f
            isPullRefreshing = false
        } else if (isPullRefreshing) {
            delay(if (activeTab?.isLoading == true) 2_400L else 350L)
            isPullRefreshing = false
        }
    }

    BackHandler(
        enabled = !webChromeState.isFullscreenVideo &&
            !mediaPipState.isInPipMode && (
            isQuickPanelOpen ||
                state.isOmniboxFocused ||
                state.findInPageVisible ||
                !isStartPage ||
                activeTab?.backToWebUrl != null
            )
    ) {
        when {
            isQuickPanelOpen -> isQuickPanelOpen = false
            state.isOmniboxFocused -> focusManager.clearFocus()
            state.findInPageVisible -> viewModel.toggleFindInPage(false)
            else -> viewModel.goBack()
        }
    }

    val latestActiveTab = rememberUpdatedState(activeTab)
    val handleModuleAction: (BrowserFeatureModule) -> Unit = remember(
        context, viewModel, captureActiveTabPreviewNow, onNavigateToRoute
    ) {
        { module ->
            dispatchBrowserModuleAction(
                context = context,
                module = module,
                activeTab = latestActiveTab.value,
                viewModel = viewModel,
                onBeforeTabChange = captureActiveTabPreviewNow,
                onNavigateToRoute = onNavigateToRoute,
                onOpenReaderMode = {
                    if (com.example.feature.reader.engine.ReaderModeExtractor.isLikelyReadablePage(latestActiveTab.value?.url)) {
                        showReaderMode = true
                    } else {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.reader_empty_unsupported))
                        }
                    }
                },
                onOpenQrCode = {
                    qrInitialTab = com.example.feature.qrcode.ui.QrSheetTab.SCAN
                    showQrCodeSheet = true
                }
            )
        }
    }

    val isDarkTheme = isOrbitDarkTheme(state.preferences.themeMode)
    val isLightSolidStart = state.preferences.startBackgroundMode == StartBackgroundMode.SOLID && !isDarkTheme
    val activeGroupId = activeTab?.groupId
    val activeGroup = remember(activeGroupId, state.tabGroups) {
        activeGroupId?.let { gid -> state.tabGroups.firstOrNull { it.id == gid } }
    }
    val groupTabsDisplayKey = remember(activeGroup?.id, state.tabs) {
        val gid = activeGroup?.id ?: return@remember emptyList()
        buildList {
            for (tab in state.tabs) {
                if (tab.groupId == gid) {
                    add(Triple(tab.id, tab.title, tab.url))
                }
            }
        }
    }
    val activeGroupTabs = remember(activeGroup?.id, groupTabsDisplayKey) {
        val gid = activeGroup?.id ?: return@remember emptyList()
        state.tabs.filter { it.groupId == gid }
    }

    val onSelectGroupTab = remember(viewModel, captureActiveTabPreviewNow) {
        { targetTabId: String ->
            if (latestActiveTabId.value != null && targetTabId != latestActiveTabId.value) {
                captureActiveTabPreviewNow()
                viewModel.selectTab(targetTabId)
            }
        }
    }
    val onNewTabInGroup = remember(viewModel, captureActiveTabPreviewNow) {
        { group: TabGroupModel ->
            captureActiveTabPreviewNow()
            viewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = group.isIncognito, groupId = group.id)
        }
    }
    val onBottomBack: () -> Unit = remember(viewModel) { { viewModel.goBack() } }
    val onBottomNewTab = remember(viewModel, captureActiveTabPreviewNow) {
        { captureActiveTabPreviewNow(); viewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL) }
    }
    val onBottomGoHome = remember(viewModel, captureActiveTabPreviewNow) {
        { if (!latestIsStartPage.value) { captureActiveTabPreviewNow(); viewModel.goHome() } }
    }
    val onBottomOpenTabs = remember(captureActiveTabPreviewNow, onOpenTabs) {
        { captureActiveTabPreviewNow(); onOpenTabs() }
    }
    val onBottomNewIncognitoTab = remember(viewModel, captureActiveTabPreviewNow) {
        {
            captureActiveTabPreviewNow()
            viewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL, isIncognito = true)
        }
    }
    val onBottomSwitchTab = remember(viewModel, captureActiveTabPreviewNow) {
        { offset: Int -> captureActiveTabPreviewNow(); viewModel.switchTabByOffset(offset) }
    }
    val onBottomOpenTools = remember { { showToolsSheet = true } }

    val windowInfo = com.example.core.ui.theme.LocalOrbitWindowInfo.current
    val showSideRail = windowInfo.useNavigationRail &&
        !webChromeState.isFullscreenVideo &&
        !mediaPipState.isInPipMode

    val bottomChromeContent: @Composable () -> Unit = {
        if (showSideRail) {
            if (activeGroup != null && activeGroupTabs.isNotEmpty() && activeTab != null) {
                BrowserGroupBar(
                    group = activeGroup,
                    groupTabs = activeGroupTabs,
                    activeTabId = activeTab.id,
                    onSelectTab = onSelectGroupTab,
                    onNewTabInGroup = { onNewTabInGroup(activeGroup) },
                    onOpenTabs = onBottomOpenTabs
                )
            }
        } else {
            BrowserBottomChromeSection(
                activeTab = activeTab,
                activeGroup = activeGroup,
                activeGroupTabs = activeGroupTabs,
                tabsCount = state.tabs.size,
                isStartPage = isStartPage,
                isLightSolidStart = isLightSolidStart,
                onSelectGroupTab = onSelectGroupTab,
                onNewTabInGroup = onNewTabInGroup,
                onBack = onBottomBack,
                onForward = viewModel::goForward,
                onNewTab = onBottomNewTab,
                onGoHome = onBottomGoHome,
                onOpenTabs = onBottomOpenTabs,
                onNewIncognitoTab = onBottomNewIncognitoTab,
                onSwitchTab = onBottomSwitchTab,
                onOpenTools = onBottomOpenTools
            )
        }
    }

    Row(modifier = Modifier.fillMaxSize()) {
        if (showSideRail) {
            com.example.core.ui.components.OrbitBrowserNavigationRail(
                canGoBack = if (isStartPage) activeTab?.backToWebUrl != null else true,
                canGoForward = if (isStartPage) {
                    activeTab?.forwardToWebUrl != null
                } else {
                    activeTab?.canGoForward == true || activeTab?.forwardToStartPage == true
                },
                tabsCount = state.tabs.size,
                isIncognito = activeTab?.isIncognito == true,
                isStartPage = isStartPage,
                isLightSolidStart = isLightSolidStart,
                onBack = onBottomBack,
                onForward = viewModel::goForward,
                onNewTab = onBottomNewTab,
                onGoHome = onBottomGoHome,
                onOpenTabs = onBottomOpenTabs,
                onOpenTools = onBottomOpenTools
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
        val liveImeBottomDp = if (state.isOmniboxFocused || isQuickPanelOpen) {
            with(density) { imeLiveInsets.getBottom(density).toDp() }
        } else {
            0.dp
        }
        val omniboxPanelMaxHeight = (maxHeight - liveImeBottomDp - 120.dp).coerceIn(170.dp, 420.dp)

        if (activeTab != null && !isStartPage) {
            BrowserWebStage(
                context = context, activeTab = activeTab, preferences = state.preferences, viewModel = viewModel,
                sessionPool = sessionPool, chromeUiHandlers = webChromeState.handlers,
                pullRefreshCallbacks = pullRefreshCallbacks, canAllowHideBars = canAllowHideBars,
                showBars = null, isFullscreenVideo = webChromeState.isFullscreenVideo || mediaPipState.isInPipMode,
                isImeVisible = isImeVisible, imeBottomPx = imeBottomPx,
                isOmniboxFocused = state.isOmniboxFocused, isQuickPanelOpen = isQuickPanelOpen,
                findInPageVisible = state.findInPageVisible,
                pullRefreshFractionProvider = { pullRefreshFraction },
                isPullRefreshing = isPullRefreshing, snackbarHostState = snackbarHostState,
                blockedSiteHint = state.blockedSiteHint?.takeIf { it.tabId == activeTab.id },
                onEnableUnblockAndRetry = viewModel::enableUnblockAndRetry,
                onDismissBlockedSiteHint = viewModel::dismissBlockedSiteHint,
                onContextMenuRequested = { target -> contextMenuTarget = target },
                onDownloadRequested = handleDownloadRequest,
                onDownloadRequestDetailed = handleDetailedDownload,
                onScrollBarsVisibilityChanged = {},
                onContainerChanged = { activeWebContainer = it },
                topChrome = {
                    BrowserWebTopChrome(
                        activeTab = activeTab, state = state, omniboxPanelMaxHeight = omniboxPanelMaxHeight,
                        isQuickPanelOpen = isQuickPanelOpen, omniboxFocusRequester = omniboxFocusRequester,
                        focusManager = focusManager, viewModel = viewModel,
                        multiPurposeCallbacks = multiPurposeCallbacks, pageMenuCallbacks = pageMenuCallbacks,
                        enabledExtensions = enabledExtensions,
                        onCloseQuickPanel = { isQuickPanelOpen = false },
                        onToggleQuickPanel = { isQuickPanelOpen = !isQuickPanelOpen },
                        onBeforeTabLeave = captureActiveTabPreviewNow, onOpenTabs = onOpenTabs,
                        onNavigateToRoute = onNavigateToRoute,
                        onSelectSearchEngine = viewModel::setSearchEngine,
                        onDirectImageDownload = { url, mime -> handleInstantDownload(url, null, mime) }
                    )
                },
                bottomChrome = bottomChromeContent
            )
        } else {
            val lastStableBottomPadding = remember { arrayOf(0.dp) }
            Scaffold(
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = { if (!isImeVisible) bottomChromeContent() }
            ) { innerPadding ->
                val measuredBottomPadding = innerPadding.calculateBottomPadding()
                if (!isImeVisible && measuredBottomPadding > 0.dp) {
                    lastStableBottomPadding[0] = measuredBottomPadding
                }
                val startBottomPadding = if (isImeVisible && lastStableBottomPadding[0] > 0.dp) {
                    lastStableBottomPadding[0]
                } else {
                    measuredBottomPadding
                }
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
                        bottomBarPadding = startBottomPadding,
                        onOmniboxTextChange = viewModel::onOmniboxTextChanged,
                        onOmniboxFocusChange = viewModel::onOmniboxFocusChanged,
                        onSubmitSearch = { input -> focusManager.clearFocus(); viewModel.submitOmnibox(input) },
                        onCycleSearchEngine = viewModel::cycleSearchEngine,
                        onToggleIncognito = viewModel::toggleStartIncognito,
                        onSelectSearchEngine = viewModel::setSearchEngine,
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

        val showResumePill = !isImeVisible && !webChromeState.isFullscreenVideo && !mediaPipState.isInPipMode && !state.miniBrowser.isPinned
        androidx.compose.animation.AnimatedVisibility(
            visible = showResumePill,
            enter = fadeIn(tween(durationMillis = OrbitMotion.FastMs)),
            exit = fadeOut(tween(durationMillis = OrbitMotion.ProgressFadeInMs)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val pillBottomOffset = when {
                showSideRail && activeGroup != null && activeGroupTabs.isNotEmpty() -> 56.dp
                showSideRail -> 12.dp
                activeGroup != null && activeGroupTabs.isNotEmpty() -> 114.dp
                else -> 66.dp
            }
            MiniBrowserResumePill(
                miniState = state.miniBrowser,
                onResume = { viewModel.openMiniBrowser(null) },
                onClose = { viewModel.closeMiniBrowser() },
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = pillBottomOffset)
            )
        }

        if (state.miniBrowser.isSheetVisible && state.miniBrowser.isPinned && !webChromeState.isFullscreenVideo && !mediaPipState.isInPipMode) {
            MiniBrowserSheet(
                context = context,
                miniState = state.miniBrowser,
                tabs = state.tabs,
                activeTabId = activeTab?.id.orEmpty(),
                speedDialItems = state.speedDialItems,
                preferences = state.preferences,
                viewModel = viewModel,
                sessionPool = sessionPool,
                onContextMenuRequested = { target -> contextMenuTarget = target },
                onDownloadRequestDetailed = handleDetailedDownload,
                onInstallExtensionFromUrl = onInstallExtensionFromUrl,
                onGeckoViewChanged = { miniGeckoView = it },
                renderAsPinnedDock = true,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
        }
    }

    BrowserOverlaysHost(
        context = context, activeTab = activeTab, isStartPage = isStartPage, preferences = state.preferences,
        viewModel = viewModel, sessionPool = sessionPool, snackbarHostState = snackbarHostState,
        coroutineScope = coroutineScope, showToolsSheet = showToolsSheet, onDismissToolsSheet = { showToolsSheet = false },
        sandboxes = state.sandboxes, showSandboxPicker = showSandboxPicker,
        onDismissSandboxPicker = { showSandboxPicker = false }, showCreateSandboxDialog = showCreateSandboxDialog,
        onShowCreateSandboxDialog = { showCreateSandboxDialog = true },
        onDismissCreateSandboxDialog = { showCreateSandboxDialog = false },
        onOpenSandboxesManager = { onNavigateToRoute(BrowserRoutes.SANDBOXES) },
        contextMenuTarget = contextMenuTarget, onDismissContextMenu = { contextMenuTarget = null },
        pendingDownload = pendingDownload,
        onDismissPendingDownload = { shouldDiscardStaged ->
            val discarded = pendingDownload
            pendingDownload = null
            val stagedPath = discarded?.stagedFilePath
            if (shouldDiscardStaged && !stagedPath.isNullOrBlank()) {
                coroutineScope.launch(Dispatchers.IO) { DownloadFolderHelper.deleteStagingFiles(stagedPath) }
            }
        },
        onToggleBlockTrackers = onToggleBlockTrackers, onToggleCosmeticFiltering = onToggleCosmeticFiltering,
        onSaveBookmark = onSaveBookmark, onCollectImage = onCollectImage,
        onScrapeImages = { targetUrl -> captureActiveTabPreviewNow(); onScrapeImages(targetUrl) },
        onBeforeTabLeave = captureActiveTabPreviewNow, onDownloadFolderPicked = onDownloadFolderPicked,
        onConfirmBeforeDownloadChanged = onConfirmBeforeDownloadChanged,
        onRequestDownload = handleDownloadRequest, onEnqueueDownload = onEnqueueDownload,
        onModuleAction = handleModuleAction, passwordCoordinator = passwordCoordinator,
        localVaultRepository = localVaultRepository, biometricHelper = biometricHelper,
        protonPassIntegration = protonPassIntegration,
        activePopupExtensions = activePopupExtensions,
        onOpenExtensionPopup = onOpenExtensionPopup,
        tabs = state.tabs,
        speedDialItems = state.speedDialItems,
        miniBrowserState = state.miniBrowser,
        onOpenMiniBrowser = { initialUrl -> viewModel.openMiniBrowser(initialUrl) },
        onContextMenuRequested = { target -> contextMenuTarget = target },
        onDownloadRequestDetailed = handleDetailedDownload,
        onInstallExtensionFromUrl = onInstallExtensionFromUrl,
        onTriggerSystemAutofill = triggerSystemAutofill,
        miniGeckoView = miniGeckoView,
        onMiniGeckoViewChanged = { miniGeckoView = it },
        mediaDownloaderFeature = mediaDownloaderFeature,
        showMediaDetector = showMediaDetector,
        onDismissMediaDetector = { showMediaDetector = false },
        imageExportFeature = imageExportFeature,
        showReaderMode = showReaderMode,
        onDismissReaderMode = { showReaderMode = false },
        showQrCodeSheet = showQrCodeSheet,
        qrInitialTab = qrInitialTab,
        onDismissQrCodeSheet = { showQrCodeSheet = false }
    )

    BrowserFullscreenSystemBarsEffect(
        isFullscreen = webChromeState.isFullscreenVideo,
        onExitFullscreen = {
            (sessionPool.getSessionIfPresent(activeTab?.id.orEmpty()) as? GeckoWebEngineSession)
                ?.geckoSession
                ?.exitFullScreen()
            webChromeState.clearFullscreenFlag()
        }
    )

    BrowserJsDialogHost(
        request = webChromeState.activeJsDialog,
        onDismissed = webChromeState.dismissJsDialog
    )

    BrowserWebPromptHost(
        request = webChromeState.activeWebPrompt,
        onDismissed = webChromeState.dismissWebPrompt
    )

    BrowserSitePermissionHost(
        siteRequest = webChromeState.activeSitePermissionPrompt,
        androidRequest = webChromeState.activeAndroidPermissionPrompt,
        onDismissSiteRequest = webChromeState.dismissSitePermissionPrompt,
        onDismissAndroidRequest = webChromeState.dismissAndroidPermissionPrompt
    )
}
