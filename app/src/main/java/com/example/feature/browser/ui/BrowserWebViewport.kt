package com.example.feature.browser.ui

import android.content.Context
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.SiteUnblockMode
import com.example.core.navigation.BrowserRoutes
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoWebEngineSession
import com.example.core.webengine.OrbitGeckoContainer
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.browser.model.BlockedSiteHint
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitWebPullRefreshOverlay
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator

/**
 * Hosts active GeckoView content together with [WebChromeScrollCoordinator] and [OrbitGeckoContainer]
 * so top & bottom chrome slide cleanly over the page while preserving layout stability.
 */
@Composable
internal fun BrowserWebStage(
    context: Context,
    activeTab: BrowserTabModel,
    preferences: BrowserPreferences,
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool,
    chromeUiHandlers: EngineChromeUiHandlers,
    pullRefreshCallbacks: PullRefreshCallbacks,
    canAllowHideBars: Boolean,
    showBars: Boolean,
    isFullscreenVideo: Boolean,
    isImeVisible: Boolean,
    imeBottomPx: Int,
    isOmniboxFocused: Boolean,
    isQuickPanelOpen: Boolean,
    findInPageVisible: Boolean,
    pullRefreshFraction: Float,
    isPullRefreshing: Boolean,
    snackbarHostState: SnackbarHostState,
    blockedSiteHint: BlockedSiteHint? = null,
    onEnableUnblockAndRetry: () -> Unit = {},
    onDismissBlockedSiteHint: () -> Unit = {},
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit,
    topChrome: @Composable () -> Unit,
    bottomChrome: @Composable () -> Unit,
    onDownloadRequestDetailed: ((EngineDownloadRequest) -> Unit)? = null
) {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val defaultTopBarPx = with(density) { 48.dp.roundToPx() }
    val defaultBottomBarPx = with(density) { 52.dp.roundToPx() }
    var pinnedTopBarHeightPx by remember { mutableIntStateOf(defaultTopBarPx) }
    var bottomChromeHeightPx by remember { mutableIntStateOf(defaultBottomBarPx) }
    var geckoContainer by remember { mutableStateOf<OrbitGeckoContainer?>(null) }

    val scrollCoordinator = remember {
        WebChromeScrollCoordinator(
            initialTopBarPx = defaultTopBarPx.toFloat(),
            initialBottomBarPx = defaultBottomBarPx.toFloat(),
            scope = coroutineScope
        )
    }

    val pinBarsInLayout = !preferences.hideBarsOnScroll ||
        isImeVisible ||
        findInPageVisible ||
        !canAllowHideBars
    val dockBarsInLayout = !isFullscreenVideo && (pinBarsInLayout || scrollCoordinator.barsDockedInLayout)
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navBottomPx = with(density) { navBottomDp.toPx() }
    val imeBottomDp = with(density) { imeBottomPx.toDp() }
    val pinnedTopDp = with(density) { pinnedTopBarHeightPx.toDp() }
    val dockedBottomDp = with(density) { bottomChromeHeightPx.toDp() }
    val topInsetDp = if (dockBarsInLayout) pinnedTopDp else 0.dp
    val bottomInsetDp = when {
        isFullscreenVideo -> 0.dp
        isImeVisible -> imeBottomDp
        dockBarsInLayout -> dockedBottomDp
        else -> navBottomDp
    }

    LaunchedEffect(activeTab.id) {
        scrollCoordinator.resetShown(animate = false)
        geckoContainer?.syncBarsHiddenState(false)
        onScrollBarsVisibilityChanged(true)
    }

    LaunchedEffect(activeTab.url) {
        scrollCoordinator.resetShown(animate = true)
        geckoContainer?.syncBarsHiddenState(false)
        onScrollBarsVisibilityChanged(true)
    }

    LaunchedEffect(pinBarsInLayout) {
        if (pinBarsInLayout && !isFullscreenVideo) {
            scrollCoordinator.resetShown(animate = false)
            geckoContainer?.syncBarsHiddenState(false)
            onScrollBarsVisibilityChanged(true)
        }
    }

    LaunchedEffect(showBars, pinBarsInLayout, isFullscreenVideo) {
        if (!pinBarsInLayout && !isFullscreenVideo) {
            if (scrollCoordinator.overlayBarsVisible != showBars ||
                scrollCoordinator.barsDockedInLayout != showBars
            ) {
                scrollCoordinator.setOverlayBarsVisible(showBars)
            }
            val container = geckoContainer
            if (container != null && container.isBarsCurrentlyHidden != !showBars) {
                container.syncBarsHiddenState(!showBars)
            }
        }
    }

    LaunchedEffect(findInPageVisible, isOmniboxFocused, isQuickPanelOpen, pinnedTopBarHeightPx, bottomChromeHeightPx) {
        if (!isOmniboxFocused && !isQuickPanelOpen) {
            scrollCoordinator.updateMeasuredSizes(
                topPx = pinnedTopBarHeightPx,
                bottomPx = bottomChromeHeightPx
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!isFullscreenVideo) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars),
                color = MaterialTheme.colorScheme.surface
            ) {}
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .clipToBounds()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topInsetDp, bottom = bottomInsetDp)
            ) {
                BrowserWebViewport(
                    context = context,
                    activeTab = activeTab,
                    isStartPage = false,
                    preferences = preferences,
                    viewModel = viewModel,
                    sessionPool = sessionPool,
                    chromeUiHandlers = chromeUiHandlers,
                    pullRefreshCallbacks = pullRefreshCallbacks,
                    scrollCoordinator = if (pinBarsInLayout || isFullscreenVideo) null else scrollCoordinator,
                    canAllowHideBars = canAllowHideBars && !isFullscreenVideo,
                    isFullscreenVideo = isFullscreenVideo,
                    pullRefreshFraction = pullRefreshFraction,
                    isPullRefreshing = isPullRefreshing,
                    onContainerReady = { geckoContainer = it },
                    onContextMenuRequested = onContextMenuRequested,
                    onDownloadRequested = onDownloadRequested,
                    onScrollBarsVisibilityChanged = onScrollBarsVisibilityChanged,
                    onDownloadRequestDetailed = onDownloadRequestDetailed
                )
            }

            if (!isFullscreenVideo) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .onSizeChanged { size ->
                            if (size.height > 0 && !isOmniboxFocused && !isQuickPanelOpen) {
                                pinnedTopBarHeightPx = size.height
                                scrollCoordinator.updateMeasuredSizes(
                                    topPx = size.height,
                                    bottomPx = bottomChromeHeightPx
                                )
                            }
                        }
                        .graphicsLayer {
                            val topPx = scrollCoordinator.topHeaderHeightPx
                            val shownRatio = if (pinBarsInLayout) 1f else scrollCoordinator.overlayProgress
                            translationY = -topPx * (1f - shownRatio)
                        }
                ) {
                    topChrome()
                }

                BrowserPageProgressBar(
                    tabId = activeTab.id,
                    isLoading = activeTab.isLoading,
                    progress = activeTab.progress,
                    accentColor = if (activeTab.isIncognito) {
                        OrbitIncognitoPurple
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            val shownRatio = if (pinBarsInLayout) 1f else scrollCoordinator.overlayProgress
                            translationY = (pinnedTopBarHeightPx * shownRatio - size.height).coerceAtLeast(0f)
                        }
                )

                if (!isImeVisible) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .onSizeChanged { size ->
                                if (size.height > 0) {
                                    bottomChromeHeightPx = size.height
                                    scrollCoordinator.updateMeasuredSizes(
                                        topPx = 0,
                                        bottomPx = size.height
                                    )
                                }
                            }
                            .graphicsLayer {
                                val bottomPx = scrollCoordinator.bottomChromeHeightPx
                                val shownRatio = if (pinBarsInLayout) 1f else scrollCoordinator.overlayProgress
                                translationY = bottomPx * (1f - shownRatio)
                            }
                    ) {
                        bottomChrome()
                    }
                }

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = (if (isImeVisible) imeBottomDp else navBottomDp) + 8.dp)
                        .graphicsLayer {
                            translationY = if (isImeVisible) {
                                0f
                            } else {
                                val shownRatio = if (pinBarsInLayout) 1f else scrollCoordinator.overlayProgress
                                val barExtraPx = (scrollCoordinator.bottomChromeHeightPx - navBottomPx).coerceAtLeast(0f)
                                -barExtraPx * shownRatio
                            }
                        }
                )

                if (blockedSiteHint != null) {
                    BlockedSiteRecoveryBanner(
                        hint = blockedSiteHint,
                        isFullUnblockActive = preferences.siteUnblockMode == SiteUnblockMode.DOH_AND_DPI,
                        onRetryWithUnblock = onEnableUnblockAndRetry,
                        onDismiss = onDismissBlockedSiteHint,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = OrbitSpacing.md,
                                end = OrbitSpacing.md,
                                bottom = (if (isImeVisible) imeBottomDp else navBottomDp) + 12.dp
                            )
                            .graphicsLayer {
                                translationY = if (isImeVisible) {
                                    0f
                                } else {
                                    val shownRatio = if (pinBarsInLayout) 1f else scrollCoordinator.overlayProgress
                                    val barExtraPx = (scrollCoordinator.bottomChromeHeightPx - navBottomPx).coerceAtLeast(0f)
                                    -barExtraPx * shownRatio
                                }
                            }
                    )
                }
            }
        }
    }
}

