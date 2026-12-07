package com.example.feature.browser.webview

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebView
import kotlin.math.abs

/**
 * [WebView] subclass supporting:
 * 1) Gesture-driven chrome bar hide/show via [chromeScrollCoordinator] with layout-shift scroll
 *    compensation and window-coordinate touch anchoring so content never jumps or overlaps bars
 * 2) Native pull-down-to-refresh ONLY when starting at `scrollY == 0` and Chromium confirms top overscroll
 */
open class OrbitPullRefreshWebView(context: Context) : WebView(context) {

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

    val isBarsCurrentlyHidden: Boolean
        get() = barsCurrentlyHidden

    fun syncBarsHiddenState(hidden: Boolean) {
        if (barsCurrentlyHidden != hidden) {
            barsCurrentlyHidden = hidden
            barAccumDy = 0f
            lastBarToggleUptimeMs = SystemClock.uptimeMillis()
        }
    }

    fun updateDockedTopInsetPx(nextTopPx: Int) {
        updateDockedInsetsPx(
            nextTopPx = nextTopPx,
            nextBottomPx = currentDockedBottomPx.coerceAtLeast(0)
        )
    }

    fun updateDockedInsetsPx(nextTopPx: Int, nextBottomPx: Int) {
        val normalizedTop = nextTopPx.coerceAtLeast(0)
        val normalizedBottom = nextBottomPx.coerceAtLeast(0)
        if (currentDockedTopPx < 0 || currentDockedBottomPx < 0) {
            currentDockedTopPx = normalizedTop
            currentDockedBottomPx = normalizedBottom
            return
        }
        if (currentDockedTopPx != normalizedTop) {
            pendingTopInsetShiftPx += (normalizedTop - currentDockedTopPx)
            currentDockedTopPx = normalizedTop
        }
        if (currentDockedBottomPx != normalizedBottom) {
            pendingBottomInsetShiftPx += (normalizedBottom - currentDockedBottomPx)
            currentDockedBottomPx = normalizedBottom
        }
    }

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val triggerThresholdPx = 112f * density
    private val overscrollActivationThresholdPx = 18f * density
    private val maxGestureLeadBeforeOverscrollPx = 72f * density
    private val hideBarsThresholdPx = 56f * density
    private val showBarsThresholdPx = 40f * density
    private val topRevealSafePx = 10f * density

    private val windowLoc = IntArray(2)
    private var downWindowY = 0
    private var currentDockedTopPx = -1
    private var currentDockedBottomPx = -1
    private var pendingTopInsetShiftPx = 0
    private var pendingBottomInsetShiftPx = 0
    private var isCompensatingLayoutScroll = false

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastMoveRawX = 0f
    private var lastMoveRawY = 0f
    private var barTrackLastRawY = 0f
    private var barAccumDy = 0f
    private var hasClearedBarSlop = false
    private var barsCurrentlyHidden = false
    private var lastBarToggleUptimeMs = -BAR_TOGGLE_COOLDOWN_MS

    private var isPointerDown = false
    private var canEnterPullThisGesture = false
    private var isPullActive = false
    private var pullOriginRawY = 0f
    private var sentCancelToSuper = false
    private var overscrollAccumPx = 0f
    private var currentFraction = 0f

