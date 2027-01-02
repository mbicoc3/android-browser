package com.example.feature.browser.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.OrbitClipboardHelper
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoWebEngineSession
import com.example.core.webengine.OrbitGeckoView
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MINI_BROWSER_SESSION_ID
import com.example.feature.browser.model.MiniBrowserHeightMode
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.SpeedDialShortcut
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import org.mozilla.geckoview.GeckoSession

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
    onGeckoViewChanged: (OrbitGeckoView?) -> Unit = {},
    renderAsPinnedDock: Boolean = false,
    modifier: Modifier = Modifier
) {
    val surfaceColorArgb = MaterialTheme.colorScheme.surface.toArgb()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var activePopupWrapper by remember { mutableStateOf<GeckoWebEngineSession?>(null) }
    var popupChromeHandlersRef by remember { mutableStateOf<EngineChromeUiHandlers?>(null) }
    val closeActivePopup: () -> Unit = remember(sessionPool) {
        {
            val closing = activePopupWrapper
            activePopupWrapper = null
            closing?.destroySession()
            sessionPool.getMiniSessionIfPresent()?.resumeSession()
        }
    }
    val postCloseActivePopup: () -> Unit = remember(mainHandler, closeActivePopup) {
        { mainHandler.post { closeActivePopup() } }
    }
    val webChromeState = rememberBrowserWebChromeState(
        activeTabId = MINI_BROWSER_SESSION_ID,
        onOpenPopupUrl = { popupUrl -> viewModel.loadUrlInMiniBrowser(popupUrl) },
        onOpenPopupSession = { popupUri ->
            activePopupWrapper?.destroySession()
            val opener = sessionPool.getMiniSessionIfPresent() as? GeckoWebEngineSession
            opener?.keepAliveWithoutFocus()
            val initialUrl = popupUri.trim().takeIf { it.isNotBlank() && !UrlUtils.isStartPage(it) }
            val noopBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(
                    requestUrl: String,
                    documentHost: String?,
                    category: WebResourceCategory
                ): BlockDecision = BlockDecision(shouldBlock = false)

                override fun cosmeticCssForHost(host: String?): String? = null
            }
            val popupWrapper = GeckoWebEngineSession(
                context = context,
                tabId = "${MINI_BROWSER_SESSION_ID}_popup",
                isIncognito = miniState.isIncognito,
                sandboxProfileName = null,
                initialDesktopMode = false,
                preferencesProvider = { preferences },
                contentBlocker = noopBlocker,
                callbacks = viewModel.miniSessionCallbacks,
                contextMenuProvider = { onContextMenuRequested },
                chromeHandlersProvider = { popupChromeHandlersRef },
                downloadInterceptProvider = { onDownloadRequestDetailed },
                deferOpen = true,
                initialDispatchedUrl = initialUrl
            )
            popupWrapper.geckoSession.contentDelegate?.let { existingContent ->
                popupWrapper.geckoSession.contentDelegate = object : GeckoSession.ContentDelegate by existingContent {
                    override fun onCloseRequest(session: GeckoSession) {
                        popupWrapper.syncExternalOpenStateIfNeeded()
                        postCloseActivePopup()
                    }
                    override fun onCrash(session: GeckoSession) { postCloseActivePopup() }
                    override fun onKill(session: GeckoSession) { postCloseActivePopup() }
                }
            }
            activePopupWrapper = popupWrapper
            popupWrapper.geckoSession
        },
        onCloseTabRequested = {
            if (activePopupWrapper != null) closeActivePopup() else viewModel.closeMiniBrowser()
        },
        onCloseSpecificTabRequested = { tabId ->
            if (tabId == "${MINI_BROWSER_SESSION_ID}_popup") closeActivePopup() else viewModel.closeMiniBrowser()
        },
        onInstallExtensionFromUrl = onInstallExtensionFromUrl
    )
    popupChromeHandlersRef = webChromeState.handlers
    val latestContextMenu = rememberUpdatedState(onContextMenuRequested)
    val latestDownloadDetailed = rememberUpdatedState(onDownloadRequestDetailed)
    val stableContextMenu = remember { { target: WebContextMenuTarget -> latestContextMenu.value(target) } }
    val stableDownloadDetailed = remember { { req: EngineDownloadRequest -> latestDownloadDetailed.value(req) } }

    DisposableEffect(miniState.isSheetVisible, renderAsPinnedDock) {
        onDispose {
            activePopupWrapper?.destroySession()
            activePopupWrapper = null
            sessionPool.getMiniSessionIfPresent()?.pauseSession()
        }
    }

    val clipboardManager = LocalClipboardManager.current
    val clipboardPreview = remember(miniState.isSheetVisible, miniState.hasActiveSession, miniState.activeMiniTabId) {
        if (OrbitClipboardHelper.hasClipboardText(context, clipboardManager)) {
            OrbitClipboardHelper.readClipboardText(context, clipboardManager)
                .trim()
                .takeIf { it.isNotBlank() && it != miniState.url }
        } else null
    }

    MiniBrowserSheetContent(
        miniState = miniState,
        tabs = tabs,
        activeTabId = activeTabId,
        speedDialItems = speedDialItems,
        searchEngine = preferences.searchEngine,
        hasActivePopup = activePopupWrapper != null,
        clipboardPreview = clipboardPreview,
        renderAsPinnedDock = renderAsPinnedDock,
        modifier = modifier,
        onPasteAndGo = viewModel::submitMiniBrowserOmnibox,
        onSubmitOmnibox = viewModel::submitMiniBrowserOmnibox,
        onReloadOrStop = viewModel::reloadOrStopMiniBrowser,
        onTogglePin = viewModel::toggleMiniBrowserPinned,
        onToggleHeight = viewModel::toggleMiniBrowserHeight,
        onSelectHeightMode = viewModel::setMiniBrowserHeightMode,
        onToggleIncognito = viewModel::setMiniBrowserIncognito,
        onToggleDesktopMode = viewModel::toggleMiniBrowserDesktopMode,
        onToggleFind = viewModel::toggleMiniBrowserFind,
        onFindQueryChange = viewModel::updateMiniBrowserFindQuery,
        onFindNext = viewModel::findNextMiniMatch,
        onToggleBookmark = viewModel::toggleMiniBrowserBookmark,
        onCopyLink = {
            if (miniState.url.isNotBlank()) {
                copyTextToClipboard(context, "Mini URL", miniState.url)
                Toast.makeText(context, context.getString(R.string.mini_browser_link_copied), Toast.LENGTH_SHORT).show()
            }
        },
        onSharePage = {
            if (miniState.url.isNotBlank()) {
                com.example.core.common.OrbitShareHelper.shareWithChooser(
                    context = context,
                    title = miniState.title,
                    text = miniState.url
                )
            }
        },
        onGoHome = viewModel::resetMiniBrowserToStart,
        onSelectMiniTab = viewModel::selectMiniTab,
        onNewMiniTab = { viewModel.openNewMiniTab() },
        onCloseMiniTab = viewModel::closeMiniTab,
        onSelectMainTab = viewModel::selectTab,
        onNewMainTab = { viewModel.openUrlInNewTab(UrlUtils.START_PAGE_URL) },
        onLoadTabInMini = viewModel::loadTabIntoMiniBrowser,
        onPullActiveTabToMini = viewModel::pullActiveMainTabToMiniBrowser,
        onLoadUrlInMini = viewModel::loadUrlInMiniBrowser,
        onBack = {
            val popup = activePopupWrapper
            if (popup != null) {
                if (popup.canGoBack) popup.goBack() else closeActivePopup()
            } else {
                viewModel.goBackMiniBrowser()
            }
        },
        onForward = viewModel::goForwardMiniBrowser,
        onSwapWithMain = viewModel::swapMainAndMiniBrowser,
        onPromoteToTab = viewModel::promoteMiniBrowserToMainTab,
        onMinimize = viewModel::minimizeMiniBrowser,
        onClose = {
            activePopupWrapper?.destroySession()
            activePopupWrapper = null
            viewModel.closeMiniBrowser()
        }
    ) {
        MiniBrowserGeckoViewport(
            context = context,
            isIncognito = miniState.isIncognito,
            isDesktopMode = miniState.isDesktopMode,
            hasActiveSession = miniState.hasActiveSession,
            url = miniState.url,
            preferences = preferences,
            viewModel = viewModel,
            sessionPool = sessionPool,
            surfaceColorArgb = surfaceColorArgb,
            activePopupWrapper = activePopupWrapper,
            chromeHandlers = webChromeState.handlers,
            onContextMenuRequested = stableContextMenu,
            onDownloadRequestDetailed = stableDownloadDetailed,
            onGeckoViewChanged = onGeckoViewChanged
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
    BrowserSitePermissionHost(
        siteRequest = webChromeState.activeSitePermissionPrompt,
        androidRequest = webChromeState.activeAndroidPermissionPrompt,
        onDismissSiteRequest = webChromeState.dismissSitePermissionPrompt,
        onDismissAndroidRequest = webChromeState.dismissAndroidPermissionPrompt
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MiniBrowserSheetContent(
    miniState: MiniBrowserUiState,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    speedDialItems: List<SpeedDialShortcut>,
    searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    hasActivePopup: Boolean = false,
    clipboardPreview: String? = null,
    renderAsPinnedDock: Boolean = false,
    showMainTabsInitially: Boolean = false,
    modifier: Modifier = Modifier,
    onPasteAndGo: (String) -> Unit = {},
    onSubmitOmnibox: (String) -> Unit,
    onReloadOrStop: () -> Unit,
    onTogglePin: () -> Unit = {},
    onToggleHeight: () -> Unit,
    onSelectHeightMode: (MiniBrowserHeightMode) -> Unit = {},
    onToggleIncognito: (Boolean) -> Unit,
    onToggleDesktopMode: () -> Unit = {},
    onToggleFind: (Boolean) -> Unit = {},
    onFindQueryChange: (String) -> Unit = {},
    onFindNext: (Boolean) -> Unit = {},
    onToggleBookmark: () -> Unit = {},
    onCopyLink: () -> Unit = {},
    onSharePage: () -> Unit = {},
    onGoHome: () -> Unit = {},
    onSelectMiniTab: (String) -> Unit = {},
    onNewMiniTab: () -> Unit = {},
    onCloseMiniTab: (String) -> Unit = {},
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
    val palette = rememberOrbitSurfacePalette()
    val accent = if (miniState.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val resizeController = rememberMiniBrowserResizeController(
        heightMode = miniState.heightMode,
        canMinimize = !renderAsPinnedDock,
        onSelectHeightMode = onSelectHeightMode,
        onToggleHeight = onToggleHeight,
        onMinimize = onMinimize
    )
    val resizeHandleContent: @Composable () -> Unit = {
        MiniBrowserResizeHandle(
            controller = resizeController,
            accentColor = accent,
            isPinnedDock = renderAsPinnedDock
        )
    }

    BackHandler(
        enabled = !renderAsPinnedDock || miniState.findVisible || shouldMiniBackNavigateOrClosePopup(hasActivePopup, hasWebPage, miniState.canGoBack),
        onBack = {
            when {
                miniState.findVisible -> onToggleFind(false)
                shouldMiniBackNavigateOrClosePopup(hasActivePopup, hasWebPage, miniState.canGoBack) -> onBack()
                !renderAsPinnedDock -> onMinimize()
            }
        }
    )

    val innerBody: @Composable ColumnScope.() -> Unit = {
        Box(modifier = Modifier.size(0.dp).focusable())
        MiniBrowserTopBar(
            miniState = miniState,
            searchEngine = searchEngine,
            omniboxFocusRequester = omniboxFocusRequester,
            clipboardPreview = clipboardPreview,
            onPasteAndGo = onPasteAndGo,
            onSubmitOmnibox = onSubmitOmnibox,
            onReloadOrStop = onReloadOrStop,
            onTogglePin = onTogglePin,
            onNewMiniTab = onNewMiniTab,
            onSelectHeightMode = resizeController::selectPreset,
            onToggleIncognito = onToggleIncognito,
            onToggleDesktopMode = onToggleDesktopMode,
            onOpenFind = { onToggleFind(true) },
            onToggleBookmark = onToggleBookmark,
            onCopyLink = onCopyLink,
            onSharePage = onSharePage,
            onPromoteToTab = onPromoteToTab,
            onGoHome = onGoHome,
            onClose = onClose
        )

        AnimatedVisibility(visible = hasWebPage && miniState.findVisible) {
            MiniBrowserFindBar(
                query = miniState.findQuery,
                matchIndex = miniState.findMatchIndex,
                totalMatches = miniState.findTotalMatches,
                onQueryChange = onFindQueryChange,
                onPrevious = { onFindNext(false) },
                onNext = { onFindNext(true) },
                onClose = { onToggleFind(false) }
            )
        }

        MiniRunningTabsStrip(
            miniTabs = miniState.miniTabs,
            activeMiniTabId = miniState.activeMiniTabId,
            tabs = tabs,
            activeTabId = activeTabId,
            miniUrl = miniState.url,
            onSelectMiniTab = onSelectMiniTab,
            onNewMiniTab = onNewMiniTab,
            onCloseMiniTab = onCloseMiniTab,
            onSelectMainTab = onSelectMainTab,
            onNewMainTab = onNewMainTab,
            onLoadTabInMini = onLoadTabInMini,
            onPullActiveTabToMini = onPullActiveTabToMini,
            showMainTabsInitially = showMainTabsInitially
        )

        val liveImeBottomPx = WindowInsets.ime.getBottom(density)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.ime)
        ) {
            val maxViewportCapDp = if (constraints.hasBoundedHeight && maxHeight.value.isFinite()) {
                (maxHeight - 56.dp).coerceAtLeast(220.dp)
            } else {
                640.dp
            }
            val targetViewportHeight = if (constraints.hasBoundedHeight && maxHeight.value.isFinite()) {
                val measuredPx = with(density) { maxHeight.toPx() }
                resizeController.updateAvailableHeight(measuredPx)
                (maxHeight * resizeController.effectiveFraction).coerceIn(200.dp, maxViewportCapDp)
            } else {
                val baseHeight = if (renderAsPinnedDock) 620.dp else 720.dp
                (baseHeight * resizeController.effectiveFraction).coerceIn(200.dp, maxViewportCapDp)
            }
            val animatedHeight by animateDpAsState(
                targetValue = targetViewportHeight,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "mini_browser_height"
            )
            val displayViewportHeight = if (resizeController.isDragging || liveImeBottomPx > 0) {
                targetViewportHeight
            } else {
                animatedHeight
            }
            val dragAnchorHeightHolder = remember { floatArrayOf(displayViewportHeight.value) }
            if (!resizeController.isDragging) {
                dragAnchorHeightHolder[0] = displayViewportHeight.value
            }
            val geckoViewportHeight = resolveMiniViewportLayoutHeightDp(
                targetHeightDp = targetViewportHeight.value,
                displayHeightDp = displayViewportHeight.value,
                anchorHeightDp = dragAnchorHeightHolder[0],
                maxCapDp = maxViewportCapDp.value,
                isDragging = resizeController.isDragging
            ).dp

            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(thickness = OrbitBorders.Hairline, color = palette.hairline)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(displayViewportHeight)
                        .clipToBounds()
                ) {
                    if (hasWebPage) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(geckoViewportHeight)
                        ) {
                            viewport()
                        }
                    } else {
                        MiniBrowserStartWorkspace(
                            miniState = miniState,
                            tabs = tabs,
                            activeTabId = activeTabId,
                            speedDialItems = speedDialItems,
                            clipboardPreview = clipboardPreview,
                            onPasteAndGo = onPasteAndGo,
                            onToggleIncognito = onToggleIncognito,
                            onToggleDesktopMode = onToggleDesktopMode,
                            onPullActiveTab = onPullActiveTabToMini,
                            onLoadUrl = onLoadUrlInMini
                        )
                    }
                }

                MiniBrowserBottomDock(
                    heightMode = resolveNearestMiniHeightMode(resizeController.effectiveFraction),
                    canGoBack = hasWebPage,
                    canGoForward = hasWebPage && miniState.canGoForward,
                    canHome = hasWebPage,
                    canSwap = hasWebPage || activeMainHasWeb,
                    canPromote = hasWebPage,
                    onBack = onBack,
                    onForward = onForward,
                    onHome = onGoHome,
                    onToggleHeight = resizeController::togglePreset,
                    onSwap = onSwapWithMain,
                    onPromoteToTab = onPromoteToTab,
                    onMinimize = onMinimize
                )
            }
        }
    }

    if (renderAsPinnedDock) {
        Surface(
            shape = OrbitShapeTokens.SheetTop,
            color = palette.canvas,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(OrbitBorders.Hairline, accent.copy(alpha = 0.28f)),
            tonalElevation = OrbitElevations.None,
            shadowElevation = OrbitElevations.Popup,
            modifier = modifier
                .fillMaxWidth()
                .testTag("mini_browser_pinned_dock")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                resizeHandleContent()
                innerBody()
            }
        }
    } else {
        OrbitModalBottomSheet(
            onDismissRequest = onMinimize,
            scrollable = false,
            applyImePadding = false,
            horizontalPadding = 0.dp,
            bottomPadding = 0.dp,
            verticalSpacing = 8.dp,
            dragHandle = resizeHandleContent,
            modifier = modifier.testTag("mini_browser_sheet")
        ) {
            innerBody()
        }
    }
}

internal fun shouldMiniBackNavigateOrClosePopup(
    hasActivePopup: Boolean,
    hasWebPage: Boolean,
    canGoBack: Boolean
): Boolean = hasActivePopup || (hasWebPage && canGoBack)
