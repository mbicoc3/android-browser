package com.example.core.webengine

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import com.example.feature.browser.webview.OrbitPullRefreshMath
import com.example.feature.browser.webview.OrbitScrollBarMath
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator
import org.mozilla.geckoview.GeckoView
import kotlin.math.abs

/**
 * Container hosting a [GeckoView] and coordinating:
 * 1) Pull-down-to-refresh when the GeckoSession is at `scrollY == 0`
 * 2) Gesture-driven chrome bar hide/show via [WebChromeScrollCoordinator]
 */
class OrbitGeckoContainer(context: Context) : FrameLayout(context) {

    val geckoView: GeckoView = GeckoView(context).apply {
        layoutParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    var pullRefreshEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    resetPullState(notifyCancel = true)
                }
            }
        }

    var pullRefreshCallbacks: PullRefreshCallbacks? = null
    var chromeScrollCoordinator: WebChromeScrollCoordinator? = null

    var scrollToHideEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                barAccumDy = 0f
                hasClearedBarSlop = false
                if (!value && barsCurrentlyHidden) {
                    barsCurrentlyHidden = false
                }
            }
        }

    var onScrollBarsVisibilityChanged: ((visible: Boolean) -> Unit)? = null
    var currentScrollYProvider: () -> Int = { lastReportedScrollY }

    val isBarsCurrentlyHidden: Boolean
        get() = barsCurrentlyHidden

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val triggerThresholdPx = 112f * density
    private val hideBarsThresholdPx = 56f * density
    private val showBarsThresholdPx = 40f * density
    private val topRevealSafePx = 10f * density

    private var downRawX = 0f
    private var downRawY = 0f
    private var barTrackLastRawY = 0f
    private var barAccumDy = 0f
    private var hasClearedBarSlop = false
    private var barsCurrentlyHidden = false
    private var lastBarToggleUptimeMs = -BAR_TOGGLE_COOLDOWN_MS

    private var isPointerDown = false
    private var canEnterPullThisGesture = false
    private var isPullActive = false
    private var pullOriginRawY = 0f
    private var currentFraction = 0f
    private var sentCancelToChild = false

    @Volatile
    private var lastReportedScrollY = 0
    private var gestureStartScrollY = 0
    private var hasScrolledDuringGesture = false

    init {
        addView(geckoView)
    }

    fun bindSession(session: WebEngineSession) {
        val geckoWrapper = session as? GeckoWebEngineSession ?: return
        val target = geckoWrapper.geckoSession
        if (geckoView.session !== target) {
            geckoView.setSession(target)
        }
        geckoWrapper.attachGeckoView(geckoView)
        lastReportedScrollY = geckoWrapper.lastKnownScrollY
    }

    fun syncBarsHiddenState(hidden: Boolean) {
        if (barsCurrentlyHidden != hidden) {
            barsCurrentlyHidden = hidden
            barAccumDy = 0f
            lastBarToggleUptimeMs = SystemClock.uptimeMillis()
        }
    }

    fun onGeckoScrollChanged(scrollY: Int) {
        val prevScrollY = lastReportedScrollY
        lastReportedScrollY = scrollY
        if (isPointerDown && scrollY != gestureStartScrollY) {
            hasScrolledDuringGesture = true
        }
        if (scrollY > 0) {
            canEnterPullThisGesture = false
        }
        if (scrollToHideEnabled && barsCurrentlyHidden && scrollY <= topRevealSafePx && scrollY < prevScrollY) {
            barsCurrentlyHidden = false
            barAccumDy = 0f
            lastBarToggleUptimeMs = SystemClock.uptimeMillis()
            chromeScrollCoordinator?.setOverlayBarsVisible(true)
            onScrollBarsVisibilityChanged?.invoke(true)
        }
    }

    override fun onDetachedFromWindow() {
        resetAllTouchTracking(notifyCancel = true)
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) {
            resetAllTouchTracking(notifyCancel = true)
        }
        super.onWindowFocusChanged(hasWindowFocus)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!pullRefreshEnabled && isPullActive) {
            resetPullState(notifyCancel = true)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                chromeScrollCoordinator?.stopAnimations()
                downRawX = event.rawX
                downRawY = event.rawY
                barTrackLastRawY = event.rawY
                barAccumDy = 0f
                hasClearedBarSlop = false
                isPointerDown = true
                val currentScrollY = currentScrollYProvider()
                lastReportedScrollY = currentScrollY
                gestureStartScrollY = currentScrollY
                hasScrolledDuringGesture = false
                canEnterPullThisGesture = pullRefreshEnabled && currentScrollY <= 0
                isPullActive = false
                sentCancelToChild = false
                currentFraction = 0f
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                canEnterPullThisGesture = false
                barAccumDy = 0f
                hasClearedBarSlop = false
                if (isPullActive) {
                    resetPullState(notifyCancel = true)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) {
                    canEnterPullThisGesture = false
                    barAccumDy = 0f
                    hasClearedBarSlop = false
                    if (isPullActive) {
                        resetPullState(notifyCancel = true)
                    }
                    return super.dispatchTouchEvent(event)
                }

                val totalDx = event.rawX - downRawX
                val totalDy = event.rawY - downRawY
                val currentScrollY = currentScrollYProvider()

                if (pullRefreshEnabled && isPullActive) {
                    if (!sentCancelToChild) {
                        sendCancelToChild(event)
                    }
                    val pullPx = event.rawY - pullOriginRawY
                    if (pullPx <= 0f) {
                        resetPullState(notifyCancel = true)
                        canEnterPullThisGesture = false
                        return true
                    }
                    currentFraction = OrbitPullRefreshMath.computeDampedFraction(
                        pullDeltaPx = pullPx,
                        triggerThresholdPx = triggerThresholdPx
                    )
                    pullRefreshCallbacks?.onPullProgress(currentFraction)
                    return true
                }

                if (canEnterPullThisGesture &&
                    (totalDy < -touchSlop ||
                        (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy)) ||
                        currentScrollY > 0)
                ) {
                    canEnterPullThisGesture = false
                }

                if (canEnterPullThisGesture &&
                    totalDy > touchSlop * 2.2f &&
                    abs(totalDy) > abs(totalDx) * 1.4f &&
                    currentScrollY <= 0
                ) {
                    isPullActive = true
                    pullOriginRawY = event.rawY
                    currentFraction = 0f
                    pullRefreshCallbacks?.onPullProgress(0f)
                    sendCancelToChild(event)
                    return true
                }

                trackScrollBarsVisibility(event.rawY, totalDx, totalDy, currentScrollY)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPointerDown = false
                canEnterPullThisGesture = false
                barAccumDy = 0f
                hasClearedBarSlop = false

                if (pullRefreshEnabled && isPullActive) {
                    val shouldTrigger = event.actionMasked == MotionEvent.ACTION_UP &&
                        OrbitPullRefreshMath.shouldTriggerRefresh(currentFraction)
                    isPullActive = false
                    sentCancelToChild = false
                    currentFraction = 0f
                    if (shouldTrigger) {
                        pullRefreshCallbacks?.onPullTriggered()
                    } else {
                        pullRefreshCallbacks?.onPullCancelled()
                    }
                    return true
                }

                val handled = super.dispatchTouchEvent(event)
                val scrollY = currentScrollYProvider()
                if (scrollToHideEnabled &&
                    barsCurrentlyHidden &&
                    scrollY <= topRevealSafePx &&
                    event.rawY >= downRawY
                ) {
                    barsCurrentlyHidden = false
                    lastBarToggleUptimeMs = SystemClock.uptimeMillis()
                    chromeScrollCoordinator?.setOverlayBarsVisible(true)
                    onScrollBarsVisibilityChanged?.invoke(true)
                }
                return handled
            }
        }

        return super.dispatchTouchEvent(event)
    }

    private fun trackScrollBarsVisibility(
        rawY: Float,
        totalDx: Float,
        totalDy: Float,
        scrollY: Int
    ) {
        if (!scrollToHideEnabled) {
            barTrackLastRawY = rawY
            barAccumDy = 0f
            hasClearedBarSlop = false
            return
        }
        if (!hasClearedBarSlop) {
            if (abs(totalDy) <= touchSlop) {
                barTrackLastRawY = rawY
                return
            }
            if (abs(totalDx) > abs(totalDy) * 1.15f) {
                barTrackLastRawY = rawY
                barAccumDy = 0f
                return
            }
            hasClearedBarSlop = true
            barTrackLastRawY = rawY
            return
        }
        val now = SystemClock.uptimeMillis()
        val stepDy = rawY - barTrackLastRawY
        barTrackLastRawY = rawY
        if (abs(totalDx) > abs(totalDy) * 1.15f && abs(totalDx) > touchSlop) {
            barAccumDy = 0f
            return
        }
        if ((stepDy > 0f && barAccumDy < 0f) || (stepDy < 0f && barAccumDy > 0f)) {
            barAccumDy = stepDy
        } else {
            barAccumDy += stepDy
        }
        if (now - lastBarToggleUptimeMs < BAR_TOGGLE_COOLDOWN_MS) {
            return
        }
        val canScrollPage = scrollY > 0 || hasScrolledDuringGesture
        val transition = OrbitScrollBarMath.evaluateGestureTransition(
            accumDy = barAccumDy,
            currentlyHidden = barsCurrentlyHidden,
            canScrollPage = canScrollPage,
            scrollY = scrollY,
            hideThresholdPx = hideBarsThresholdPx,
            showThresholdPx = showBarsThresholdPx,
            topSafePx = topRevealSafePx
        )
        if (transition != null) {
            barsCurrentlyHidden = !transition
            barAccumDy = 0f
            lastBarToggleUptimeMs = now
            chromeScrollCoordinator?.setOverlayBarsVisible(transition)
            onScrollBarsVisibilityChanged?.invoke(transition)
        }
    }

    private fun sendCancelToChild(source: MotionEvent) {
        sentCancelToChild = true
        val cancelEvent = MotionEvent.obtain(source).apply {
            action = MotionEvent.ACTION_CANCEL
        }
        super.dispatchTouchEvent(cancelEvent)
        cancelEvent.recycle()
    }

    private fun resetPullState(notifyCancel: Boolean) {
        val wasActive = isPullActive || currentFraction > 0f
        isPullActive = false
        sentCancelToChild = false
        currentFraction = 0f
        if (notifyCancel && wasActive) {
            pullRefreshCallbacks?.onPullCancelled()
        }
    }

    private fun resetAllTouchTracking(notifyCancel: Boolean) {
        isPointerDown = false
        canEnterPullThisGesture = false
        barAccumDy = 0f
        hasClearedBarSlop = false
        hasScrolledDuringGesture = false
        resetPullState(notifyCancel = notifyCancel)
    }

    companion object {
        private const val BAR_TOGGLE_COOLDOWN_MS = 280L
    }
}
