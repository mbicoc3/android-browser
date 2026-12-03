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
import com.example.feature.browser.webview.WebChromeUiHandlers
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
    fun orbitPullRefreshWebView_pullEngagesAtTopAndResetsCleanlyOnFocusLoss() {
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

        val move1 = MotionEvent.obtain(downTime, downTime + 16L, MotionEvent.ACTION_MOVE, 120f, 150f, 0)
        webView.onTouchEvent(move1)
        move1.recycle()

        // Confirm overscroll engages custom pull-to-refresh from scrollY == 0 without stretching EdgeEffect
        val overScrolled = webView.triggerOverScrollBy(
            deltaX = 0,
            deltaY = -40,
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

        // Momentum reaching top reveals bars automatically even after cooldown or upward scroll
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
}
