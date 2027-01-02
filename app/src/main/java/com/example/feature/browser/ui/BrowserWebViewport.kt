package com.example.feature.browser.ui

import android.content.Context
import android.view.ViewGroup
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.SiteUnblockMode
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoWebEngineSession
import com.example.core.webengine.HttpsFirstPolicy
import com.example.core.webengine.OrbitGeckoContainer
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.OrbitViewportMetrics
import com.example.feature.browser.model.BlockedSiteHint
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitWebPullRefreshOverlay
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator

/**
 * Hosts active GeckoView content together with [WebChromeScrollCoordinator] and [OrbitGeckoContainer]
 * so top & bottom chrome scrub and animate over the page on GPU layers with zero mid-scroll
 * SurfaceView resizing.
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
    showBars: Boolean? = null,
    isFullscreenVideo: Boolean,
    isImeVisible: Boolean,
    imeBottomPx: Int,
    isOmniboxFocused: Boolean,
    isQuickPanelOpen: Boolean,
    findInPageVisible: Boolean,
    pullRefreshFraction: Float = 0f,
    pullRefreshFractionProvider: (() -> Float)? = null,
    isPullRefreshing: Boolean,
    snackbarHostState: SnackbarHostState,
    blockedSiteHint: BlockedSiteHint? = null,
    onEnableUnblockAndRetry: () -> Unit = {},
    onDismissBlockedSiteHint: () -> Unit = {},
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit = {},
    onContainerChanged: (OrbitGeckoContainer?) -> Unit = {},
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
    val dockBarsInLayout = !isFullscreenVideo && pinBarsInLayout
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navBottomPx = with(density) { navBottomDp.toPx() }
    val imeBottomDp = with(density) { imeBottomPx.toDp() }
    val pinnedTopDp = with(density) { pinnedTopBarHeightPx.toDp() }
    val dockedBottomDp = with(density) { bottomChromeHeightPx.toDp() }
    val topInsetDp = if (dockBarsInLayout && scrollCoordinator.overlayProgress >= 0.99f) pinnedTopDp else 0.dp
    val shouldLiftViewportForIme = isImeVisible && !isOmniboxFocused && !isQuickPanelOpen
    val bottomInsetDp = when {
        isFullscreenVideo -> 0.dp
        shouldLiftViewportForIme -> imeBottomDp
        dockBarsInLayout && scrollCoordinator.overlayProgress >= 0.99f -> dockedBottomDp
        else -> navBottomDp
    }

    var lastNavigationTabId by remember { mutableStateOf<String?>(null) }
    var lastNavigationHost by remember { mutableStateOf<String?>(null) }
    var lastNavigationBaseUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeTab.id, activeTab.url, activeTab.isLoading) {
        val currentHost = UrlUtils.extractHost(activeTab.url).lowercase()
        val currentBaseUrl = activeTab.url.substringBefore('#')
        val isTabSwitch = activeTab.id != lastNavigationTabId
        val isNewHost = lastNavigationHost != null && currentHost != lastNavigationHost
        val isNewDocumentLoad = lastNavigationBaseUrl != null &&
            currentBaseUrl != lastNavigationBaseUrl &&
            activeTab.isLoading
        val isStartPageUrl = UrlUtils.isStartPage(activeTab.url)
        if (isTabSwitch || isNewHost || isNewDocumentLoad || isStartPageUrl) {
            val resetScrollY = if (isTabSwitch) 0 else (geckoContainer?.currentScrollYProvider?.invoke() ?: 0)
            geckoContainer?.onNavigationReset(resetScrollY)
            scrollCoordinator.resetShown(animate = false)
            geckoContainer?.syncBarsHiddenState(false)
            onScrollBarsVisibilityChanged(true)
        }
        lastNavigationTabId = activeTab.id
        lastNavigationHost = currentHost
        lastNavigationBaseUrl = currentBaseUrl
    }

    LaunchedEffect(pinBarsInLayout, isImeVisible) {
        if ((pinBarsInLayout || !isImeVisible) && !isFullscreenVideo && (pinBarsInLayout || scrollCoordinator.overlayProgress < 0.01f)) {
            if (scrollCoordinator.overlayProgress < 0.99f) {
                scrollCoordinator.setOverlayBarsVisible(visible = true, dockImmediatelyIfShown = true)
            } else {
                scrollCoordinator.resetShown(animate = false)
            }
            geckoContainer?.syncBarsHiddenState(false)
            onScrollBarsVisibilityChanged(true)
        }
    }

    if (showBars != null) {
        LaunchedEffect(showBars, pinBarsInLayout, isFullscreenVideo) {
            if (!pinBarsInLayout && !isFullscreenVideo) {
                if (scrollCoordinator.overlayBarsVisible != showBars) {
                    scrollCoordinator.setOverlayBarsVisible(showBars)
                }
                val container = geckoContainer
                if (container != null && container.isBarsCurrentlyHidden != !showBars) {
                    container.syncBarsHiddenState(!showBars)
                }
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

    LaunchedEffect(geckoContainer, isFullscreenVideo) {
        val container = geckoContainer ?: return@LaunchedEffect
        container.syncWindowInsetPolicy(
            suppressConsumedTopBottomInsets = !isFullscreenVideo,
            suppressConsumedImeInset = !isFullscreenVideo
        )
    }

    LaunchedEffect(
        geckoContainer,
        pinBarsInLayout,
        isFullscreenVideo,
        navBottomPx
    ) {
        val container = geckoContainer ?: return@LaunchedEffect
        if (pinBarsInLayout || isFullscreenVideo) {
            container.updateDynamicToolbarInsets(maxToolbarHeightPx = 0, verticalClippingPx = 0)
        } else {
            snapshotFlow {
                OrbitViewportMetrics.computeDynamicToolbarInsets(
                    pinBarsInLayout = false,
                    isFullscreenVideo = false,
                    topHeaderHeightPx = scrollCoordinator.topHeaderHeightPx,
                    bottomChromeHeightPx = scrollCoordinator.bottomChromeHeightPx,
                    navBottomPx = navBottomPx,
                    overlayProgress = scrollCoordinator.overlayProgress
                )
            }.collect { insets ->
                container.updateDynamicToolbarInsets(
                    maxToolbarHeightPx = insets.maxToolbarHeightPx,
                    verticalClippingPx = insets.verticalClippingPx
                )
            }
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
                    .graphicsLayer {
                        val useOverlayTranslation = (!pinBarsInLayout || scrollCoordinator.overlayProgress < 0.99f) && !isFullscreenVideo
                        translationY = if (useOverlayTranslation) {
                            scrollCoordinator.topHeaderHeightPx * scrollCoordinator.overlayProgress
                        } else {
                            0f
                        }
                    }
                    .testTag("browser_web_viewport_container")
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
                    pullRefreshFractionProvider = pullRefreshFractionProvider,
                    isPullRefreshing = isPullRefreshing,
                    onContainerReady = {
                        geckoContainer = it
                        onContainerChanged(it)
                    },
                    onContainerReleased = { onContainerChanged(null) },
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
                            val shownRatio = if (pinBarsInLayout && scrollCoordinator.overlayProgress >= 0.99f) 1f else scrollCoordinator.overlayProgress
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
                            val shownRatio = if (pinBarsInLayout && scrollCoordinator.overlayProgress >= 0.99f) 1f else scrollCoordinator.overlayProgress
                            translationY = (scrollCoordinator.topHeaderHeightPx * shownRatio) - size.height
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
                                val shownRatio = if (pinBarsInLayout && scrollCoordinator.overlayProgress >= 0.99f) 1f else scrollCoordinator.overlayProgress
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
                                val shownRatio = if (pinBarsInLayout && scrollCoordinator.overlayProgress >= 0.99f) 1f else scrollCoordinator.overlayProgress
                                val barExtraPx = (scrollCoordinator.bottomChromeHeightPx - navBottomPx).coerceAtLeast(0f)
                                -barExtraPx * shownRatio
                            }
                        }
                )

                val failedUpgradeOffers by HttpsFirstPolicy.defaultTracker.failedUpgradeOffers.collectAsStateWithLifecycle()
                val dismissedHttpHosts by HttpsFirstPolicy.defaultTracker.dismissedWarningHostsFlow.collectAsStateWithLifecycle()
                val fallbackOffer = failedUpgradeOffers[activeTab.id]
                val activeHost = HttpsFirstPolicy.extractNormalizedHost(activeTab.url)
                val showInsecureWarning = blockedSiteHint == null &&
                    fallbackOffer == null &&
                    HttpsFirstPolicy.isInsecureHttpPage(activeTab.url) &&
                    (activeHost == null || activeHost !in dismissedHttpHosts)
                val bannerModifier = Modifier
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
                            val shownRatio = if (pinBarsInLayout && scrollCoordinator.overlayProgress >= 0.99f) 1f else scrollCoordinator.overlayProgress
                            val barExtraPx = (scrollCoordinator.bottomChromeHeightPx - navBottomPx).coerceAtLeast(0f)
                            -barExtraPx * shownRatio
                        }
                    }

                when {
                    blockedSiteHint != null -> BlockedSiteRecoveryBanner(
                        hint = blockedSiteHint,
                        isFullUnblockActive = preferences.siteUnblockMode == SiteUnblockMode.DOH_AND_DPI,
                        onRetryWithUnblock = onEnableUnblockAndRetry,
                        onDismiss = onDismissBlockedSiteHint,
                        modifier = bannerModifier
                    )
                    fallbackOffer != null -> BrowserInsecureHttpBanner(
                        url = fallbackOffer.httpFallbackUrl,
                        isUpgradeFallbackOffer = true,
                        onPrimaryAction = {
                            HttpsFirstPolicy.defaultTracker.allowHttpHost(fallbackOffer.httpFallbackUrl)
                            HttpsFirstPolicy.defaultTracker.clearFailedUpgradeOffer(activeTab.id)
                            viewModel.loadUrlInActiveTab(fallbackOffer.httpFallbackUrl)
                        },
                        onDismiss = {
                            HttpsFirstPolicy.defaultTracker.clearFailedUpgradeOffer(activeTab.id)
                        },
                        modifier = bannerModifier
                    )
                    showInsecureWarning -> BrowserInsecureHttpBanner(
                        url = activeTab.url,
                        isUpgradeFallbackOffer = false,
                        onPrimaryAction = {
                            HttpsFirstPolicy.defaultTracker.disallowHttpHost(activeTab.url)
                            val httpsUrl = HttpsFirstPolicy.upgradeHttpToHttps(activeTab.url)
                            HttpsFirstPolicy.defaultTracker.recordUpgradeAttempt(activeTab.id, httpsUrl, activeTab.url)
                            viewModel.loadUrlInActiveTab(httpsUrl)
                        },
                        onDismiss = {
                            HttpsFirstPolicy.defaultTracker.dismissWarningForHost(activeTab.url)
                        },
                        modifier = bannerModifier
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
    pullRefreshFraction: Float = 0f,
    pullRefreshFractionProvider: (() -> Float)? = null,
    isPullRefreshing: Boolean,
    onContainerReady: (OrbitGeckoContainer) -> Unit = {},
    onContainerReleased: () -> Unit = {},
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit,
    onDownloadRequestDetailed: ((EngineDownloadRequest) -> Unit)? = null
) {
    val latestContextMenu = rememberUpdatedState(onContextMenuRequested)
    val latestDownload = rememberUpdatedState(onDownloadRequested)
    val latestDetailedDownload = rememberUpdatedState(onDownloadRequestDetailed)
    val latestScrollBars = rememberUpdatedState(onScrollBarsVisibilityChanged)
    val latestActiveTabId = rememberUpdatedState(activeTab.id)
    val latestSessionRef = remember { arrayOfNulls<GeckoWebEngineSession>(1) }
    val stableContextMenu = remember { { target: WebContextMenuTarget -> latestContextMenu.value(target) } }
    val stableDownload = remember { { url: String, disp: String?, mime: String? -> latestDownload.value(url, disp, mime) } }
    val stableDetailedDownload = remember {
        { req: EngineDownloadRequest ->
            val handler = latestDetailedDownload.value
            if (handler != null) handler(req) else latestDownload.value(req.url, req.contentDisposition, req.mimeType)
        }
    }
    val stableScrollBars = remember { { visible: Boolean -> latestScrollBars.value(visible) } }
    val stableCurrentScrollY = remember { { latestSessionRef[0]?.lastKnownScrollY ?: 0 } }
    val stableAutofillApplied = remember(sessionPool) {
        { sessionPool.markExternalSystemAutofillApplied(latestActiveTabId.value) }
    }
    val surfaceCoverArgb = MaterialTheme.colorScheme.surface.toArgb()
    var containerRef by remember { mutableStateOf<OrbitGeckoContainer?>(null) }
    val stableScrollChanged = remember {
        { tabId: String, scrollY: Int ->
            if (tabId == latestActiveTabId.value) {
                containerRef?.onGeckoScrollChanged(scrollY)
            }
        }
    }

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
            if (containerRef !== container) {
                containerRef = container
                onContainerReady(container)
            }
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
                onScrollPositionChanged = stableScrollChanged,
                resumeImmediately = false
            )
            latestSessionRef[0] = session as? GeckoWebEngineSession
            container.pullRefreshEnabled = !isStartPage && !isFullscreenVideo
            container.pullRefreshCallbacks = pullRefreshCallbacks
            container.chromeScrollCoordinator = scrollCoordinator
            container.scrollToHideEnabled = canAllowHideBars && !isFullscreenVideo
            container.onScrollBarsVisibilityChanged = stableScrollBars
            container.currentScrollYProvider = stableCurrentScrollY
            val pendingUrl = if (isStartPage) null else viewModel.consumePendingLoad(activeTab.id)
            val effectiveAutofillUrl = if (isStartPage) {
                null
            } else {
                pendingUrl?.takeIf { !UrlUtils.isStartPage(it) }
                    ?: session.currentUrl?.takeIf { !UrlUtils.isStartPage(it) }
                    ?: activeTab.url
            }
            container.syncAutofillPolicy(
                enabled = preferences.systemAutofillEnabled,
                isIncognito = activeTab.isIncognito,
                allowInPrivate = preferences.systemAutofillInPrivateTabs,
                url = effectiveAutofillUrl
            )
            container.setOnSystemAutofillApplied(stableAutofillApplied)
            container.syncSurfaceCoverColor(surfaceCoverArgb)
            container.bindSession(session)
            if (!isStartPage) {
                session.resumeSession()
            }

            val justRestored = sessionPool.consumeJustRestoredFlag(activeTab.id)
            val currentBlank = session.currentUrl.isNullOrBlank() || session.currentUrl.equals("about:blank", ignoreCase = true)
            if (pendingUrl != null && !UrlUtils.isStartPage(pendingUrl)) {
                session.loadUrl(pendingUrl)
            } else if ((!justRestored || currentBlank) &&
                currentBlank &&
                !session.canGoBack &&
                !UrlUtils.isStartPage(activeTab.url) &&
                activeTab.url != UrlUtils.POPUP_BLANK_URL &&
                session.lastDispatchedUrl != activeTab.url
            ) {
                session.loadUrl(activeTab.url)
            }
        },
        onRelease = { container ->
            if (containerRef === container) {
                containerRef = null
            }
            latestSessionRef[0] = null
            onContainerReleased()
            container.unbindSession()
        }
    )
    if (!isFullscreenVideo) {
        OrbitWebPullRefreshOverlayHost(
            pullRefreshFraction = pullRefreshFraction,
            pullRefreshFractionProvider = pullRefreshFractionProvider,
            isRefreshing = isPullRefreshing
        )
    }
}

@Composable
private fun OrbitWebPullRefreshOverlayHost(
    pullRefreshFraction: Float,
    pullRefreshFractionProvider: (() -> Float)?,
    isRefreshing: Boolean
) {
    OrbitWebPullRefreshOverlay(
        pullFraction = pullRefreshFractionProvider?.invoke() ?: pullRefreshFraction,
        isRefreshing = isRefreshing
    )
}
