package com.example.feature.browser.ui

import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.SiteUnblockMode
import com.example.core.navigation.BrowserRoutes
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitEmerald
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.BlockedSiteHint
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
import com.example.feature.browser.webview.WebDownloadRequest
import kotlin.math.roundToInt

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
    blockedSiteHint: BlockedSiteHint? = null,
    onEnableUnblockAndRetry: () -> Unit = {},
    onDismissBlockedSiteHint: () -> Unit = {},
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit,
    topChrome: @Composable () -> Unit,
    bottomChrome: @Composable () -> Unit,
    onDownloadRequestDetailed: ((WebDownloadRequest) -> Unit)? = null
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

    val pinBarsInLayout = !preferences.hideBarsOnScroll ||
        isImeVisible ||
        findInPageVisible ||
        !canAllowHideBars
    val dockBarsInLayout = pinBarsInLayout || scrollCoordinator.barsDockedInLayout
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navBottomPx = with(density) { navBottomDp.toPx() }
    val imeBottomDp = with(density) { imeBottomPx.toDp() }
    val pinnedTopDp = with(density) { pinnedTopBarHeightPx.toDp() }
    val dockedBottomDp = with(density) { bottomChromeHeightPx.toDp() }
    val topInsetPx = if (dockBarsInLayout) pinnedTopBarHeightPx else 0
    val topInsetDp = if (dockBarsInLayout) pinnedTopDp else 0.dp
    val bottomChromeInsetPx = if (dockBarsInLayout) bottomChromeHeightPx else navBottomPx.roundToInt()
    val bottomInsetDp = when {
        isImeVisible -> imeBottomDp
        dockBarsInLayout -> dockedBottomDp
        else -> navBottomDp
    }

    LaunchedEffect(activeTab.id) {
        scrollCoordinator.resetShown(animate = false)
        (webViewPool.getIfPresent(activeTab.id) as? OrbitPullRefreshWebView)
            ?.syncBarsHiddenState(false)
        onScrollBarsVisibilityChanged(true)
    }

    LaunchedEffect(activeTab.url) {
        scrollCoordinator.resetShown(animate = true)
        (webViewPool.getIfPresent(activeTab.id) as? OrbitPullRefreshWebView)
            ?.syncBarsHiddenState(false)
        onScrollBarsVisibilityChanged(true)
    }

    LaunchedEffect(pinBarsInLayout) {
        if (pinBarsInLayout) {
            scrollCoordinator.resetShown(animate = false)
            (webViewPool.getIfPresent(activeTab.id) as? OrbitPullRefreshWebView)
                ?.syncBarsHiddenState(false)
            onScrollBarsVisibilityChanged(true)
        }
    }

    LaunchedEffect(showBars, pinBarsInLayout) {
        if (!pinBarsInLayout) {
            val pullWebView = webViewPool.getIfPresent(activeTab.id) as? OrbitPullRefreshWebView
            if (scrollCoordinator.overlayBarsVisible != showBars ||
                scrollCoordinator.barsDockedInLayout != showBars
            ) {
                scrollCoordinator.setOverlayBarsVisible(showBars)
            }
            if (pullWebView != null && pullWebView.isBarsCurrentlyHidden != !showBars) {
                pullWebView.syncBarsHiddenState(!showBars)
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
                .background(MaterialTheme.colorScheme.surface)
                .clipToBounds()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        top = topInsetDp,
                        bottom = bottomInsetDp
                    )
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
                    dockedTopInsetPx = topInsetPx,
                    dockedBottomInsetPx = bottomChromeInsetPx,
                    pullRefreshFraction = pullRefreshFraction,
                    isPullRefreshing = isPullRefreshing,
                    onContextMenuRequested = onContextMenuRequested,
                    onDownloadRequested = onDownloadRequested,
                    onScrollBarsVisibilityChanged = onScrollBarsVisibilityChanged,
                    onDownloadRequestDetailed = onDownloadRequestDetailed
                )
            }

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
                    com.example.core.ui.theme.OrbitIncognitoPurple
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        val shownRatio = if (pinBarsInLayout) 1f else scrollCoordinator.overlayProgress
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
                            val barExtraPx = (scrollCoordinator.bottomChromeHeightPx - navBottomPx)
                                .coerceAtLeast(0f)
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
                                val barExtraPx = (scrollCoordinator.bottomChromeHeightPx - navBottomPx)
                                    .coerceAtLeast(0f)
                                -barExtraPx * shownRatio
                            }
                        }
                )
            }
        }
    }
}