@Composable
internal fun BrowserWebViewport(
    context: Context,
    activeTab: BrowserTabModel,
    isStartPage: Boolean,
    preferences: BrowserPreferences,
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool,
    chromeUiHandlers: EngineChromeUiHandlers,
    pullRefreshCallbacks: PullRefreshCallbacks,
    scrollCoordinator: WebChromeScrollCoordinator? = null,
    canAllowHideBars: Boolean,
    isFullscreenVideo: Boolean = false,
    pullRefreshFraction: Float,
    isPullRefreshing: Boolean,
    onContainerReady: (OrbitGeckoContainer) -> Unit = {},
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit,
    onDownloadRequestDetailed: ((EngineDownloadRequest) -> Unit)? = null
) {
    val latestContextMenu = rememberUpdatedState(onContextMenuRequested)
    val latestDownload = rememberUpdatedState(onDownloadRequested)
    val latestDetailedDownload = rememberUpdatedState(onDownloadRequestDetailed)
    val latestScrollBars = rememberUpdatedState(onScrollBarsVisibilityChanged)
    val stableContextMenu = remember { { target: WebContextMenuTarget -> latestContextMenu.value(target) } }
    val stableDownload = remember { { url: String, disp: String?, mime: String? -> latestDownload.value(url, disp, mime) } }
    val stableDetailedDownload = remember {
        { req: EngineDownloadRequest ->
            val handler = latestDetailedDownload.value
            if (handler != null) handler(req) else latestDownload.value(req.url, req.contentDisposition, req.mimeType)
        }
    }
    val stableScrollBars = remember { { visible: Boolean -> latestScrollBars.value(visible) } }
    var containerRef by remember { mutableStateOf<OrbitGeckoContainer?>(null) }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            OrbitGeckoContainer(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                containerRef = this
                onContainerReady(this)
            }
        },
        update = { container ->
            containerRef = container
            onContainerReady(container)
            val restoreSavedState = !viewModel.consumeDiscardSavedState(activeTab.id)
            val session = sessionPool.getOrCreate(
                context = context,
                tab = activeTab,
                preferences = preferences,
                callbacks = viewModel,
                onContextMenuRequested = stableContextMenu,
                onDownloadRequested = stableDownload,
                chromeUiHandlers = chromeUiHandlers,
                restoreSavedState = restoreSavedState,
                onDownloadRequestDetailed = stableDetailedDownload,
                onScrollPositionChanged = { tabId, scrollY ->
                    if (tabId == activeTab.id) {
                        containerRef?.onGeckoScrollChanged(scrollY)
                    }
                }
            )
            container.pullRefreshEnabled = !isStartPage && !isFullscreenVideo
            container.pullRefreshCallbacks = pullRefreshCallbacks
            container.chromeScrollCoordinator = scrollCoordinator
            container.scrollToHideEnabled = canAllowHideBars && !isFullscreenVideo
            container.onScrollBarsVisibilityChanged = stableScrollBars
            container.currentScrollYProvider = {
                (session as? GeckoWebEngineSession)?.lastKnownScrollY ?: 0
            }
            container.bindSession(session)

            val pendingUrl = viewModel.consumePendingLoad(activeTab.id)
            val justRestored = sessionPool.consumeJustRestoredFlag(activeTab.id)
            if (pendingUrl != null && !UrlUtils.isStartPage(pendingUrl)) {
                session.loadUrl(pendingUrl)
            } else if (!justRestored &&
                session.currentUrl.isNullOrBlank() &&
                !session.canGoBack &&
                !UrlUtils.isStartPage(activeTab.url)
            ) {
                session.loadUrl(activeTab.url)
            }
        }
    )
    if (!isFullscreenVideo) {
        OrbitWebPullRefreshOverlay(
            pullFraction = pullRefreshFraction,
            isRefreshing = isPullRefreshing
        )
    }
}