    init {
        overScrollMode = OVER_SCROLL_ALWAYS
        scrollBarStyle = SCROLLBARS_INSIDE_OVERLAY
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val shiftTop = pendingTopInsetShiftPx
        val shiftBottom = pendingBottomInsetShiftPx
        pendingTopInsetShiftPx = 0
        pendingBottomInsetShiftPx = 0
        if ((shiftTop == 0 && shiftBottom == 0) || oldh <= 0 || w != oldw || h == oldh) {
            return
        }
        val scrollRange = computeVerticalScrollRange()
        val oldMaxScrollY = (scrollRange - oldh).coerceAtLeast(0)
        val newMaxScrollY = (scrollRange - h).coerceAtLeast(0)
        val currentScrollY = scrollY
        val wasAtBottom = oldMaxScrollY > topRevealSafePx && currentScrollY >= oldMaxScrollY - 2

        val desiredScrollY = when {
            h < oldh -> {
                if (currentScrollY <= topRevealSafePx) {
                    0
                } else if (wasAtBottom && (shiftTop > 0 || shiftBottom > 0)) {
                    (currentScrollY + shiftTop.coerceAtLeast(0) + shiftBottom.coerceAtLeast(0))
                        .coerceIn(0, newMaxScrollY)
                } else if (shiftTop > 0) {
                    (currentScrollY + shiftTop).coerceIn(0, newMaxScrollY)
                } else {
                    currentScrollY.coerceIn(0, newMaxScrollY)
                }
            }
            h > oldh -> {
                val topShift = if (shiftTop < 0) shiftTop else 0
                (currentScrollY + topShift).coerceIn(0, newMaxScrollY)
            }
            else -> currentScrollY
        }

        val delta = desiredScrollY - currentScrollY
        if (delta == 0) return

        isCompensatingLayoutScroll = true
        try {
            scrollBy(0, delta)
        } finally {
            isCompensatingLayoutScroll = false
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (isCompensatingLayoutScroll) return

        if (t > 0 || t != oldt) {
            canEnterPullThisGesture = false
        }
        if (scrollToHideEnabled && barsCurrentlyHidden && t <= topRevealSafePx && t < oldt) {
            val now = SystemClock.uptimeMillis()
            barsCurrentlyHidden = false
            barAccumDy = 0f
            lastBarToggleUptimeMs = now
            chromeScrollCoordinator?.setOverlayBarsVisible(true)
            onScrollBarsVisibilityChanged?.invoke(true)
        }
    }

    override fun overScrollBy(
        deltaX: Int,
        deltaY: Int,
        scrollX: Int,
        scrollY: Int,
        scrollRangeX: Int,
        scrollRangeY: Int,
        maxOverScrollX: Int,
        maxOverScrollY: Int,
        isTouchEvent: Boolean
    ): Boolean {
        var nextDeltaY = deltaY
        val totalDx = lastMoveRawX - downRawX
        val totalDy = lastMoveRawY - downRawY

        if (isPointerDown &&
            isTouchEvent &&
            scrollY <= 0 &&
            deltaY < 0 &&
            pullRefreshEnabled &&
            canEnterPullThisGesture &&
            totalDy > touchSlop * 2f &&
            abs(totalDy) > abs(totalDx) * 1.4f
        ) {
            if (!isPullActive) {
                overscrollAccumPx += (-deltaY).toFloat()
                if (overscrollAccumPx >= overscrollActivationThresholdPx) {
                    isPullActive = true
                    pullOriginRawY = lastMoveRawY
                    currentFraction = 0f
                    pullRefreshCallbacks?.onPullProgress(0f)
                    nextDeltaY = 0
                }
            } else {
                nextDeltaY = 0
            }
        }

        return super.overScrollBy(
            deltaX, nextDeltaY, scrollX, scrollY,
            scrollRangeX, scrollRangeY, maxOverScrollX, maxOverScrollY, isTouchEvent
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!pullRefreshEnabled && isPullActive) {
            resetPullState(notifyCancel = true)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                chromeScrollCoordinator?.stopAnimations()
                getLocationInWindow(windowLoc)
                downWindowY = windowLoc[1]
                downRawX = event.rawX
                downRawY = event.rawY
                lastMoveRawX = event.rawX
                lastMoveRawY = event.rawY
                barTrackLastRawY = event.rawY
                barAccumDy = 0f
                hasClearedBarSlop = false
                isPointerDown = true
                canEnterPullThisGesture = pullRefreshEnabled && (scrollY == 0 && !canScrollVertically(-1))
                isPullActive = false
                sentCancelToSuper = false
                overscrollAccumPx = 0f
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
                    return dispatchToSuperWithWindowShift(event)
                }

                lastMoveRawX = event.rawX
                lastMoveRawY = event.rawY

                val totalDx = event.rawX - downRawX
                val totalDy = event.rawY - downRawY

                if (pullRefreshEnabled && isPullActive) {
                    if (!sentCancelToSuper) {
                        sendCancelToSuper(event)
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
                        totalDy > maxGestureLeadBeforeOverscrollPx)
                ) {
                    canEnterPullThisGesture = false
                }

                trackScrollBarsVisibility(event.rawY, totalDx, totalDy)

                val handled = dispatchToSuperWithWindowShift(event)
                if (pullRefreshEnabled && isPullActive && !sentCancelToSuper) {
                    sendCancelToSuper(event)
                }
                return handled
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
                    sentCancelToSuper = false
                    overscrollAccumPx = 0f
                    currentFraction = 0f
                    if (shouldTrigger) {
                        pullRefreshCallbacks?.onPullTriggered()
                    } else {
                        pullRefreshCallbacks?.onPullCancelled()
                    }
                    return true
                }
                overscrollAccumPx = 0f

                val result = dispatchToSuperWithWindowShift(event)
                if (scrollToHideEnabled &&
                    barsCurrentlyHidden &&
                    scrollY <= topRevealSafePx &&
                    lastMoveRawY >= downRawY
                ) {
                    barsCurrentlyHidden = false
                    lastBarToggleUptimeMs = SystemClock.uptimeMillis()
                    chromeScrollCoordinator?.setOverlayBarsVisible(true)
                    onScrollBarsVisibilityChanged?.invoke(true)
                }
                return result
            }
        }

        return super.onTouchEvent(event)
    }

    private fun dispatchToSuperWithWindowShift(event: MotionEvent): Boolean {
        if (event.pointerCount > 1) {
            return super.onTouchEvent(event)
        }
        getLocationInWindow(windowLoc)
        val shiftY = (windowLoc[1] - downWindowY).toFloat()
        if (abs(shiftY) <= 0.5f) {
            return super.onTouchEvent(event)
        }
        val adjusted = MotionEvent.obtain(event)
        adjusted.offsetLocation(0f, shiftY)
        val handled = super.onTouchEvent(adjusted)
        adjusted.recycle()
        return handled
    }

    private fun canPageScrollVertically(): Boolean =
        canScrollVertically(1) ||
            canScrollVertically(-1) ||
            scrollY > 0 ||
            @Suppress("DEPRECATION") (contentHeight * scale > height * 1.04f)

    private fun trackScrollBarsVisibility(rawY: Float, totalDx: Float, totalDy: Float) {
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
        val transition = OrbitScrollBarMath.evaluateGestureTransition(
            accumDy = barAccumDy,
            currentlyHidden = barsCurrentlyHidden,
            canScrollPage = canPageScrollVertically(),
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

    private fun sendCancelToSuper(source: MotionEvent) {
        sentCancelToSuper = true
        val cancelEvent = MotionEvent.obtain(source).apply {
            action = MotionEvent.ACTION_CANCEL
        }
        super.onTouchEvent(cancelEvent)
        cancelEvent.recycle()
    }

    private fun resetPullState(notifyCancel: Boolean) {
        val wasActive = isPullActive || currentFraction > 0f
        isPullActive = false
        sentCancelToSuper = false
        overscrollAccumPx = 0f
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
        resetPullState(notifyCancel = notifyCancel)
    }

    companion object {
        private const val BAR_TOGGLE_COOLDOWN_MS = 280L
    }
}