@Composable
internal fun BlockedSiteRecoveryBanner(
    hint: BlockedSiteHint,
    isFullUnblockActive: Boolean,
    onRetryWithUnblock: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hostLabel = remember(hint.url) {
        UrlUtils.extractHost(hint.url).ifBlank { hint.url }
    }
    OrbitSurfaceCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("blocked_site_recovery_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Public,
                    contentDescription = null,
                    tint = OrbitEmerald,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.unblock_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.unblock_banner_subtitle, hostLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OrbitGhostButton(
                    text = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    modifier = Modifier.testTag("blocked_site_dismiss_button")
                )
                Spacer(modifier = Modifier.width(OrbitSpacing.xs))
                OrbitPrimaryButton(
                    text = if (isFullUnblockActive) {
                        stringResource(R.string.unblock_banner_action_rotate)
                    } else {
                        stringResource(R.string.unblock_banner_action_enable)
                    },
                    icon = Icons.Rounded.Refresh,
                    onClick = onRetryWithUnblock,
                    modifier = Modifier.testTag("blocked_site_unblock_retry_button")
                )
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
    webViewPool: OrbitWebViewPool,
    webChromeUiHandlers: WebChromeUiHandlers,
    pullRefreshCallbacks: PullRefreshCallbacks,
    scrollCoordinator: WebChromeScrollCoordinator? = null,
    canAllowHideBars: Boolean,
    dockedTopInsetPx: Int = 0,
    dockedBottomInsetPx: Int = 0,
    pullRefreshFraction: Float,
    isPullRefreshing: Boolean,
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit,
    onDownloadRequestDetailed: ((WebDownloadRequest) -> Unit)? = null
) {
    val latestContextMenu = rememberUpdatedState(onContextMenuRequested)
    val latestDownload = rememberUpdatedState(onDownloadRequested)
    val latestDetailedDownload = rememberUpdatedState(onDownloadRequestDetailed)
    val latestScrollBars = rememberUpdatedState(onScrollBarsVisibilityChanged)
    val stableContextMenu = remember { { target: WebContextMenuTarget -> latestContextMenu.value(target) } }
    val stableDownload = remember { { url: String, disp: String?, mime: String? -> latestDownload.value(url, disp, mime) } }
    val stableDetailedDownload = remember {
        { req: WebDownloadRequest ->
            val handler = latestDetailedDownload.value
            if (handler != null) {
                handler(req)
            } else {
                latestDownload.value(req.url, req.contentDisposition, req.mimeType)
            }
        }
    }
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
            val restoreSavedState = !viewModel.consumeDiscardSavedState(activeTab.id)
            val webView = webViewPool.getOrCreate(
                context = context,
                tab = activeTab,
                preferences = preferences,
                callbacks = viewModel,
                onContextMenuRequested = stableContextMenu,
                onDownloadRequested = stableDownload,
                webChromeUiHandlers = webChromeUiHandlers,
                restoreSavedState = restoreSavedState,
                onDownloadRequestDetailed = stableDetailedDownload
            )
            (webView as? OrbitPullRefreshWebView)?.let { pullWebView ->
                pullWebView.pullRefreshEnabled = !isStartPage
                pullWebView.pullRefreshCallbacks = pullRefreshCallbacks
                pullWebView.chromeScrollCoordinator = scrollCoordinator
                pullWebView.scrollToHideEnabled = canAllowHideBars
                pullWebView.onScrollBarsVisibilityChanged = stableScrollBars
                pullWebView.updateDockedInsetsPx(
                    nextTopPx = dockedTopInsetPx,
                    nextBottomPx = dockedBottomInsetPx
                )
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
                val hasBackForwardHistory = runCatching { webView.copyBackForwardList().size > 0 }.getOrDefault(false)
                if (!hasBackForwardHistory) {
                    webView.loadUrl(activeTab.url)
                }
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
