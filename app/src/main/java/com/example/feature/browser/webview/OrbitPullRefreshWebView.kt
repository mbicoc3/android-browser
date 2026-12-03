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
 * 1) 1:1 finger-tracked top-header collapse/reveal at `scrollY == 0` via [chromeScrollCoordinator]
 * 2) Mid-page GPU-composited overlay chrome visibility toggling without ever moving/resizing the WebView
 * 3) Native pull-down-to-refresh ONLY after the header is fully expanded and Chromium confirms top overscroll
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

    fun syncBarsHiddenState(hidden: Boolean) {
        if (barsCurrentlyHidden != hidden) {
            barsCurrentlyHidden = hidden
            barAccumDy = 0f
            lastBarToggleUptimeMs = SystemClock.uptimeMillis()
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

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastMoveRawX = 0f
    private var lastMoveRawY = 0f
    private var lastStepRawDy = 0f
    private var recentNonZeroRawDy = 0f
    private var recentRawDyUptimeMs = 0L
    private var pullOriginRawY = 0f
    private var barTrackLastRawY = 0f
    private var barAccumDy = 0f
    private var hasClearedBarSlop = false
    private var barsCurrentlyHidden = false
    private var lastBarToggleUptimeMs = -BAR_TOGGLE_COOLDOWN_MS

    private var isPointerDown = false
    private var canEnterPullThisGesture = false
    private var isPullActive = false
    private var isDraggingHeader = false
    private var headerDragLinksOverlay = true
    private var hasHandedOffAfterHeader = false
    private var syntheticDownTimeMs = 0L
    private var handoffRawY = 0f
    private var handoffLocalY = 0f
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

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (t > 0 || t != oldt) {
            canEnterPullThisGesture = false
        }
        if (scrollToHideEnabled) {
            val now = SystemClock.uptimeMillis()
            if (barsCurrentlyHidden && t <= topRevealSafePx && t < oldt) {
                barsCurrentlyHidden = false
                barAccumDy = 0f
                lastBarToggleUptimeMs = now
                chromeScrollCoordinator?.setOverlayBarsVisible(true)
                onScrollBarsVisibilityChanged?.invoke(true)
            }
            val coord = chromeScrollCoordinator
            if (coord != null && t == 0 && oldt > 0 && !isPointerDown) {
                barsCurrentlyHidden = false
                coord.settleHeaderAtTop(expand = true)
            }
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
        val coord = chromeScrollCoordinator
        val totalDx = lastMoveRawX - downRawX
        val totalDy = lastMoveRawY - downRawY

        if (isPointerDown && isTouchEvent && scrollY <= 0 && deltaY < 0) {
            if (coord != null &&
                scrollToHideEnabled &&
                coord.headerSpacerPx < coord.topHeaderHeightPx - 0.5f &&
                !isDraggingHeader
            ) {
                isDraggingHeader = true
                headerDragLinksOverlay = false
                nextDeltaY = 0
            } else if (pullRefreshEnabled &&
                canEnterPullThisGesture &&
                (coord == null || !scrollToHideEnabled || coord.headerSpacerPx >= coord.topHeaderHeightPx - 0.5f) &&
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
                downRawX = event.rawX
                downRawY = event.rawY
                lastMoveRawX = event.rawX
                lastMoveRawY = event.rawY
                lastStepRawDy = 0f
                recentNonZeroRawDy = 0f
                recentRawDyUptimeMs = 0L
                barTrackLastRawY = event.rawY
                barAccumDy = 0f
                hasClearedBarSlop = false
                isPointerDown = true
                isDraggingHeader = false
                headerDragLinksOverlay = true
                hasHandedOffAfterHeader = false
                syntheticDownTimeMs = 0L
                canEnterPullThisGesture = pullRefreshEnabled && (scrollY == 0 && !canScrollVertically(-1))
                isPullActive = false
                sentCancelToSuper = false
                overscrollAccumPx = 0f
                currentFraction = 0f
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                canEnterPullThisGesture = false
                if (isDraggingHeader) {
                    chromeScrollCoordinator?.settleHeaderAtTop(expand = true)
                    isDraggingHeader = false
                }
                barAccumDy = 0f
                hasClearedBarSlop = false
                if (isPullActive) {
                    resetPullState(notifyCancel = true)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) {
                    canEnterPullThisGesture = false
                    isDraggingHeader = false
                    barAccumDy = 0f
                    hasClearedBarSlop = false
                    if (isPullActive) {
                        resetPullState(notifyCancel = true)
                    }
                    return dispatchAdjustedMoveIfNeeded(event)
                }

                val stepRawDy = event.rawY - lastMoveRawY
                lastStepRawDy = stepRawDy
                if (abs(stepRawDy) > 0.5f) {
                    recentNonZeroRawDy = stepRawDy
                    recentRawDyUptimeMs = SystemClock.uptimeMillis()
                }
                lastMoveRawX = event.rawX
                lastMoveRawY = event.rawY

                val coord = chromeScrollCoordinator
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

                if (isDraggingHeader && coord != null) {
                    if (!sentCancelToSuper) {
                        sendCancelToSuper(event)
                    }
                    val nextSpacer = coord.headerSpacerPx + stepRawDy
                    if (nextSpacer <= 0f) {
                        coord.snapHeaderSpacer(0f)
                        barsCurrentlyHidden = true
                        barAccumDy = 0f
                        hasClearedBarSlop = false
                        lastBarToggleUptimeMs = SystemClock.uptimeMillis()
                        isDraggingHeader = false
                        sentCancelToSuper = false
                        hasHandedOffAfterHeader = true
                        syntheticDownTimeMs = (event.eventTime - 8L).coerceAtLeast(1L)
                        handoffRawY = event.rawY
                        handoffLocalY = event.y
                        onScrollBarsVisibilityChanged?.invoke(false)
                        dispatchSyntheticDownAndMove(event)
                        return true
                    }
                    if (nextSpacer >= coord.topHeaderHeightPx) {
                        if (headerDragLinksOverlay) {
                            coord.snapHeaderSpacer(coord.topHeaderHeightPx)
                        } else {
                            coord.snapExpandHeaderOnly(coord.topHeaderHeightPx)
                        }
                        headerDragLinksOverlay = true
                        barsCurrentlyHidden = false
                        if (pullRefreshEnabled && canEnterPullThisGesture && scrollY <= 0) {
                            isDraggingHeader = false
                            isPullActive = true
                            pullOriginRawY = event.rawY
                            overscrollAccumPx = 0f
                            currentFraction = 0f
                            pullRefreshCallbacks?.onPullProgress(0f)
                        }
                        return true
                    }
                    if (headerDragLinksOverlay) {
                        coord.snapHeaderSpacer(nextSpacer)
                    } else {
                        coord.snapExpandHeaderOnly(nextSpacer)
                    }
                    return true
                }

                if (coord != null &&
                    scrollToHideEnabled &&
                    scrollY <= 0 &&
                    !canScrollVertically(-1) &&
                    abs(totalDy) > touchSlop &&
                    abs(totalDy) > abs(totalDx) * 1.15f
                ) {
                    val collapsingAtTop = stepRawDy < 0f &&
                        coord.headerSpacerPx > 0.5f &&
                        canPageScrollVertically()
                    val expandingAtTop = stepRawDy > 0f &&
                        coord.headerSpacerPx < coord.topHeaderHeightPx - 0.5f &&
                        coord.headerSpacerPx > 0f
                    if (collapsingAtTop || expandingAtTop) {
                        isDraggingHeader = true
                        headerDragLinksOverlay = coord.overlayProgress <= (coord.headerSpacerPx / coord.topHeaderHeightPx) + 0.05f
                        if (!sentCancelToSuper) {
                            sendCancelToSuper(event)
                        }
                        val nextSpacer = (coord.headerSpacerPx + stepRawDy).coerceIn(0f, coord.topHeaderHeightPx)
                        if (headerDragLinksOverlay) coord.snapHeaderSpacer(nextSpacer) else coord.snapExpandHeaderOnly(nextSpacer)
                        return true
                    }
                }

                if (canEnterPullThisGesture &&
                    (totalDy < -touchSlop ||
                        (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy)) ||
                        totalDy > maxGestureLeadBeforeOverscrollPx)
                ) {
                    canEnterPullThisGesture = false
                }

                trackScrollBarsVisibility(event.rawY, totalDx, totalDy)

                val handled = dispatchAdjustedMoveIfNeeded(event)
                if (isDraggingHeader && !sentCancelToSuper) {
                    sendCancelToSuper(event)
                } else if (pullRefreshEnabled && isPullActive && !sentCancelToSuper) {
                    sendCancelToSuper(event)
                }
                return handled
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPointerDown = false
                canEnterPullThisGesture = false
                barAccumDy = 0f
                hasClearedBarSlop = false
                val coord = chromeScrollCoordinator

                if (isDraggingHeader) {
                    isDraggingHeader = false
                    sentCancelToSuper = false
                    if (coord != null) {
                        val activeVelocityDy = if (SystemClock.uptimeMillis() - recentRawDyUptimeMs <= 90L) {
                            recentNonZeroRawDy
                        } else {
                            0f
                        }
                        val expand = when {
                            coord.headerSpacerPx <= 0.5f -> false
                            coord.headerSpacerPx >= coord.topHeaderHeightPx - 0.5f -> true
                            activeVelocityDy < -2f -> false
                            activeVelocityDy > 2f -> true
                            !headerDragLinksOverlay -> true
                            else -> coord.headerSpacerPx >= coord.topHeaderHeightPx * 0.5f
                        }
                        headerDragLinksOverlay = true
                        barsCurrentlyHidden = !expand
                        coord.settleHeaderAtTop(expand = expand)
                        onScrollBarsVisibilityChanged?.invoke(expand)
                    }
                    return true
                }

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

                val wasHandoff = hasHandedOffAfterHeader
                val result = dispatchAdjustedMoveIfNeeded(event)
                hasHandedOffAfterHeader = false
                syntheticDownTimeMs = 0L
                handoffRawY = 0f
                handoffLocalY = 0f
                if (coord != null &&
                    scrollToHideEnabled &&
                    !wasHandoff &&
                    lastStepRawDy >= 0f &&
                    scrollY == 0 &&
                    coord.headerSpacerPx < coord.topHeaderHeightPx - 0.5f
                ) {
                    barsCurrentlyHidden = false
                    coord.settleHeaderAtTop(expand = true)
                    onScrollBarsVisibilityChanged?.invoke(true)
                }
                return result
            }
        }

        return super.onTouchEvent(event)
    }

    private fun canPageScrollVertically(): Boolean =
        canScrollVertically(1) ||
            canScrollVertically(-1) ||
            scrollY > 0 ||
            @Suppress("DEPRECATION") (contentHeight * scale > height * 1.04f)

    private fun dispatchSyntheticDownAndMove(source: MotionEvent) {
        OrbitWebTouchHandoff.dispatchSyntheticDownAndMove(
            source = source,
            downTimeMs = syntheticDownTimeMs,
            touchSlop = touchSlop,
            viewHeight = height,
            dispatchSuper = { ev -> super.onTouchEvent(ev) }
        )
    }

    private fun dispatchAdjustedMoveIfNeeded(event: MotionEvent): Boolean {
        if (!hasHandedOffAfterHeader || syntheticDownTimeMs == 0L) {
            return super.onTouchEvent(event)
        }
        return OrbitWebTouchHandoff.dispatchAdjustedMove(
            event = event,
            downTimeMs = syntheticDownTimeMs,
            handoffRawY = handoffRawY,
            handoffLocalY = handoffLocalY,
            dispatchSuper = { ev -> super.onTouchEvent(ev) }
        )
    }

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
        OrbitWebTouchHandoff.sendCancel(source) { ev -> super.onTouchEvent(ev) }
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
        isDraggingHeader = false
        headerDragLinksOverlay = true
        hasHandedOffAfterHeader = false
        syntheticDownTimeMs = 0L
        handoffRawY = 0f
        handoffLocalY = 0f
        recentNonZeroRawDy = 0f
        recentRawDyUptimeMs = 0L
        barAccumDy = 0f
        hasClearedBarSlop = false
        resetPullState(notifyCancel = notifyCancel)
    }

    companion object {
        private const val BAR_TOGGLE_COOLDOWN_MS = 280L
    }
}
