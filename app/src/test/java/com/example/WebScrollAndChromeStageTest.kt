package com.example

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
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
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.OrbitGeckoContainer
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.WebEngineBackend
import com.example.core.webengine.WebEngineSession
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.ui.BrowserWebStage
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitPullRefreshMath
import com.example.feature.browser.webview.OrbitScrollBarMath
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun pullRefreshAndScrollBarMath_computeDampedFractionAndTransitionsAccurately() {
        assertEquals(0f, OrbitPullRefreshMath.computeDampedFraction(0f, 100f), 0.001f)
        assertEquals(0.5f, OrbitPullRefreshMath.computeDampedFraction(50f, 100f), 0.001f)
        assertFalse(OrbitPullRefreshMath.shouldTriggerRefresh(0.9f))
        assertTrue(OrbitPullRefreshMath.shouldTriggerRefresh(OrbitPullRefreshMath.computeDampedFraction(120f, 100f)))

        // Hide when scrolling down on scrollable page
        assertEquals(
            false,
            OrbitScrollBarMath.evaluateGestureTransition(
                accumDy = -80f,
                currentlyHidden = false,
                canScrollPage = true,
                scrollY = 200,
                hideThresholdPx = 56f,
                showThresholdPx = 40f,
                topSafePx = 10f
            )
        )
        // Show when scrolling up past threshold while hidden
        assertEquals(
            true,
            OrbitScrollBarMath.evaluateGestureTransition(
                accumDy = 55f,
                currentlyHidden = true,
                canScrollPage = true,
                scrollY = 200,
                hideThresholdPx = 56f,
                showThresholdPx = 40f,
                topSafePx = 10f
            )
        )
        // Reveal near page top
        assertEquals(
            true,
            OrbitScrollBarMath.evaluateGestureTransition(
                accumDy = 8f,
                currentlyHidden = true,
                canScrollPage = true,
                scrollY = 4,
                hideThresholdPx = 56f,
                showThresholdPx = 40f,
                topSafePx = 10f
            )
        )
        assertNull(
            OrbitScrollBarMath.evaluateGestureTransition(
                accumDy = -12f,
                currentlyHidden = false,
                canScrollPage = true,
                scrollY = 200,
                hideThresholdPx = 56f,
                showThresholdPx = 40f,
                topSafePx = 10f
            )
        )
    }

    @Test
    fun orbitGeckoContainer_pullRefreshEngagesPastSlopAndCancelsOnFocusLoss() {
        val context = composeRule.activity
        val container = OrbitGeckoContainer(context)
        val progressValues = mutableListOf<Float>()
        var cancelledCount = 0
        var triggeredCount = 0

        container.pullRefreshEnabled = true
        container.currentScrollYProvider = { 0 }
        container.pullRefreshCallbacks = object : PullRefreshCallbacks {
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
        container.dispatchTouchEvent(down)
        down.recycle()

        // Small jitter below 2.2x touchSlop must not activate pull-refresh
        val smallMove = MotionEvent.obtain(downTime, downTime + 16L, MotionEvent.ACTION_MOVE, 120f, 128f, 0)
        container.dispatchTouchEvent(smallMove)
        smallMove.recycle()
        assertTrue("Expected tiny drag not to start pull-refresh", progressValues.isEmpty())

        // Deliberate downward pull activates pull-refresh
        val engageMove = MotionEvent.obtain(downTime, downTime + 32L, MotionEvent.ACTION_MOVE, 120f, 210f, 0)
        container.dispatchTouchEvent(engageMove)
        engageMove.recycle()
        assertTrue(progressValues.isNotEmpty())

        val deeperMove = MotionEvent.obtain(downTime, downTime + 48L, MotionEvent.ACTION_MOVE, 120f, 340f, 0)
        container.dispatchTouchEvent(deeperMove)
        deeperMove.recycle()
        assertTrue(progressValues.last() > 0f)

        // Losing window focus mid-pull cancels cleanly instead of leaving overlay stuck
        container.onWindowFocusChanged(false)
        assertEquals(1, cancelledCount)
        assertEquals(0, triggeredCount)
    }

    @Test
    fun orbitGeckoContainer_scrollToHideIgnoresJitterAndRevealsAtPageTop() {
        val context = composeRule.activity
        val frameClock = androidx.compose.runtime.BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(
            initialTopBarPx = 48f,
            initialBottomBarPx = 52f,
            scope = scope
        )
        var simulatedScrollY = 240
        val container = OrbitGeckoContainer(context).apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { simulatedScrollY }
        }
        val transitions = mutableListOf<Boolean>()
        container.onScrollBarsVisibilityChanged = { visible -> transitions.add(visible) }

        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 120f, 500f, 0)
        container.dispatchTouchEvent(down)
        down.recycle()

        // Small jitter below touchSlop must not toggle chrome
        val jitter = MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, 120f, 496f, 0)
        container.dispatchTouchEvent(jitter)
        jitter.recycle()
        assertTrue(transitions.isEmpty())

        // Clear slop then drag up > 56dp to hide bars
        val slopMove = MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_MOVE, 120f, 460f, 0)
        container.dispatchTouchEvent(slopMove)
        slopMove.recycle()

        val hideDrag = MotionEvent.obtain(t0, t0 + 48L, MotionEvent.ACTION_MOVE, 120f, 220f, 0)
        container.dispatchTouchEvent(hideDrag)
        hideDrag.recycle()
        assertEquals(listOf(false), transitions)
        assertFalse(coordinator.overlayBarsVisible)
        assertFalse(coordinator.barsDockedInLayout)

        val up = MotionEvent.obtain(t0, t0 + 64L, MotionEvent.ACTION_UP, 120f, 220f, 0)
        container.dispatchTouchEvent(up)
        up.recycle()

        // Scrolling back near top reveals bars automatically and docks layout
        simulatedScrollY = 4
        container.onGeckoScrollChanged(4)
        var frameTimeNs = 1_000_000_000L
        repeat(5) {
            frameClock.sendFrame(frameTimeNs)
            frameTimeNs += 60_000_000L
        }
        assertEquals(listOf(false, true), transitions)
        assertTrue(coordinator.overlayBarsVisible)
        assertTrue(coordinator.barsDockedInLayout)

        scope.cancel()
    }

    @Test
    fun browserWebStage_hidingAndShowingBarsPreservesSessionAndContainerDimensions() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(appContext)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        val pool = OrbitSessionPool(
            contentBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(
                    requestUrl: String,
                    documentHost: String?,
                    category: WebResourceCategory
                ): BlockDecision = BlockDecision(shouldBlock = false)

                override fun cosmeticCssForHost(host: String?): String? = null
            },
            sessionFactory = { _, tab, _, _, _, _, _, _, _, _ ->
                object : WebEngineSession {
                    override val backend = WebEngineBackend.MOZILLA_GECKOVIEW
                    override val currentUrl = tab.url
                    override val currentTitle = tab.title
                    override fun loadUrl(url: String) = Unit
                    override fun reload() = Unit
                    override fun stopLoading() = Unit
                    override fun goBack() = Unit
                    override fun goForward() = Unit
                    override fun findAllAsync(query: String) = Unit
                    override fun findNext(forward: Boolean) = Unit
                    override fun clearMatches() = Unit
                    override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) = Unit
                    override fun clearHttpCache() = Unit
                    override fun pauseSession() = Unit
                    override fun resumeSession() = Unit
                    override fun saveSessionState(outState: Bundle): Boolean = false
                    override fun restoreSessionState(inState: Bundle): Boolean = false
                    override fun destroySession() = Unit
                }
            }
        )
        val tab = BrowserTabModel(
            id = "tab-scroll-stage",
            title = "Example",
            url = "https://example.com/article"
        )
        var showBarsState by mutableStateOf(true)
        var geckoHostView: ViewGroup? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val snackbarHostState = remember { SnackbarHostState() }
                BrowserWebStage(
                    context = composeRule.activity,
                    activeTab = tab,
                    preferences = BrowserPreferences(hideBarsOnScroll = true),
                    viewModel = viewModel,
                    sessionPool = pool,
                    chromeUiHandlers = EngineChromeUiHandlers(),
                    pullRefreshCallbacks = object : PullRefreshCallbacks {
                        override fun onPullProgress(fraction: Float) = Unit
                        override fun onPullTriggered() = Unit
                        override fun onPullCancelled() = Unit
                    },
                    canAllowHideBars = true,
                    showBars = showBarsState,
                    isFullscreenVideo = false,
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

        val initialSession = pool.getSessionIfPresent(tab.id)
        assertNotNull(initialSession)
        geckoHostView = findGeckoContainerInActivity(composeRule.activity.window.decorView as ViewGroup)
        assertNotNull(geckoHostView)
        val initialWidth = geckoHostView!!.width
        val initialHeight = geckoHostView.height
        assertTrue("Expected positive container width, got $initialWidth", initialWidth > 0)
        assertTrue("Expected positive container height, got $initialHeight", initialHeight > 0)

        val initialViewportTop = composeRule.onNodeWithTag("browser_web_viewport_container")
            .fetchSemanticsNode().boundsInRoot.top
        val initialTopChromeTop = composeRule.onNodeWithTag("stage_top_chrome")
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue("Viewport should start below top chrome (got $initialViewportTop)", initialViewportTop > 10f)

        // Hide chrome bars -> GeckoView size stays constant (no SurfaceView resize) while viewport slides up smoothly
        composeRule.runOnUiThread { showBarsState = false }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        assertSame(initialSession, pool.getSessionIfPresent(tab.id))
        assertEquals(initialWidth, geckoHostView.width)
        assertEquals(
            "Viewport container must NOT resize mid-scroll when hiding chrome bars",
            initialHeight,
            geckoHostView.height
        )
        val hiddenViewportTop = composeRule.onNodeWithTag("browser_web_viewport_container")
            .fetchSemanticsNode().boundsInRoot.top
        val hiddenTopChromeBounds = composeRule.onNodeWithTag("stage_top_chrome")
            .fetchSemanticsNode().boundsInRoot
        assertEquals(0f, hiddenViewportTop, 2f)
        assertTrue(
            "Top chrome should slide offscreen when hidden (got $hiddenTopChromeBounds)",
            hiddenTopChromeBounds.bottom <= 1f || hiddenTopChromeBounds.top < initialTopChromeTop
        )

        // Reveal chrome bars again -> Container translates cleanly back below top chrome without resizing
        composeRule.runOnUiThread { showBarsState = true }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("stage_top_chrome").assertIsDisplayed()

        assertSame(initialSession, pool.getSessionIfPresent(tab.id))
        assertEquals(initialWidth, geckoHostView.width)
        assertEquals(initialHeight, geckoHostView.height)
        val restoredViewportTop = composeRule.onNodeWithTag("browser_web_viewport_container")
            .fetchSemanticsNode().boundsInRoot.top
        assertEquals(initialViewportTop, restoredViewportTop, 2f)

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

    @Test
    fun orbitGeckoContainer_ignoresAnchorJumpAndBfcacheRestoreButKeepsRealUserFling() {
        val context = composeRule.activity
        val frameClock = androidx.compose.runtime.BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(
            initialTopBarPx = 48f,
            initialBottomBarPx = 52f,
            scope = scope
        )
        var simulatedScrollY = 0
        val transitions = mutableListOf<Boolean>()
        val container = OrbitGeckoContainer(context).apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { simulatedScrollY }
            onScrollBarsVisibilityChanged = { visible -> transitions.add(visible) }
        }

        // 1. Programmatic / anchor jump with no vertical user gesture must NOT hide bars
        simulatedScrollY = 2000
        container.onGeckoScrollChanged(2000)
        assertFalse(container.isBarsCurrentlyHidden)
        assertTrue(transitions.isEmpty())

        // 2. Back (BFCache) scroll restore after onNavigationReset must NOT hide bars
        simulatedScrollY = 0
        container.onNavigationReset(0)
        simulatedScrollY = 1200
        container.onGeckoScrollChanged(1200)
        assertFalse(container.isBarsCurrentlyHidden)
        assertTrue(transitions.isEmpty())

        // 3. Discontinuous jump right after a real vertical lift must NOT trigger fake fling hide
        simulatedScrollY = 200
        container.onNavigationReset(200)
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 120f, 500f, 0)
        val slopMove = MotionEvent.obtain(t0, t0 + 250L, MotionEvent.ACTION_MOVE, 120f, 480f, 0)
        val up = MotionEvent.obtain(t0, t0 + 300L, MotionEvent.ACTION_UP, 120f, 480f, 0)
        container.dispatchTouchEvent(down)
        container.dispatchTouchEvent(slopMove)
        container.dispatchTouchEvent(up)
        down.recycle(); slopMove.recycle(); up.recycle()
        assertFalse(container.isBarsCurrentlyHidden)

        simulatedScrollY = 2200
        container.onGeckoScrollChanged(2200)
        assertFalse(container.isBarsCurrentlyHidden)

        // 4. Genuine incremental momentum fling frames after a vertical swipe DO hide bars
        simulatedScrollY = 200
        container.onNavigationReset(200)
        val t1 = SystemClock.uptimeMillis()
        val down2 = MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 120f, 500f, 0)
        val slopMove2 = MotionEvent.obtain(t1, t1 + 250L, MotionEvent.ACTION_MOVE, 120f, 480f, 0)
        val up2 = MotionEvent.obtain(t1, t1 + 300L, MotionEvent.ACTION_UP, 120f, 480f, 0)
        container.dispatchTouchEvent(down2)
        container.dispatchTouchEvent(slopMove2)
        container.dispatchTouchEvent(up2)
        down2.recycle(); slopMove2.recycle(); up2.recycle()
        assertFalse(container.isBarsCurrentlyHidden)

        simulatedScrollY = 260
        container.onGeckoScrollChanged(260)
        simulatedScrollY = 330
        container.onGeckoScrollChanged(330)
        assertTrue(container.isBarsCurrentlyHidden)
        assertEquals(listOf(false), transitions)

        scope.cancel()
    }

    @Test
    fun browserWebStage_sameBaseUrlFragmentAndLoadingToggleDoNotResetHiddenBars() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(appContext)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        val pool = OrbitSessionPool(
            contentBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(
                    requestUrl: String,
                    documentHost: String?,
                    category: WebResourceCategory
                ): BlockDecision = BlockDecision(shouldBlock = false)

                override fun cosmeticCssForHost(host: String?): String? = null
            },
            sessionFactory = { _, tab, _, _, _, _, _, _, _, _ ->
                object : WebEngineSession {
                    override val backend = WebEngineBackend.MOZILLA_GECKOVIEW
                    override val currentUrl = tab.url
                    override val currentTitle = tab.title
                    override fun loadUrl(url: String) = Unit
                    override fun reload() = Unit
                    override fun stopLoading() = Unit
                    override fun goBack() = Unit
                    override fun goForward() = Unit
                    override fun findAllAsync(query: String) = Unit
                    override fun findNext(forward: Boolean) = Unit
                    override fun clearMatches() = Unit
                    override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) = Unit
                    override fun clearHttpCache() = Unit
                    override fun pauseSession() = Unit
                    override fun resumeSession() = Unit
                    override fun saveSessionState(outState: Bundle): Boolean = false
                    override fun restoreSessionState(inState: Bundle): Boolean = false
                    override fun destroySession() = Unit
                }
            }
        )
        var tabState by mutableStateOf(
            BrowserTabModel(
                id = "tab-frag-guard",
                title = "Article",
                url = "https://example.com/post",
                isLoading = false
            )
        )
        var showBarsState by mutableStateOf(true)
        val visibilityEvents = mutableListOf<Boolean>()

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val snackbarHostState = remember { SnackbarHostState() }
                BrowserWebStage(
                    context = composeRule.activity,
                    activeTab = tabState,
                    preferences = BrowserPreferences(hideBarsOnScroll = true),
                    viewModel = viewModel,
                    sessionPool = pool,
                    chromeUiHandlers = EngineChromeUiHandlers(),
                    pullRefreshCallbacks = object : PullRefreshCallbacks {
                        override fun onPullProgress(fraction: Float) = Unit
                        override fun onPullTriggered() = Unit
                        override fun onPullCancelled() = Unit
                    },
                    canAllowHideBars = true,
                    showBars = showBarsState,
                    isFullscreenVideo = false,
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
                    onScrollBarsVisibilityChanged = { visibilityEvents.add(it) },
                    topChrome = {
                        Box(Modifier.fillMaxWidth().height(48.dp).testTag("frag_top_chrome"))
                    },
                    bottomChrome = {
                        Box(Modifier.fillMaxWidth().height(52.dp).testTag("frag_bottom_chrome"))
                    }
                )
            }
        }

        composeRule.waitForIdle()
        // Hide bars as user scrolled down
        composeRule.runOnUiThread { showBarsState = false }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()
        visibilityEvents.clear()

        // Same baseUrl + #fragment and isLoading flicker must NOT reset bars
        composeRule.runOnUiThread {
            tabState = tabState.copy(url = "https://example.com/post#comments", isLoading = true)
        }
        composeRule.mainClock.advanceTimeBy(150)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()
        assertTrue("Fragment/loading toggle must not force-show hidden bars", visibilityEvents.isEmpty())
        assertEquals(
            0f,
            composeRule.onNodeWithTag("browser_web_viewport_container").fetchSemanticsNode().boundsInRoot.top,
            2f
        )

        // Real new document URL snaps bars cleanly shown
        composeRule.runOnUiThread {
            tabState = tabState.copy(url = "https://example.com/next-post", isLoading = true)
        }
        composeRule.mainClock.advanceTimeBy(50)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()
        assertEquals(listOf(true), visibilityEvents)

        pool.destroyAll()
        viewModel.closeAllTabs()
    }

    private fun findGeckoContainerInActivity(root: ViewGroup): OrbitGeckoContainer? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is OrbitGeckoContainer) return child
            if (child is ViewGroup) {
                findGeckoContainerInActivity(child)?.let { return it }
            }
        }
        return null
    }
}
