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
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmoothScrollBehaviorTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun continuousScrubbing_handlesJitterWithoutWipeoutAndReversesWithoutCooldown() {
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(
            initialTopBarPx = 96f,
            initialBottomBarPx = 104f,
            scope = scope
        )
        val container = OrbitGeckoContainer(composeRule.activity).apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { 300 }
        }

        val t0 = SystemClock.uptimeMillis()
        dispatchTouch(container, t0, t0, MotionEvent.ACTION_DOWN, 500f)
        dispatchTouch(container, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 470f) // Clear slop

        // Partial scrub halfway up
        dispatchTouch(container, t0, t0 + 32L, MotionEvent.ACTION_MOVE, 420f)
        val midProgress = coordinator.overlayProgress
        assertTrue("Expected partial scrub (got $midProgress)", midProgress in 0.1f..0.9f)

        // Small opposite-direction jitter (+3px) must not wipe accumulated progress
        dispatchTouch(container, t0, t0 + 48L, MotionEvent.ACTION_MOVE, 423f)
        assertTrue("Progress must stay close to midProgress after tiny jitter", coordinator.overlayProgress < 0.9f)

        // Finish hiding
        dispatchTouch(container, t0, t0 + 64L, MotionEvent.ACTION_MOVE, 300f)
        assertEquals(0f, coordinator.overlayProgress, 0.001f)
        assertFalse(coordinator.overlayBarsVisible)

        // Immediately reverse within 16ms (no 280ms cooldown!) -> smoothly scrubs back open
        dispatchTouch(container, t0, t0 + 80L, MotionEvent.ACTION_MOVE, 360f)
        assertTrue(
            "Expected immediate partial reveal without cooldown (got ${coordinator.overlayProgress})",
            coordinator.overlayProgress in 0.1f..0.95f
        )
        dispatchTouch(container, t0, t0 + 96L, MotionEvent.ACTION_MOVE, 460f)
        assertEquals(1f, coordinator.overlayProgress, 0.001f)
        assertTrue(coordinator.overlayBarsVisible)

        dispatchTouch(container, t0, t0 + 112L, MotionEvent.ACTION_UP, 460f)
        scope.cancel()
    }

    @Test
    fun continuousScrubbing_worksStartingFromScrollYZeroForInnerScrollers() {
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(
            initialTopBarPx = 96f,
            initialBottomBarPx = 104f,
            scope = scope
        )
        val container = OrbitGeckoContainer(composeRule.activity).apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { 0 }
        }

        val t0 = SystemClock.uptimeMillis()
        dispatchTouch(container, t0, t0, MotionEvent.ACTION_DOWN, 500f)
        dispatchTouch(container, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 465f)
        dispatchTouch(container, t0, t0 + 32L, MotionEvent.ACTION_MOVE, 330f)
        dispatchTouch(container, t0, t0 + 48L, MotionEvent.ACTION_UP, 330f)

        pumpFrames(frameClock)
        assertFalse("Bars must hide on downward scroll from y=0 / inner scroller", coordinator.overlayBarsVisible)
        assertEquals(0f, coordinator.overlayProgress, 0.001f)
        scope.cancel()
    }

    @Test
    fun interruptedAnimationAndFlingMath_settleCleanly() {
        assertFalse(
            OrbitScrollBarMath.resolveReleaseVisibility(
                currentProgress = 0.8f,
                netDyPx = -30f,
                velocityYPxPerSec = -1200f,
                scrollY = 200,
                topSafePx = 10f,
                flingVelocityThresholdPx = 500f
            )
        )
        assertTrue(
            OrbitScrollBarMath.resolveReleaseVisibility(
                currentProgress = 0.2f,
                netDyPx = 30f,
                velocityYPxPerSec = 1200f,
                scrollY = 200,
                topSafePx = 10f,
                flingVelocityThresholdPx = 500f
            )
        )

        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(96f, 104f, scope)

        coordinator.setOverlayBarsVisible(false)
        frameClock.sendFrame(1_000_000_000L)
        frameClock.sendFrame(1_060_000_000L)
        // Stop animation halfway
        coordinator.stopAnimations()
        assertTrue(coordinator.overlayProgress in 0.01f..0.99f)

        // Calling settleIfInterrupted must finish animating to target (0f) rather than leaving bars stuck halfway
        coordinator.settleIfInterrupted()
        pumpFrames(frameClock, startNs = 1_120_000_000L)
        assertEquals(0f, coordinator.overlayProgress, 0.001f)
        scope.cancel()
    }

    @Test
    fun pullRefreshBounceBack_handsTouchBackCleanlyToChild() {
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(96f, 104f, scope)
        val container = OrbitGeckoContainer(composeRule.activity).apply {
            pullRefreshEnabled = true
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { 0 }
        }
        val wSpec = android.view.View.MeasureSpec.makeMeasureSpec(480, android.view.View.MeasureSpec.EXACTLY)
        val hSpec = android.view.View.MeasureSpec.makeMeasureSpec(960, android.view.View.MeasureSpec.EXACTLY)
        container.measure(wSpec, hSpec)
        container.layout(0, 0, 480, 960)
        val childActions = mutableListOf<Int>()
        container.geckoView.setOnTouchListener { _, ev ->
            childActions.add(ev.actionMasked)
            true
        }
        var cancelled = 0
        container.pullRefreshCallbacks = object : PullRefreshCallbacks {
            override fun onPullProgress(fraction: Float) = Unit
            override fun onPullTriggered() = Unit
            override fun onPullCancelled() { cancelled++ }
        }

        val t0 = SystemClock.uptimeMillis()
        dispatchTouch(container, t0, t0, MotionEvent.ACTION_DOWN, 200f)
        dispatchTouch(container, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 300f) // Engages pull -> ACTION_CANCEL sent to child
        assertTrue(childActions.contains(MotionEvent.ACTION_CANCEL))

        // Reverse finger past pull origin (300f -> 260f): must cancel pull AND dispatch synthetic DOWN + MOVE to child!
        val beforeHandoffCount = childActions.size
        dispatchTouch(container, t0, t0 + 32L, MotionEvent.ACTION_MOVE, 260f)
        assertEquals(1, cancelled)
        val handedEvents = childActions.drop(beforeHandoffCount)
        assertTrue("Expected synthetic ACTION_DOWN after pull cancel", handedEvents.contains(MotionEvent.ACTION_DOWN))
        assertTrue("Expected ACTION_MOVE delivered after synthetic DOWN", handedEvents.contains(MotionEvent.ACTION_MOVE))

        // Subsequent drag up reaches child and scrubs bars smoothly
        val afterHandoffCount = childActions.size
        dispatchTouch(container, t0, t0 + 48L, MotionEvent.ACTION_MOVE, 140f)
        assertTrue(childActions.size > afterHandoffCount)
        assertTrue(coordinator.overlayProgress < 1f)

        dispatchTouch(container, t0, t0 + 64L, MotionEvent.ACTION_UP, 140f)
        pumpFrames(frameClock)
        assertEquals(0f, coordinator.overlayProgress, 0.001f)
        scope.cancel()
    }

    @Test
    fun browserWebStage_spaSameHostUrlUpdateDoesNotResetHiddenBars() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(appContext)
        val viewModel = BrowserViewModel(container.browserRepository, container.sandboxRepository)
        val pool = OrbitSessionPool(
            contentBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(requestUrl: String, documentHost: String?, category: WebResourceCategory) =
                    BlockDecision(shouldBlock = false)
                override fun cosmeticCssForHost(host: String?) = null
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
            BrowserTabModel(id = "spa-tab", title = "Feed", url = "https://example.com/feed", isLoading = false)
        )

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
                    showBars = null,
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
                    topChrome = {
                        Box(modifier = Modifier.fillMaxWidth().height(48.dp).testTag("spa_top_chrome")) {
                            Text("Top")
                        }
                    },
                    bottomChrome = {
                        Box(modifier = Modifier.fillMaxWidth().height(52.dp).testTag("spa_bottom_chrome")) {
                            Text("Bottom")
                        }
                    }
                )
            }
        }
        composeRule.waitForIdle()

        val geckoHost = findGeckoContainer(composeRule.activity.window.decorView as ViewGroup)
        assertNotNull(geckoHost)

        // User scrolls down to hide chrome bars via touch scrub
        composeRule.runOnUiThread {
            val t0 = SystemClock.uptimeMillis()
            dispatchTouch(geckoHost!!, t0, t0, MotionEvent.ACTION_DOWN, 600f)
            dispatchTouch(geckoHost, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 560f)
            dispatchTouch(geckoHost, t0, t0 + 32L, MotionEvent.ACTION_MOVE, 240f)
            dispatchTouch(geckoHost, t0, t0 + 48L, MotionEvent.ACTION_UP, 240f)
        }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        assertEquals(
            0f,
            composeRule.onNodeWithTag("browser_web_viewport_container").fetchSemanticsNode().boundsInRoot.top,
            2f
        )

        // Same-host SPA history.replaceState with isLoading == false must NOT pop bars open!
        composeRule.runOnUiThread {
            tabState = tabState.copy(url = "https://example.com/feed?page=2", isLoading = false)
        }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        assertEquals(
            "SPA URL change during idle scrolling must keep bars hidden",
            0f,
            composeRule.onNodeWithTag("browser_web_viewport_container").fetchSemanticsNode().boundsInRoot.top,
            2f
        )

        // Cross-host navigation reveals chrome bars again
        composeRule.runOnUiThread {
            tabState = tabState.copy(url = "https://news.ycombinator.com/", isLoading = true)
        }
        composeRule.mainClock.advanceTimeBy(250)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()

        assertTrue(
            "Navigating to a different host must reveal chrome bars",
            composeRule.onNodeWithTag("browser_web_viewport_container").fetchSemanticsNode().boundsInRoot.top > 10f
        )

        pool.destroyAll()
        viewModel.closeAllTabs()
    }

    @Test
    fun stationaryTouchCompensation_preservesLinearFingerMotionWhenViewportTranslates() {
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(96f, 104f, scope)
        val parent = android.widget.FrameLayout(composeRule.activity)
        val container = OrbitGeckoContainer(composeRule.activity).apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { 300 }
            translationY = 96f
        }
        parent.addView(container, ViewGroup.LayoutParams(480, 960))
        val wSpec = android.view.View.MeasureSpec.makeMeasureSpec(480, android.view.View.MeasureSpec.EXACTLY)
        val hSpec = android.view.View.MeasureSpec.makeMeasureSpec(960, android.view.View.MeasureSpec.EXACTLY)
        parent.measure(wSpec, hSpec)
        parent.layout(0, 0, 480, 960)

        val childDeliveredY = mutableListOf<Float>()
        container.geckoView.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
                childDeliveredY.add(ev.y)
            }
            true
        }

        val t0 = SystemClock.uptimeMillis()
        // Finger moves steadily up by -40px per frame while viewport translates up (-30px per frame).
        // Without compensation child would only see -10px per move; with compensation it sees full -40px per move.
        dispatchParentTouch(parent, t0, t0, MotionEvent.ACTION_DOWN, 596f)
        container.translationY = 66f
        dispatchParentTouch(parent, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 556f)
        container.translationY = 36f
        dispatchParentTouch(parent, t0, t0 + 32L, MotionEvent.ACTION_MOVE, 516f)
        container.translationY = 6f
        dispatchParentTouch(parent, t0, t0 + 48L, MotionEvent.ACTION_MOVE, 476f)
        dispatchParentTouch(parent, t0, t0 + 64L, MotionEvent.ACTION_UP, 476f)

        assertEquals(3, childDeliveredY.size)
        assertEquals(460f, childDeliveredY[0], 1f)
        assertEquals(420f, childDeliveredY[1], 1f)
        assertEquals(380f, childDeliveredY[2], 1f)
        scope.cancel()
    }

    @Test
    fun upwardFlingRevealAndHiddenBarsPullGuard_behaveLikeOpera() {
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(96f, 104f, scope)
        var simulatedScrollY = 1200
        val container = OrbitGeckoContainer(composeRule.activity).apply {
            pullRefreshEnabled = true
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { simulatedScrollY }
        }
        var pullTriggeredCount = 0
        var pullProgressCount = 0
        container.pullRefreshCallbacks = object : PullRefreshCallbacks {
            override fun onPullProgress(fraction: Float) { pullProgressCount++ }
            override fun onPullTriggered() { pullTriggeredCount++ }
            override fun onPullCancelled() = Unit
        }

        // Hide bars first via downward scroll
        coordinator.setOverlayBarsVisible(false)
        container.syncBarsHiddenState(true)
        pumpFrames(frameClock)
        assertFalse(coordinator.overlayBarsVisible)

        // Upward momentum fling after a real vertical user gesture must smoothly reveal bars
        val flingT0 = SystemClock.uptimeMillis()
        dispatchTouch(container, flingT0, flingT0, MotionEvent.ACTION_DOWN, 300f)
        dispatchTouch(container, flingT0, flingT0 + 250L, MotionEvent.ACTION_MOVE, 328f)
        dispatchTouch(container, flingT0, flingT0 + 300L, MotionEvent.ACTION_UP, 328f)
        pumpFrames(frameClock)
        simulatedScrollY = 1120
        container.onGeckoScrollChanged(1120)
        simulatedScrollY = 1040
        container.onGeckoScrollChanged(1040)
        pumpFrames(frameClock)
        assertTrue("Upward fling should reveal hidden chrome bars", coordinator.overlayBarsVisible)
        assertEquals(1f, coordinator.overlayProgress, 0.001f)

        // Now hide again on an inner scroller at scrollY == 0; pulling down reveals bars without pull-refresh hijack
        simulatedScrollY = 0
        coordinator.setOverlayBarsVisible(false)
        container.syncBarsHiddenState(true)
        pumpFrames(frameClock)
        val t0 = SystemClock.uptimeMillis()
        dispatchTouch(container, t0, t0, MotionEvent.ACTION_DOWN, 200f)
        dispatchTouch(container, t0, t0 + 16L, MotionEvent.ACTION_MOVE, 240f)
        dispatchTouch(container, t0, t0 + 32L, MotionEvent.ACTION_MOVE, 340f)
        dispatchTouch(container, t0, t0 + 48L, MotionEvent.ACTION_UP, 340f)
        pumpFrames(frameClock)

        assertEquals(0, pullProgressCount)
        assertEquals(0, pullTriggeredCount)
        assertTrue("Downward drag while bars hidden must reveal bars instead of pull-to-refresh", coordinator.overlayBarsVisible)
        scope.cancel()
    }

    @Test
    fun actionCancelAndSessionReset_preventFalseChromeBarToggles() {
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val coordinator = WebChromeScrollCoordinator(96f, 104f, scope)
        val container = OrbitGeckoContainer(composeRule.activity).apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
            currentScrollYProvider = { 4 }
        }

        // ACTION_CANCEL near page top while bars are hidden must NOT pop bars open
        coordinator.setOverlayBarsVisible(false)
        container.syncBarsHiddenState(true)
        pumpFrames(frameClock)
        val t0 = SystemClock.uptimeMillis()
        dispatchTouch(container, t0, t0, MotionEvent.ACTION_DOWN, 200f)
        dispatchTouch(container, t0, t0 + 16L, MotionEvent.ACTION_CANCEL, 260f)
        pumpFrames(frameClock)
        assertFalse("ACTION_CANCEL must not falsely reveal hidden bars", coordinator.overlayBarsVisible)

        // Superseded resetShown(animate = true) must end at 0f if immediately hidden again
        coordinator.resetShown(animate = true)
        frameClock.sendFrame(1_500_000_000L)
        coordinator.setOverlayBarsVisible(false)
        pumpFrames(frameClock, startNs = 1_560_000_000L)
        assertEquals(0f, coordinator.overlayProgress, 0.001f)
        assertFalse(coordinator.overlayBarsVisible)

        // Switching sessions clears stale fling accumulation in OrbitGeckoScrollController
        val controller = com.example.core.webengine.OrbitGeckoScrollController(composeRule.activity).apply {
            scrollToHideEnabled = true
            chromeScrollCoordinator = coordinator
        }
        controller.syncBarsHiddenState(false)
        coordinator.resetShown(animate = false)
        controller.resetForBoundSession(200)
        controller.onGeckoScrollChanged(240) // partial downward fling delta (+40)
        assertFalse("Partial delta must not hide bars yet", controller.barsCurrentlyHidden)
        controller.resetForBoundSession(240)
        controller.onGeckoScrollChanged(270) // only +30 after reset, below hide threshold
        assertFalse("Stale fling delta must not carry over across bound sessions", controller.barsCurrentlyHidden)
        scope.cancel()
    }

    private fun dispatchTouch(
        view: OrbitGeckoContainer,
        downTime: Long,
        eventTime: Long,
        action: Int,
        y: Float
    ) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, 120f, y, 0)
        view.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun dispatchParentTouch(
        parent: ViewGroup,
        downTime: Long,
        eventTime: Long,
        action: Int,
        y: Float
    ) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, 120f, y, 0)
        parent.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun pumpFrames(frameClock: BroadcastFrameClock, startNs: Long = 1_000_000_000L) {
        var t = startNs
        repeat(6) {
            frameClock.sendFrame(t)
            t += 60_000_000L
        }
    }

    private fun findGeckoContainer(root: ViewGroup): OrbitGeckoContainer? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is OrbitGeckoContainer) return child
            if (child is ViewGroup) {
                findGeckoContainer(child)?.let { return it }
            }
        }
        return null
    }
}
