package com.example

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.di.AppContainer
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.ui.BrowserWebStage
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitPullRefreshWebView
import com.example.feature.browser.webview.OrbitWebViewPool
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator
import com.example.feature.browser.webview.WebChromeUiHandlers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WebScrollAndChromeStageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class TestablePullRefreshWebView(context: Context) : OrbitPullRefreshWebView(context) {
        var fakeCanScrollDown = false

        override fun canScrollVertically(direction: Int): Boolean {
            if (direction > 0 && fakeCanScrollDown) return true
            return super.canScrollVertically(direction)
        }

        fun triggerOverScrollBy(
            deltaX: Int,
            deltaY: Int,
            scrollX: Int,
            scrollY: Int,
            scrollRangeX: Int,
            scrollRangeY: Int,
            maxOverScrollX: Int,
            maxOverScrollY: Int,
            isTouchEvent: Boolean
        ): Boolean = overScrollBy(
            deltaX,
            deltaY,
            scrollX,
            scrollY,
            scrollRangeX,
            scrollRangeY,
            maxOverScrollX,
            maxOverScrollY,
            isTouchEvent
        )
    }

    @Test
    fun orbitPullRefreshWebView_pullIgnoresSmallJitter_engagesPast18dpAndResetsOnFocusLoss() {
        val context = composeRule.activity
        val webView = TestablePullRefreshWebView(context)
        assertEquals(View.SCROLLBARS_INSIDE_OVERLAY, webView.scrollBarStyle)

        val progressValues = mutableListOf<Float>()
        var cancelledCount = 0
        var triggeredCount = 0
        webView.pullRefreshEnabled = true
        webView.pullRefreshCallbacks = object : PullRefreshCallbacks {
            override fun onPullProgress(fraction: Float) {
                progressValues.add(fraction)
            }

            override fun onPullTriggered() {
                triggeredCount++
            }

            override fun onPullCancelled() {
                cancelledCount++
            }
        }

        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 120f, 120f, 0)
        webView.onTouchEvent(down)
        down.recycle()

        // Small downward motion (< 18dp overscroll) must not hijack scroll
        val move1 = MotionEvent.obtain(downTime, downTime + 16L, MotionEvent.ACTION_MOVE, 120f, 160f, 0)
        webView.onTouchEvent(move1)
        move1.recycle()

        webView.triggerOverScrollBy(
            deltaX = 0,
            deltaY = -8,
            scrollX = 0,
            scrollY = 0,
            scrollRangeX = 0,
            scrollRangeY = 600,
            maxOverScrollX = 0,
            maxOverScrollY = 80,
            isTouchEvent = true
        )
        assertTrue("Expected small 8dp overscroll not to activate pull-refresh", progressValues.isEmpty())

        // Deliberate pull (> 18dp overscroll) engages pull-to-refresh without stretching EdgeEffect
        val overScrolled = webView.triggerOverScrollBy(
            deltaX = 0,
            deltaY = -28,
            scrollX = 0,
            scrollY = 0,
            scrollRangeX = 0,
            scrollRangeY = 600,
            maxOverScrollX = 0,
            maxOverScrollY = 80,
            isTouchEvent = true
        )
        assertFalse(overScrolled)
        assertTrue(progressValues.isNotEmpty())

        val move2 = MotionEvent.obtain(downTime, downTime + 32L, MotionEvent.ACTION_MOVE, 120f, 260f, 0)
        webView.onTouchEvent(move2)
        move2.recycle()
        assertTrue(progressValues.last() > 0f)

        // Losing window focus mid-pull must cancel & reset state instead of leaving overlay stuck
        webView.onWindowFocusChanged(false)
        assertEquals(1, cancelledCount)
        assertEquals(0, triggeredCount)
    }

    @Test
    fun orbitPullRefreshWebView_collapsesHeader1to1AtTopAndKeepsHeaderSpacerZeroMidPage() {
        val context = composeRule.activity
        val frameClock = androidx.compose.runtime.BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(
            initialTopBarPx = 48f,
            initialBottomBarPx = 52f,
            scope = scope
        )
        val webView = TestablePullRefreshWebView(context).apply {
            fakeCanScrollDown = true
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
        }

        // At scrollY == 0, dragging UP collapses headerSpacerPx 1:1 with finger
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 120f, 500f, 0)
        webView.onTouchEvent(down)
        down.recycle()

        val movePastSlop = MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, 120f, 476f, 0)
        webView.onTouchEvent(movePastSlop)
        movePastSlop.recycle()
        assertEquals(24f, coordinator.headerSpacerPx, 0.5f)
        assertTrue(coordinator.overlayProgress in 0.45f..0.55f)

        // Completing the 48dp drag sets headerSpacerPx == 0f and hands off seamlessly
        val moveCollapseFinish = MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_MOVE, 120f, 440f, 0)
        webView.onTouchEvent(moveCollapseFinish)
        moveCollapseFinish.recycle()
        assertEquals(0f, coordinator.headerSpacerPx, 0.01f)
        assertFalse(coordinator.overlayBarsVisible)

        val up = MotionEvent.obtain(t0, t0 + 48L, MotionEvent.ACTION_UP, 120f, 440f, 0)
        webView.onTouchEvent(up)
        up.recycle()

        // Mid-page (scrollY = 400): scrolling UP reveals overlay bars while headerSpacerPx STAYS 0f!
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(400))
        composeRule.mainClock.advanceTimeBy(400)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        webView.scrollTo(0, 400)
        val t1 = SystemClock.uptimeMillis()
        val midDown = MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 120f, 300f, 0)
        webView.onTouchEvent(midDown)
        midDown.recycle()

        val midSlop = MotionEvent.obtain(t1, t1 + 16L, MotionEvent.ACTION_MOVE, 120f, 320f, 0)
        webView.onTouchEvent(midSlop)
        midSlop.recycle()

        val midRevealDrag = MotionEvent.obtain(t1, t1 + 32L, MotionEvent.ACTION_MOVE, 120f, 390f, 0)
        webView.onTouchEvent(midRevealDrag)
        midRevealDrag.recycle()

        // Pump frame clock across the 180ms reveal animation
        var frameTimeNs = 1_000_000_000L
        repeat(4) {
            frameClock.sendFrame(frameTimeNs)
            frameTimeNs += 100_000_000L
        }
        assertTrue("Mid-page upward scroll should reveal overlay bars", coordinator.overlayBarsVisible)
        assertEquals(1f, coordinator.overlayProgress, 0.01f)
        assertEquals(
            "WebView headerSpacerPx must stay 0f mid-page so scrolling up never jumps the page",
            0f,
            coordinator.headerSpacerPx,
            0.01f
        )

        // Continuing the same mid-page scroll-up to scrollY == 0 must NOT flicker overlayProgress
        // and must NOT accidentally trigger pull-to-refresh
        var pullTriggeredOrProgressed = false
        webView.pullRefreshEnabled = true
        webView.pullRefreshCallbacks = object : PullRefreshCallbacks {
            override fun onPullProgress(fraction: Float) { pullTriggeredOrProgressed = true }
            override fun onPullTriggered() { pullTriggeredOrProgressed = true }
            override fun onPullCancelled() = Unit
        }
        webView.scrollTo(0, 0)
        webView.triggerOverScrollBy(0, -10, 0, 0, 0, 600, 0, 80, isTouchEvent = true)
        val atTopReveal1 = MotionEvent.obtain(t1, t1 + 48L, MotionEvent.ACTION_MOVE, 120f, 410f, 0)
        webView.onTouchEvent(atTopReveal1)
        atTopReveal1.recycle()
        assertEquals(20f, coordinator.headerSpacerPx, 0.5f)
        assertEquals(1f, coordinator.overlayProgress, 0.01f)

        val atTopRevealFull = MotionEvent.obtain(t1, t1 + 64L, MotionEvent.ACTION_MOVE, 120f, 460f, 0)
        webView.onTouchEvent(atTopRevealFull)
        atTopRevealFull.recycle()
        assertEquals(48f, coordinator.headerSpacerPx, 0.01f)
        assertFalse("Continuous scroll-up from mid-page must never engage pull-to-refresh", pullTriggeredOrProgressed)

        scope.cancel()
    }

    @Test
    fun orbitPullRefreshWebView_scrollToHideIgnoresJitterAndRevealsAtPageTop() {
        val context = composeRule.activity
        val webView = TestablePullRefreshWebView(context)
        webView.scrollToHideEnabled = true
        webView.scrollTo(0, 240)

        val transitions = mutableListOf<Boolean>()
        webView.onScrollBarsVisibilityChanged = { visible -> transitions.add(visible) }

        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 120f, 500f, 0)
        webView.onTouchEvent(down)
        down.recycle()

        // Small jitter below touchSlop must not toggle chrome
        val jitter = MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, 120f, 496f, 0)
        webView.onTouchEvent(jitter)
        jitter.recycle()
        assertTrue(transitions.isEmpty())

        // Clear slop then drag up > 56dp to hide bars
        val slopMove = MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_MOVE, 120f, 460f, 0)
        webView.onTouchEvent(slopMove)
        slopMove.recycle()

        val hideDrag = MotionEvent.obtain(t0, t0 + 48L, MotionEvent.ACTION_MOVE, 120f, 220f, 0)
        webView.onTouchEvent(hideDrag)
        hideDrag.recycle()
        assertEquals(listOf(false), transitions)

        val up = MotionEvent.obtain(t0, t0 + 64L, MotionEvent.ACTION_UP, 120f, 220f, 0)
        webView.onTouchEvent(up)
        up.recycle()

        // Momentum reaching top reveals bars automatically
        webView.scrollTo(0, 4)
        assertEquals(listOf(false, true), transitions)
    }

    @Test
    fun browserWebStage_hidingAndShowingBarsPreservesWebViewDimensionsAndInstance() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(appContext)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        val pool = OrbitWebViewPool(
            contentBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(
                    requestUrl: String,
                    documentHost: String?,
                    category: WebResourceCategory
                ): BlockDecision = BlockDecision(shouldBlock = false)

                override fun cosmeticCssForHost(host: String?): String? = null
            }
        )
        val tab = BrowserTabModel(
            id = "tab-scroll-stage",
            title = "Example",
            url = "https://example.com/article"
        )
        var showBarsState by mutableStateOf(true)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val snackbarHostState = remember { SnackbarHostState() }
                BrowserWebStage(
                    context = composeRule.activity,
                    activeTab = tab,
                    preferences = BrowserPreferences(hideBarsOnScroll = true),
                    viewModel = viewModel,
                    webViewPool = pool,
                    webChromeUiHandlers = WebChromeUiHandlers(),
                    pullRefreshCallbacks = object : PullRefreshCallbacks {
                        override fun onPullProgress(fraction: Float) = Unit
                        override fun onPullTriggered() = Unit
                        override fun onPullCancelled() = Unit
                    },
                    canAllowHideBars = true,
                    showBars = showBarsState,
                    isImeVisible = false,
                    imeBottomPx = 0,
                    isOmniboxFocused = false,
                    isQuickPanelOpen = false,
                    findInPageVisible = false,
                    pullRefreshFraction = 0f,
                    isPullRefreshing = false,
                    snackbarHostState = snackbarHostState,
                    onContextMenuRequested = {},
                    onDownloadRequested = { _, _, _ -> },
                    onScrollBarsVisibilityChanged = {},
                    topChrome = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("stage_top_chrome")
                        ) {
                            Text("Omnibox")
                        }
                    },
                    bottomChrome = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("stage_bottom_chrome")
                        ) {
                            Text("Bottom")
                        }
                    }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(100)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stage_top_chrome").assertIsDisplayed()
        composeRule.onNodeWithTag("stage_bottom_chrome").assertIsDisplayed()

        val initialWebView = pool.getIfPresent(tab.id)
        assertNotNull(initialWebView)
        val webHostContainer = initialWebView!!.parent as android.view.ViewGroup
        val initialWidth = webHostContainer.width
        val initialHeight = webHostContainer.height
        assertTrue("Expected positive container width, got $initialWidth", initialWidth > 0)
        assertTrue("Expected positive container height, got $initialHeight", initialHeight > 0)

        // Hide chrome bars via GPU translation
        composeRule.runOnUiThread { showBarsState = false }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        val afterHideWebView = pool.getIfPresent(tab.id)
        assertSame(initialWebView, afterHideWebView)
        assertEquals(initialWidth, webHostContainer.width)
        assertEquals(initialHeight, webHostContainer.height)

        // Reveal chrome bars again without resizing AndroidView container
        composeRule.runOnUiThread { showBarsState = true }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        val afterShowWebView = pool.getIfPresent(tab.id)
        assertSame(initialWebView, afterShowWebView)
        assertEquals(initialWidth, webHostContainer.width)
        assertEquals(initialHeight, webHostContainer.height)

        pool.destroyAll()
        viewModel.closeAllTabs()
    }

    @Test
    fun browserPageProgressBar_monotonicMathAndZeroHeightJumpInOmnibox() {
        val (freshStart, freshTarget) = com.example.feature.browser.ui.BrowserPageProgressMath.computeActiveTarget(
            rawProgress = 12,
            currentDisplayed = 0f,
            barVisible = false
        )
        assertTrue(freshStart)
        assertEquals(0.12f, freshTarget, 0.001f)

        val (midJump, monotonicTarget) = com.example.feature.browser.ui.BrowserPageProgressMath.computeActiveTarget(
            rawProgress = 42,
            currentDisplayed = 0.65f,
            barVisible = true
        )
        assertFalse(midJump)
        assertEquals(0.65f, monotonicTarget, 0.001f)

        var tabState by mutableStateOf(
            BrowserTabModel(
                id = "tab-loader-test",
                title = "Example",
                url = "https://example.com",
                isLoading = false,
                progress = 0
            )
        )
        var measuredToolbarHeight = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
                com.example.feature.browser.ui.BrowserOmniboxBar(
                    activeTab = tabState,
                    omniboxText = tabState.url,
                    isOmniboxFocused = false,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = com.example.core.common.SearchEngine.DUCKDUCKGO,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    focusRequester = focusRequester,
                    onTextChange = {},
                    onFocusChange = {},
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onReloadOrStop = {},
                    multiPurposeCallbacks = com.example.feature.browser.ui.OmniboxMultiPurposeCallbacks(
                        onPasteAndGo = {},
                        onCopyCurrentUrl = {},
                        onDownloadCurrentUrl = {},
                        onShareCurrentUrl = {},
                        onInspectSiteData = {},
                        onFindInPage = {},
                        onToggleDesktopMode = {},
                        onPinToHome = {},
                        onOpenInPrivateTab = {},
                        onSearchWithEngine = { _, _ -> },
                        onLocalMatchClick = {},
                        onSuggestionClick = {},
                        onFillOmniboxText = {},
                        onCopyText = {},
                        onExecuteSlashCommand = {}
                    ),
                    pageMenuCallbacks = com.example.feature.browser.ui.BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {}
                    ),
                    applyStatusBarPadding = false,
                    modifier = Modifier.onSizeChanged { measuredToolbarHeight = it.height }
                )
            }
        }

        composeRule.waitForIdle()
        val idleHeight = measuredToolbarHeight
        assertTrue("Toolbar should have positive height", idleHeight > 0)

        // Start loading at 40%
        composeRule.runOnUiThread {
            tabState = tabState.copy(isLoading = true, progress = 40)
        }
        composeRule.mainClock.advanceTimeBy(260)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("browser_page_progress_bar").assertIsDisplayed()
        assertEquals(
            "Page loader must overlay without shifting toolbar height (0px jump)",
            idleHeight,
            measuredToolbarHeight
        )

        // Complete loading and let 100% sweep + fadeout finish
        composeRule.runOnUiThread {
            tabState = tabState.copy(isLoading = false, progress = 100)
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(400)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        assertEquals(
            "Toolbar height must remain identical after load completion fadeout",
            idleHeight,
            measuredToolbarHeight
        )
        composeRule.onNodeWithTag("browser_page_progress_bar").assertDoesNotExist()
    }
}
