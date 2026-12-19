package com.example.feature.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoWebEngineSession
import com.example.core.webengine.OrbitGeckoView
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MINI_BROWSER_SESSION_ID
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.MiniWebCommand
import com.example.feature.browser.model.SpeedDialShortcut
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel

@Composable
internal fun BrowserMiniCommandsEffect(
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool
) {
    LaunchedEffect(viewModel, sessionPool) {
        viewModel.miniCommands.collect { cmd ->
            when (cmd) {
                is MiniWebCommand.LoadUrl -> {
                    sessionPool.getMiniSessionIfPresent()?.let { session ->
                        viewModel.clearMiniPendingLoad(cmd.url)
                        session.loadUrl(cmd.url)
                    }
                }
                MiniWebCommand.Reload -> sessionPool.getMiniSessionIfPresent()?.reload()
                MiniWebCommand.StopLoading -> sessionPool.getMiniSessionIfPresent()?.stopLoading()
                MiniWebCommand.GoBack -> sessionPool.getMiniSessionIfPresent()?.goBack()
                MiniWebCommand.GoForward -> sessionPool.getMiniSessionIfPresent()?.goForward()
                MiniWebCommand.Destroy -> sessionPool.destroyMiniSession()
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun MiniBrowserSheet(
    context: Context,
    miniState: MiniBrowserUiState,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    speedDialItems: List<SpeedDialShortcut>,
    preferences: BrowserPreferences,
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool,
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequestDetailed: (EngineDownloadRequest) -> Unit,
    onInstallExtensionFromUrl: (String) -> Unit,
    onGeckoViewChanged: (OrbitGeckoView?) -> Unit = {}
) {
    val surfaceColorArgb = MaterialTheme.colorScheme.surface.toArgb()
    val webChromeState = rememberBrowserWebChromeState(
        activeTabId = MINI_BROWSER_SESSION_ID,
        onOpenPopupUrl = { popupUrl ->
            viewModel.loadUrlInMiniBrowser(popupUrl)
        },
        onCloseTabRequested = viewModel::closeMiniBrowser,
        onInstallExtensionFromUrl = onInstallExtensionFromUrl
    )
    val latestContextMenu = rememberUpdatedState(onContextMenuRequested)
    val latestDownloadDetailed = rememberUpdatedState(onDownloadRequestDetailed)
    val stableContextMenu = remember { { target: WebContextMenuTarget -> latestContextMenu.value(target) } }
    val stableDownloadDetailed = remember { { req: EngineDownloadRequest -> latestDownloadDetailed.value(req) } }

    DisposableEffect(miniState.isSheetVisible) {
        onDispose {
            sessionPool.getMiniSessionIfPresent()?.pauseSession()
        }
    }

    MiniBrowserSheetContent(
        miniState = miniState,
        tabs = tabs,
        activeTabId = activeTabId,
        speedDialItems = speedDialItems,
        searchEngine = preferences.searchEngine,
        onSubmitOmnibox = viewModel::submitMiniBrowserOmnibox,
        onReloadOrStop = viewModel::reloadOrStopMiniBrowser,
        onToggleHeight = viewModel::toggleMiniBrowserHeight,
        onToggleIncognito = viewModel::setMiniBrowserIncognito,
        onSelectMainTab = viewModel::selectTab,
        onNewMainTab = { viewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL) },
        onLoadTabInMini = viewModel::loadTabIntoMiniBrowser,
        onPullActiveTabToMini = viewModel::pullActiveMainTabToMiniBrowser,
        onLoadUrlInMini = viewModel::loadUrlInMiniBrowser,
        onBack = viewModel::goBackMiniBrowser,
        onForward = viewModel::goForwardMiniBrowser,
        onSwapWithMain = viewModel::swapMainAndMiniBrowser,
        onPromoteToTab = viewModel::promoteMiniBrowserToMainTab,
        onMinimize = viewModel::minimizeMiniBrowser,
        onClose = viewModel::closeMiniBrowser
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("mini_browser_geckoview"),
            factory = { ctx ->
                OrbitGeckoView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    coverUntilFirstPaint(surfaceColorArgb)
                    suppressConsumedTopBottomInsets = true
                    suppressConsumedImeInset = true
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN,
                            MotionEvent.ACTION_MOVE -> {
                                view.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        false
                    }
                    onGeckoViewChanged(this)
                }
            },
            update = { geckoView ->
                onGeckoViewChanged(geckoView)
                val session = sessionPool.getOrCreateMiniSession(
                    context = context,
                    isIncognito = miniState.isIncognito,
                    preferences = preferences,
                    callbacks = viewModel.miniSessionCallbacks,
                    onContextMenuRequested = stableContextMenu,
                    chromeUiHandlers = webChromeState.handlers,
                    onDownloadRequestDetailed = stableDownloadDetailed
                )
                session.resumeSession()
                val pendingUrl = viewModel.consumeMiniPendingLoad()
                val effectiveAutofillUrl = pendingUrl?.takeIf { !UrlUtils.isStartPage(it) }
                    ?: session.currentUrl?.takeIf { !UrlUtils.isStartPage(it) }
                    ?: miniState.url
                geckoView.syncAutofillPolicy(
                    enabled = preferences.systemAutofillEnabled,
                    isIncognito = miniState.isIncognito,
                    allowInPrivate = preferences.systemAutofillInPrivateTabs,
                    url = effectiveAutofillUrl
                )
                geckoView.onSystemAutofillApplied = {
                    sessionPool.markExternalSystemAutofillApplied(MINI_BROWSER_SESSION_ID)
                }

                val geckoWrapper = session as? GeckoWebEngineSession
                if (geckoWrapper != null) {
                    if (geckoView.session !== geckoWrapper.geckoSession) {
                        if (geckoView.session != null) {
                            runCatching { geckoView.releaseSession() }
                        }
                        geckoView.setSession(geckoWrapper.geckoSession)
                    }
                    geckoWrapper.attachGeckoView(geckoView)
                }

                if (pendingUrl != null && !UrlUtils.isStartPage(pendingUrl)) {
                    session.loadUrl(pendingUrl)
                } else if (session.currentUrl.isNullOrBlank() &&
                    miniState.hasActiveSession &&
                    !UrlUtils.isStartPage(miniState.url) &&
                    session.lastDispatchedUrl != miniState.url
                ) {
                    session.loadUrl(miniState.url)
                }
            },
            onRelease = { geckoView ->
                onGeckoViewChanged(null)
                geckoView.onSystemAutofillApplied = null
                (sessionPool.getMiniSessionIfPresent() as? GeckoWebEngineSession)?.detachGeckoView(geckoView)
                runCatching { geckoView.releaseSession() }
                sessionPool.getMiniSessionIfPresent()?.pauseSession()
            }
        )
    }

    BrowserJsDialogHost(
        request = webChromeState.activeJsDialog,
        onDismissed = webChromeState.dismissJsDialog
    )

    BrowserWebPromptHost(
        request = webChromeState.activeWebPrompt,
        onDismissed = webChromeState.dismissWebPrompt
    )
}

@Composable
internal fun MiniBrowserSheetContent(
    miniState: MiniBrowserUiState,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    speedDialItems: List<SpeedDialShortcut>,
    searchEngine: com.example.core.common.SearchEngine = com.example.core.common.SearchEngine.DUCKDUCKGO,
    onSubmitOmnibox: (String) -> Unit,
    onReloadOrStop: () -> Unit,
    onToggleHeight: () -> Unit,
    onToggleIncognito: (Boolean) -> Unit,
    onSelectMainTab: (String) -> Unit,
    onNewMainTab: () -> Unit,
    onLoadTabInMini: (String) -> Unit,
    onPullActiveTabToMini: () -> Unit,
    onLoadUrlInMini: (String) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSwapWithMain: () -> Unit,
    onPromoteToTab: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    viewport: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("mini_browser_web_placeholder")
        )
    }
) {
    val hasWebPage = miniState.hasActiveSession && !UrlUtils.isStartPage(miniState.url)
    val activeMainTab = remember(tabs, activeTabId) { tabs.firstOrNull { it.id == activeTabId } }
    val activeMainHasWeb = activeMainTab != null && !UrlUtils.isStartPage(activeMainTab.url)
    val omniboxFocusRequester = remember { FocusRequester() }

    BackHandler(onBack = {
        if (hasWebPage && miniState.canGoBack) {
            onBack()
        } else {
            onMinimize()
        }
    })

    OrbitModalBottomSheet(
        onDismissRequest = onMinimize,
        scrollable = false,
        horizontalPadding = 12.dp,
        bottomPadding = 8.dp,
        verticalSpacing = 6.dp,
        modifier = Modifier.testTag("mini_browser_sheet")
    ) {
        Box(modifier = Modifier.size(0.dp).focusable())
        MiniBrowserTopBar(
            miniState = miniState,
            searchEngine = searchEngine,
            omniboxFocusRequester = omniboxFocusRequester,
            onSubmitOmnibox = onSubmitOmnibox,
            onReloadOrStop = onReloadOrStop,
            onToggleHeight = onToggleHeight,
            onClose = onClose
        )

        if (miniState.isLoading) {
            LinearProgressIndicator(
                progress = { (miniState.progress / 100f).coerceIn(0.08f, 1f) },
                color = if (miniState.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .testTag("mini_browser_progress")
            )
        }

        MiniRunningTabsStrip(
            tabs = tabs,
            activeTabId = activeTabId,
            miniUrl = miniState.url,
            onSelectMainTab = onSelectMainTab,
            onNewMainTab = onNewMainTab,
            onLoadTabInMini = onLoadTabInMini,
            onPullActiveTabToMini = onPullActiveTabToMini
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
        ) {
            val targetViewportHeight = if (constraints.hasBoundedHeight && maxHeight.value.isFinite()) {
                val fraction = if (miniState.isExpandedHeight) 0.72f else 0.44f
                (maxHeight * fraction).coerceIn(240.dp, 620.dp)
            } else {
                if (miniState.isExpandedHeight) 520.dp else 330.dp
            }
            val animatedHeight by animateDpAsState(
                targetValue = targetViewportHeight,
                animationSpec = tween(durationMillis = OrbitMotion.StandardMs),
                label = "mini_browser_height"
            )

            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(animatedHeight)
                        .clip(OrbitShapeTokens.Control)
                ) {
                    if (hasWebPage) {
                        viewport()
                    } else {
                        MiniBrowserStartWorkspace(
                            miniState = miniState,
                            tabs = tabs,
                            activeTabId = activeTabId,
                            speedDialItems = speedDialItems,
                            onToggleIncognito = onToggleIncognito,
                            onPullActiveTab = onPullActiveTabToMini,
                            onLoadUrl = onLoadUrlInMini,
                            onFocusSearch = { omniboxFocusRequester.requestFocus() }
                        )
                    }
                }

                MiniBrowserBottomDock(
                    canGoBack = hasWebPage,
                    canGoForward = hasWebPage && miniState.canGoForward,
                    canSwap = hasWebPage || activeMainHasWeb,
                    canPromote = hasWebPage,
                    onBack = onBack,
                    onForward = onForward,
                    onSwap = onSwapWithMain,
                    onPromoteToTab = onPromoteToTab,
                    onMinimize = onMinimize
                )
            }
        }
    }
}
