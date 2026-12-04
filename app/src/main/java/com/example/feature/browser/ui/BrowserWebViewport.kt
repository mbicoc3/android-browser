package com.example.feature.browser.ui

import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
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
import com.example.core.navigation.BrowserRoutes
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitPullRefreshWebView
import com.example.feature.browser.webview.OrbitWebPullRefreshOverlay
import com.example.feature.browser.webview.OrbitWebViewPool
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator
import com.example.feature.browser.webview.WebChromeUiHandlers

/**
 * Hosts active WebView content together with [WebChromeScrollCoordinator] so:
 * - At `scrollY == 0`, the top header collapses/reveals 1:1 with the user's finger before scrolling
 * - Mid-page (`scrollY > 0`), top & bottom chrome slide purely in GPU layers over a stationary WebView
 * - WebView dimensions never change during scrolling, preventing Chromium relayouts and scroll jumps
 */
@Composable
internal fun BrowserWebStage(
    context: Context,
    activeTab: BrowserTabModel,
    preferences: BrowserPreferences,
    viewModel: BrowserViewModel,
    webViewPool: OrbitWebViewPool,
    webChromeUiHandlers: WebChromeUiHandlers,
    pullRefreshCallbacks: PullRefreshCallbacks,
    canAllowHideBars: Boolean,
    showBars: Boolean,
    isImeVisible: Boolean,
    imeBottomPx: Int,
    isOmniboxFocused: Boolean,
    isQuickPanelOpen: Boolean,
    findInPageVisible: Boolean,
    pullRefreshFraction: Float,
    isPullRefreshing: Boolean,
    snackbarHostState: SnackbarHostState,
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit,
    topChrome: @Composable () -> Unit,
    bottomChrome: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val defaultTopBarPx = with(density) { 48.dp.roundToPx() }
    val defaultBottomBarPx = with(density) { 52.dp.roundToPx() }
    var pinnedTopBarHeightPx by remember { mutableIntStateOf(defaultTopBarPx) }
    var bottomChromeHeightPx by remember { mutableIntStateOf(defaultBottomBarPx) }

    val scrollCoordinator = remember {
        WebChromeScrollCoordinator(
            initialTopBarPx = defaultTopBarPx.toFloat(),
            initialBottomBarPx = defaultBottomBarPx.toFloat(),
            scope = coroutineScope
        )
    }

    val pinBarsInLayout = !preferences.hideBarsOnScroll || isImeVisible || findInPageVisible
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navBottomPx = with(density) { navBottomDp.toPx() }
    val imeBottomDp = with(density) { imeBottomPx.toDp() }
    val pinnedTopDp = with(density) { pinnedTopBarHeightPx.toDp() }
    val bottomInsetDp = when {
        isImeVisible -> imeBottomDp
        pinBarsInLayout -> with(density) { bottomChromeHeightPx.toDp() }
        else -> navBottomDp
    }

    val topThresholdPx = with(density) { 12.dp.roundToPx() }

    LaunchedEffect(activeTab.id) {
        val webView = webViewPool.getIfPresent(activeTab.id)
        val atTop = (webView?.scrollY ?: 0) <= topThresholdPx
        scrollCoordinator.resetShown(animate = false, expandHeaderSpacer = atTop)
        (webView as? OrbitPullRefreshWebView)?.syncBarsHiddenState(false)
    }

    LaunchedEffect(activeTab.url) {
        val webView = webViewPool.getIfPresent(activeTab.id)
        if ((webView?.scrollY ?: 0) <= topThresholdPx) {
            scrollCoordinator.resetShown(animate = true, expandHeaderSpacer = true)
            (webView as? OrbitPullRefreshWebView)?.syncBarsHiddenState(false)
        }
    }

    LaunchedEffect(pinBarsInLayout, canAllowHideBars) {
        if (pinBarsInLayout || !canAllowHideBars) {
            val webView = webViewPool.getIfPresent(activeTab.id)
            val atTop = (webView?.scrollY ?: 0) <= topThresholdPx
            scrollCoordinator.resetShown(animate = false, expandHeaderSpacer = atTop)
            (webView as? OrbitPullRefreshWebView)?.syncBarsHiddenState(false)
        }
    }

    LaunchedEffect(showBars, pinBarsInLayout) {
        if (!pinBarsInLayout) {
            scrollCoordinator.setOverlayBarsVisible(showBars)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars),
            color = MaterialTheme.colorScheme.surface
        ) {}

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        top = if (pinBarsInLayout) pinnedTopDp else 0.dp,
                        bottom = bottomInsetDp
                    )
                    .graphicsLayer {
                        translationY = if (pinBarsInLayout) {
                            0f
                        } else {
                            scrollCoordinator.headerSpacerPx
                        }
                    }
            ) {
                BrowserWebViewport(
                    context = context,
                    activeTab = activeTab,
                    isStartPage = false,
                    preferences = preferences,
                    viewModel = viewModel,
                    webViewPool = webViewPool,
                    webChromeUiHandlers = webChromeUiHandlers,
                    pullRefreshCallbacks = pullRefreshCallbacks,
                    scrollCoordinator = if (pinBarsInLayout) null else scrollCoordinator,
                    canAllowHideBars = canAllowHideBars,
                    pullRefreshFraction = pullRefreshFraction,
                    isPullRefreshing = isPullRefreshing,
                    onContextMenuRequested = onContextMenuRequested,
                    onDownloadRequested = onDownloadRequested,
                    onScrollBarsVisibilityChanged = onScrollBarsVisibilityChanged
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (size.height > 0 && !isOmniboxFocused && !isQuickPanelOpen) {
                            pinnedTopBarHeightPx = size.height
                            if (!findInPageVisible) {
                                scrollCoordinator.updateMeasuredSizes(
                                    topPx = size.height,
                                    bottomPx = bottomChromeHeightPx
                                )
                            }
                        }
                    }
                    .graphicsLayer {
                        val topPx = scrollCoordinator.topHeaderHeightPx
                        val headerFraction = (scrollCoordinator.headerSpacerPx / topPx).coerceIn(0f, 1f)
                        val shownRatio = if (pinBarsInLayout) {
                            1f
                        } else {
                            maxOf(headerFraction, scrollCoordinator.overlayProgress)
                        }
                        translationY = -topPx * (1f - shownRatio)
                        alpha = shownRatio
                    }
            ) {
                topChrome()
            }

            BrowserPageProgressBar(
                tabId = activeTab.id,
                isLoading = activeTab.isLoading,
                progress = activeTab.progress,
                accentColor = if (activeTab.isIncognito) {
                    com.example.core.ui.theme.OrbitIncognitoPurple
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        val headerFraction = (scrollCoordinator.headerSpacerPx /
                            scrollCoordinator.topHeaderHeightPx).coerceIn(0f, 1f)
                        val shownRatio = if (pinBarsInLayout) {
                            1f
                        } else {
                            maxOf(headerFraction, scrollCoordinator.overlayProgress)
                        }
                        translationY = (pinnedTopBarHeightPx * shownRatio - size.height).coerceAtLeast(0f)
                        alpha = 1f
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
                            val headerFraction = (scrollCoordinator.headerSpacerPx /
                                scrollCoordinator.topHeaderHeightPx).coerceIn(0f, 1f)
                            val shownRatio = if (pinBarsInLayout) {
                                1f
                            } else {
                                maxOf(headerFraction, scrollCoordinator.overlayProgress)
                            }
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
                            val headerFraction = (scrollCoordinator.headerSpacerPx /
                                scrollCoordinator.topHeaderHeightPx).coerceIn(0f, 1f)
                            val shownRatio = if (pinBarsInLayout) {
                                1f
                            } else {
                                maxOf(headerFraction, scrollCoordinator.overlayProgress)
                            }
                            val barExtraPx = (scrollCoordinator.bottomChromeHeightPx - navBottomPx)
                                .coerceAtLeast(0f)
                            -barExtraPx * shownRatio
                        }
                    }
            )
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
    webViewPool: OrbitWebViewPool,
    webChromeUiHandlers: WebChromeUiHandlers,
    pullRefreshCallbacks: PullRefreshCallbacks,
    scrollCoordinator: WebChromeScrollCoordinator? = null,
    canAllowHideBars: Boolean,
    pullRefreshFraction: Float,
    isPullRefreshing: Boolean,
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit
) {
    val latestContextMenu = rememberUpdatedState(onContextMenuRequested)
    val latestDownload = rememberUpdatedState(onDownloadRequested)
    val latestScrollBars = rememberUpdatedState(onScrollBarsVisibilityChanged)
    val stableContextMenu = remember { { target: WebContextMenuTarget -> latestContextMenu.value(target) } }
    val stableDownload = remember { { url: String, disp: String?, mime: String? -> latestDownload.value(url, disp, mime) } }
    val stableScrollBars = remember { { visible: Boolean -> latestScrollBars.value(visible) } }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { container ->
            val webView = webViewPool.getOrCreate(
                context = context,
                tab = activeTab,
                preferences = preferences,
                callbacks = viewModel,
                onContextMenuRequested = stableContextMenu,
                onDownloadRequested = stableDownload,
                webChromeUiHandlers = webChromeUiHandlers
            )
            (webView as? OrbitPullRefreshWebView)?.let { pullWebView ->
                pullWebView.pullRefreshEnabled = !isStartPage
                pullWebView.pullRefreshCallbacks = pullRefreshCallbacks
                pullWebView.chromeScrollCoordinator = scrollCoordinator
                pullWebView.scrollToHideEnabled = canAllowHideBars
                pullWebView.onScrollBarsVisibilityChanged = stableScrollBars
            }
            if (webView.parent !== container) {
                (webView.parent as? ViewGroup)?.removeView(webView)
                container.removeAllViews()
                container.addView(
                    webView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
            val pendingUrl = viewModel.consumePendingLoad(activeTab.id)
            val justRestored = webViewPool.consumeJustRestoredFlag(activeTab.id)
            if (pendingUrl != null && !UrlUtils.isStartPage(pendingUrl)) {
                webView.loadUrl(pendingUrl)
            } else if (!justRestored && webView.url.isNullOrBlank() && !UrlUtils.isStartPage(activeTab.url)) {
                webView.loadUrl(activeTab.url)
            }
        }
    )
    OrbitWebPullRefreshOverlay(
        pullFraction = pullRefreshFraction,
        isRefreshing = isPullRefreshing
    )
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
