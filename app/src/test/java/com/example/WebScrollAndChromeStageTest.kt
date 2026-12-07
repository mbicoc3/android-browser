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
    fun orbitPullRefreshWebView_docksWhenBarsShown_expandsOnHide_andCompensatesScroll() {
        val context = composeRule.activity
        val frameClock = androidx.compose.runtime.BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(
            initialTopBarPx = 48f,
            initialBottomBarPx = 52f,
            scope = scope
        )
        val compensatedScrollDeltas = mutableListOf<Int>()
        val webView = object : OrbitPullRefreshWebView(context) {
            override fun canScrollVertically(direction: Int): Boolean =
                if (direction > 0) true else super.canScrollVertically(direction)

            override fun computeVerticalScrollRange(): Int = 2400

            override fun scrollBy(x: Int, y: Int) {
                compensatedScrollDeltas.add(y)
                super.scrollBy(x, y)
            }

            fun triggerSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                onSizeChanged(w, h, oldw, oldh)
            }
        }.apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
        }

        assertTrue(coordinator.barsDockedInLayout)
        assertTrue(coordinator.overlayBarsVisible)

        // Downward scroll (> 56dp drag up) hides bars and immediately undocks layout behind sliding bars
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 120f, 500f, 0)
        webView.onTouchEvent(down)
        down.recycle()

        val moveSlop = MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, 120f, 470f, 0)
        webView.onTouchEvent(moveSlop)
        moveSlop.recycle()

        val hideDrag = MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_MOVE, 120f, 220f, 0)
        webView.onTouchEvent(hideDrag)
        hideDrag.recycle()

        val up = MotionEvent.obtain(t0, t0 + 48L, MotionEvent.ACTION_UP, 120f, 220f, 0)
        webView.onTouchEvent(up)
        up.recycle()

        assertFalse(coordinator.overlayBarsVisible)
        assertFalse(coordinator.barsDockedInLayout)

        // Mid-page (scrollY = 400): upward scroll (> 40dp drag down) reveals overlay bars and docks after slide-in
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(400))
        composeRule.mainClock.advanceTimeBy(400)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        webView.scrollTo(0, 400)
        val t1 = SystemClock.uptimeMillis()
        val midDown = MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 120f, 300f, 0)
        webView.onTouchEvent(midDown)
        midDown.recycle()

        val midSlop = MotionEvent.obtain(t1, t1 + 16L, MotionEvent.ACTION_MOVE, 120f, 325f, 0)
        webView.onTouchEvent(midSlop)
        midSlop.recycle()

        val midRevealDrag = MotionEvent.obtain(t1, t1 + 32L, MotionEvent.ACTION_MOVE, 120f, 460f, 0)
        webView.onTouchEvent(midRevealDrag)
        midRevealDrag.recycle()

        assertTrue("Reveal must dock WebView immediately without waiting 150ms", coordinator.barsDockedInLayout)

        // Pump frame clock across the 150ms reveal animation
        var frameTimeNs = 1_000_000_000L
        repeat(5) {
            frameClock.sendFrame(frameTimeNs)
            frameTimeNs += 60_000_000L
        }
        assertTrue("Mid-page upward scroll should reveal overlay bars", coordinator.overlayBarsVisible)
        assertEquals(1f, coordinator.overlayProgress, 0.01f)
        assertTrue("Settled reveal must dock WebView bounds between bars", coordinator.barsDockedInLayout)

        // Verify top-inset scroll compensation triggers for hide (-100) and dock (+100), not bottom-only IME resizes
        webView.updateDockedTopInsetPx(100)
        webView.triggerSizeChanged(400, 700, 0, 0)
        webView.scrollTo(0, 400)
        webView.updateDockedTopInsetPx(0)
        webView.triggerSizeChanged(400, 860, 400, 700)
        webView.updateDockedTopInsetPx(100)
        webView.triggerSizeChanged(400, 700, 400, 860)
        webView.triggerSizeChanged(400, 500, 400, 700) // IME shrink with unchanged top inset
        assertEquals(listOf(-100, 100), compensatedScrollDeltas)

        // Verify bottom-chrome inset & clamping near/at page bottom (scrollRange = 2400)
        compensatedScrollDeltas.clear()
        webView.updateDockedInsetsPx(nextTopPx = 100, nextBottomPx = 60)
        webView.scrollTo(0, 1660) // oldMax = 1700, newMax on expand = 1540
        webView.updateDockedInsetsPx(nextTopPx = 0, nextBottomPx = 0)
        webView.triggerSizeChanged(400, 860, 400, 700) // 1660 - 100 = 1560 -> clamped to 1540 => delta -120
        webView.updateDockedInsetsPx(nextTopPx = 100, nextBottomPx = 60)
        webView.triggerSizeChanged(400, 700, 400, 860) // at bottom 1540 -> keeps footer above bottom bar => delta +160
        assertEquals(listOf(-120, 160), compensatedScrollDeltas)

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

        val topChromeBounds = composeRule.onNodeWithTag("stage_top_chrome").fetchSemanticsNode().boundsInRoot
        val bottomChromeBounds = composeRule.onNodeWithTag("stage_bottom_chrome").fetchSemanticsNode().boundsInRoot
        val initialWebView = pool.getIfPresent(tab.id)
        assertNotNull(initialWebView)
        val webHostContainer = initialWebView!!.parent as android.view.ViewGroup
        val initialWidth = webHostContainer.width
        val initialHeight = webHostContainer.height
        val containerLoc = IntArray(2)
        val topLoc = FloatArray(2)
        webHostContainer.getLocationInWindow(containerLoc)
        val webTop = containerLoc[1]
        val webBottom = webTop + initialHeight
        topLoc[0] = topChromeBounds.bottom
        topLoc[1] = bottomChromeBounds.top
        assertTrue("Expected positive container width, got $initialWidth", initialWidth > 0)
        assertTrue("Expected positive container height, got $initialHeight", initialHeight > 0)
        assertTrue(
            "WebView top ($webTop) must start at or below topChrome bottom (${topChromeBounds.bottom})",
            webTop >= topChromeBounds.bottom.toInt() - 1
        )
        assertTrue(
            "WebView bottom ($webBottom) must end at or above bottomChrome top (${bottomChromeBounds.top})",
            webBottom <= bottomChromeBounds.top.toInt() + 1
        )

        // Hide chrome bars -> WebView expands cleanly to full unobstructed viewport height
        composeRule.runOnUiThread { showBarsState = false }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        val afterHideWebView = pool.getIfPresent(tab.id)
        assertSame(initialWebView, afterHideWebView)
        assertEquals(initialWidth, webHostContainer.width)
        assertTrue(
            "WebView should expand when chrome bars hide (was $initialHeight, now ${webHostContainer.height})",
            webHostContainer.height > initialHeight
        )

        // Reveal chrome bars again -> WebView docks cleanly back between top and bottom bars without overlap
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