@Composable
internal fun BrowserWebTopChrome(
    activeTab: BrowserTabModel,
    state: BrowserUiState,
    omniboxPanelMaxHeight: Dp,
    isQuickPanelOpen: Boolean,
    omniboxFocusRequester: FocusRequester,
    focusManager: FocusManager,
    viewModel: BrowserViewModel,
    multiPurposeCallbacks: OmniboxMultiPurposeCallbacks,
    pageMenuCallbacks: BrowserPageMenuCallbacks,
    onCloseQuickPanel: () -> Unit,
    onToggleQuickPanel: () -> Unit,
    onBeforeTabLeave: () -> Unit,
    onOpenTabs: () -> Unit,
    onNavigateToRoute: (String) -> Unit,
    onDirectImageDownload: (url: String, mimeType: String?) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        BrowserOmniboxBar(
            activeTab = activeTab,
            omniboxText = state.omniboxText,
            isOmniboxFocused = state.isOmniboxFocused,
            cursorEndRequestId = state.omniboxCursorEndRequestId,
            omniboxPanelMaxHeight = omniboxPanelMaxHeight,
            isQuickPanelOpen = isQuickPanelOpen,
            isBookmarked = state.isCurrentUrlBookmarked,
            lastShareComponent = state.preferences.lastShareComponent,
            lastShareAppLabel = state.preferences.lastShareAppLabel,
            activeSearchEngine = state.preferences.searchEngine,
            suggestions = state.suggestions,
            localMatches = state.localMatches,
            focusRequester = omniboxFocusRequester,
            onTextChange = viewModel::onOmniboxTextChanged,
            onFocusChange = { focused ->
                if (focused) onCloseQuickPanel()
                viewModel.onOmniboxFocusChanged(focused)
            },
            onToggleQuickPanel = onToggleQuickPanel,
            onSubmit = {
                onCloseQuickPanel()
                viewModel.submitOmnibox()
                focusManager.clearFocus()
            },
            onSubmitInput = { submittedInput ->
                onCloseQuickPanel()
                viewModel.submitOmnibox(submittedInput)
                focusManager.clearFocus()
            },
            onReloadOrStop = viewModel::reloadOrStop,
            onOpenTabs = {
                onBeforeTabLeave()
                onOpenTabs()
            },
            onSwitchTab = { offset ->
                onBeforeTabLeave()
                viewModel.switchTabByOffset(offset)
            },
            onInspectSiteData = {
                onBeforeTabLeave()
                onCloseQuickPanel()
                val activeOrigin = UrlUtils.extractOrigin(activeTab.url)
                onNavigateToRoute(BrowserRoutes.siteDataRoute(activeOrigin))
            },
            onDirectImageDownload = {
                val img = activeTab.directImage
                val url = img?.url ?: activeTab.url
                if (url.isNotBlank()) {
                    onCloseQuickPanel()
                    focusManager.clearFocus()
                    onDirectImageDownload(url, img?.mimeType)
                }
            },
            multiPurposeCallbacks = multiPurposeCallbacks,
            pageMenuCallbacks = pageMenuCallbacks,
            applyStatusBarPadding = false,
            showProgressBar = false
        )
        AnimatedVisibility(visible = state.findInPageVisible) {
            FindInPageBar(
                query = state.findInPageQuery,
                matchIndex = state.findMatchIndex,
                totalMatches = state.findTotalMatches,
                onQueryChange = viewModel::updateFindQuery,
                onPrevious = { viewModel.findNextMatch(forward = false) },
                onNext = { viewModel.findNextMatch(forward = true) },
                onClose = { viewModel.toggleFindInPage(false) }
            )
        }
    }
}
