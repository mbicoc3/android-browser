package com.example.core.webengine

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.example.feature.browser.webview.OrbitScrollBarMath
import com.example.feature.browser.webview.WebChromeScrollCoordinator
import org.mozilla.geckoview.PanZoomController
import kotlin.math.abs

/**
 * Coordinates Opera-style vertical axis locking, web-content touch isolation, finger-linked
 * toolbar scrubbing, and compositor momentum fling transitions for [OrbitGeckoContainer].
 */
internal class OrbitGeckoScrollController(
    context: Context,
    private val nowMsProvider: () -> Long = { SystemClock.uptimeMillis() }
) {

    private enum class GestureAxis { NONE, VERTICAL, HORIZONTAL }

    var chromeScrollCoordinator: WebChromeScrollCoordinator? = null
    var scrollToHideEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                resetBarTrackingState()
                if (!value && barsCurrentlyHidden) {
                    barsCurrentlyHidden = false
                }
            }
        }
    var onScrollBarsVisibilityChanged: ((visible: Boolean) -> Unit)? = null

    var barsCurrentlyHidden: Boolean = false
        private set

    var isPointerDown: Boolean = false
        private set

    @Volatile
    var lastReportedScrollY: Int = 0
        private set

    private val density = context.resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
    private val flingBarToggleVelocityPx = (viewConfig.scaledMinimumFlingVelocity * 6f).coerceAtLeast(320f * density)
    private val hideBarsThresholdPx = 56f * density
    private val showBarsThresholdPx = 40f * density
    private val minScrubDistancePx = 56f * density
    private val topRevealSafePx = 10f * density
    private val flingHideScrollDeltaPx = 48f * density
    private val flingShowScrollDeltaPx = 56f * density
    private val maxSingleFrameFlingDeltaPx = (MAX_SINGLE_FRAME_FLING_DELTA_DP * density).coerceAtLeast(180f)

    private var downRawY = 0f
    private var barTrackLastRawY = 0f
    private var barAccumDy = 0f
    private var barNetDragDy = 0f
    var lastNonZeroBarStepDy: Float = 0f
        private set
    private var hasClearedBarSlop = false
    private var barsStartedHiddenThisGesture = false
    private var gestureAxis = GestureAxis.NONE
    private var wasMultiTouchGesture = false
    private var touchInputBlockedForBars = false
    private var touchDetailPendingThisGesture = false
    private var moveDetailQueriesThisGesture = 0
    private var pageVerticallyScrollable = true
    private var gestureStartScrollY = 0
    private var hasScrolledDuringGesture = false
    private var flingScrollAccum = 0
    private var isUserFlingActive = false
    private var flingStartTimeMs = 0L
    private var lastFlingFrameTimeMs = 0L

    fun resetForBoundSession(scrollY: Int) {
        lastReportedScrollY = scrollY
        gestureStartScrollY = scrollY
        gestureAxis = GestureAxis.NONE
        touchInputBlockedForBars = false
        touchDetailPendingThisGesture = false
        moveDetailQueriesThisGesture = 0
        hasScrolledDuringGesture = false
        clearUserFlingState()
        resetBarTrackingState()
    }

    fun onNavigationReset(scrollY: Int = lastReportedScrollY) {
        lastReportedScrollY = scrollY
        gestureStartScrollY = scrollY
        gestureAxis = GestureAxis.NONE
        hasScrolledDuringGesture = false
        clearUserFlingState()
        resetBarTrackingState()
    }

    fun syncBarsHiddenState(hidden: Boolean) {
        if (barsCurrentlyHidden != hidden) {
            barsCurrentlyHidden = hidden
            resetBarTrackingState()
        }
    }

    private var downEventTimeMs = 0L

    fun onDown(rawY: Float, currentScrollY: Int, eventTimeMs: Long = 0L) {
        downRawY = rawY
        downEventTimeMs = eventTimeMs
        barTrackLastRawY = rawY
        clearUserFlingState()
        resetBarTrackingState()
        barsStartedHiddenThisGesture = barsCurrentlyHidden
        gestureAxis = GestureAxis.NONE
        wasMultiTouchGesture = false
        touchInputBlockedForBars = false
        touchDetailPendingThisGesture = true
        moveDetailQueriesThisGesture = 0
        pageVerticallyScrollable = true
        isPointerDown = true
        lastReportedScrollY = currentScrollY
        gestureStartScrollY = currentScrollY
        hasScrolledDuringGesture = false
    }

    fun onPointerDown() {
        wasMultiTouchGesture = true
        touchDetailPendingThisGesture = false
        moveDetailQueriesThisGesture = 0
        barAccumDy = 0f
        hasClearedBarSlop = false
        clearUserFlingState()
        settleScrubOnMultiTouch()
    }

    fun onPullHandoff(rawY: Float) {
        barTrackLastRawY = rawY
        gestureAxis = GestureAxis.VERTICAL
        touchDetailPendingThisGesture = false
        moveDetailQueriesThisGesture = 0
        hasClearedBarSlop = true
        barNetDragDy = 0f
        barAccumDy = 0f
        lastNonZeroBarStepDy = 0f
        chromeScrollCoordinator?.beginScrub()
    }

    fun needsTouchDetailCheck(): Boolean {
        if (!touchDetailPendingThisGesture || touchInputBlockedForBars || gestureAxis != GestureAxis.NONE) {
            return false
        }
        if (moveDetailQueriesThisGesture >= MAX_MOVE_DETAIL_QUERIES) {
            touchDetailPendingThisGesture = false
            return false
        }
        moveDetailQueriesThisGesture++
        return true
    }

    fun shouldDeferPullForTouchDetail(eventTimeMs: Long, totalDy: Float, touchSlopPx: Float): Boolean {
        if (!touchDetailPendingThisGesture || totalDy >= touchSlopPx * PULL_IMMEDIATE_OVERRIDE_SLOP_MULT) {
            return false
        }
        val elapsedMs = eventTimeMs - downEventTimeMs
        return elapsedMs in 0L until PULL_DETAIL_GRACE_MS
    }

    fun onGeckoTouchDetail(detail: PanZoomController.InputResultDetail): Pair<Boolean, Boolean> {
        touchDetailPendingThisGesture = false
        val handledByContent = detail.handledResult() == PanZoomController.INPUT_RESULT_HANDLED_CONTENT
        val dirs = detail.scrollableDirections()
        val innerScrollableTop = (dirs and PanZoomController.SCROLLABLE_FLAG_TOP) != 0
        val canScrollVertically = (dirs and (PanZoomController.SCROLLABLE_FLAG_TOP or PanZoomController.SCROLLABLE_FLAG_BOTTOM)) != 0
        if (handledByContent) {
            touchInputBlockedForBars = true
            restoreBarsIfScrubBlocked()
        } else if (detail.handledResult() == PanZoomController.INPUT_RESULT_UNHANDLED && !canScrollVertically) {
            pageVerticallyScrollable = false
        } else if (canScrollVertically) {
            pageVerticallyScrollable = true
        }
        return handledByContent to innerScrollableTop
    }

    fun onMove(rawY: Float, totalDx: Float, totalDy: Float, scrollY: Int) {
        if (!scrollToHideEnabled || touchInputBlockedForBars || gestureAxis == GestureAxis.HORIZONTAL) {
            barTrackLastRawY = rawY
            return
        }
        if (!hasClearedBarSlop) {
            if (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * 1.15f) {
                gestureAxis = GestureAxis.HORIZONTAL
                touchDetailPendingThisGesture = false
                barTrackLastRawY = rawY
                barAccumDy = 0f
                return
            }
            val slopGate = if (barsStartedHiddenThisGesture && totalDy > 0f) touchSlop * 1.25f else touchSlop
            if (abs(totalDy) <= slopGate) {
                barTrackLastRawY = rawY
                return
            }
            gestureAxis = GestureAxis.VERTICAL
            touchDetailPendingThisGesture = false
            hasClearedBarSlop = true
            barTrackLastRawY = rawY
            barNetDragDy = 0f
            chromeScrollCoordinator?.beginScrub()
            return
        }
        val stepDy = rawY - barTrackLastRawY
        barTrackLastRawY = rawY
        if (abs(stepDy) > 0.5f) {
            lastNonZeroBarStepDy = stepDy
        }
        if (stepDy < 0f && !barsCurrentlyHidden && !pageVerticallyScrollable && scrollY <= 0 && !hasScrolledDuringGesture) {
            return
        }
        barNetDragDy += stepDy

        val coordinator = chromeScrollCoordinator
        if (coordinator != null) {
            val scrubRangePx = maxOf(coordinator.topHeaderHeightPx, minScrubDistancePx)
            val progress = coordinator.scrubBy(stepDyPx = stepDy, scrubDistancePx = scrubRangePx)
            if (progress <= 0f && !barsCurrentlyHidden) {
                barsCurrentlyHidden = true
                onScrollBarsVisibilityChanged?.invoke(false)
            } else if (progress >= 1f && barsCurrentlyHidden) {
                barsCurrentlyHidden = false
                onScrollBarsVisibilityChanged?.invoke(true)
            }
            return
        }

        barAccumDy = (barAccumDy + stepDy).coerceIn(-hideBarsThresholdPx * 2f, showBarsThresholdPx * 2f)
        val canScrollPage = scrollY > 0 || hasScrolledDuringGesture || barAccumDy < 0f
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
            onScrollBarsVisibilityChanged?.invoke(transition)
        }
    }

    fun onGeckoScrollChanged(scrollY: Int): Boolean {
        val prevScrollY = lastReportedScrollY
        lastReportedScrollY = scrollY
        if (isPointerDown && scrollY != gestureStartScrollY) {
            hasScrolledDuringGesture = true
            pageVerticallyScrollable = true
        }
        if (!scrollToHideEnabled) return scrollY > 0

        val coordinator = chromeScrollCoordinator
        if (coordinator?.isScrubbing == true) return scrollY > 0

        val delta = scrollY - prevScrollY
        val activeFling = if (!isPointerDown && delta != 0) {
            validateAndAdvanceUserFling(abs(delta))
        } else {
            false
        }

        if (barsCurrentlyHidden && scrollY <= topRevealSafePx && scrollY < prevScrollY && (isPointerDown || activeFling)) {
            setBarsHiddenStateAndNotify(hidden = false, coordinator = coordinator)
            return scrollY > 0
        }

        if (activeFling && delta != 0) {
            flingScrollAccum = if ((delta > 0 && flingScrollAccum < 0) || (delta < 0 && flingScrollAccum > 0)) {
                delta
            } else {
                flingScrollAccum + delta
            }
            val transition = OrbitScrollBarMath.computeFlingTransition(
                deltaAccumPx = flingScrollAccum,
                currentlyHidden = barsCurrentlyHidden,
                scrollY = scrollY,
                prevScrollY = prevScrollY,
                topSafePx = topRevealSafePx,
                hideDeltaPx = flingHideScrollDeltaPx,
                showDeltaPx = flingShowScrollDeltaPx
            )
            if (transition != null) {
                setBarsHiddenStateAndNotify(hidden = !transition, coordinator = coordinator)
            }
        }
        return scrollY > 0
    }

    fun onFinishGesture(event: MotionEvent, scrollY: Int, velocityY: Float, isCancelled: Boolean = false) {
        isPointerDown = false
        val coordinator = chromeScrollCoordinator
        val shouldStartUserFling = !isCancelled &&
            scrollToHideEnabled &&
            !wasMultiTouchGesture &&
            !touchInputBlockedForBars &&
            gestureAxis == GestureAxis.VERTICAL &&
            hasClearedBarSlop
        if (!isCancelled && scrollToHideEnabled && !wasMultiTouchGesture && !touchInputBlockedForBars && gestureAxis != GestureAxis.HORIZONTAL) {
            if (coordinator != null && hasClearedBarSlop) {
                val targetVisible = OrbitScrollBarMath.resolveReleaseVisibility(
                    currentProgress = coordinator.overlayProgress,
                    netDyPx = barNetDragDy,
                    velocityYPxPerSec = velocityY,
                    scrollY = scrollY,
                    topSafePx = topRevealSafePx,
                    flingVelocityThresholdPx = flingBarToggleVelocityPx
                )
                coordinator.finishScrub(targetVisible)
                if (barsCurrentlyHidden == targetVisible) {
                    barsCurrentlyHidden = !targetVisible
                    onScrollBarsVisibilityChanged?.invoke(targetVisible)
                }
            } else if (barsCurrentlyHidden && scrollY <= topRevealSafePx && event.rawY >= downRawY) {
                setBarsHiddenStateAndNotify(hidden = false, coordinator = coordinator)
            } else {
                coordinator?.settleIfInterrupted()
                if (coordinator != null && barsCurrentlyHidden == coordinator.overlayBarsVisible) {
                    barsCurrentlyHidden = !coordinator.overlayBarsVisible
                }
            }
        } else {
            coordinator?.settleIfInterrupted()
        }
        if (shouldStartUserFling) {
            val nowMs = nowMsProvider()
            isUserFlingActive = true
            flingStartTimeMs = nowMs
            lastFlingFrameTimeMs = nowMs
        } else {
            clearUserFlingState()
        }
        hasClearedBarSlop = false
        touchDetailPendingThisGesture = false
        moveDetailQueriesThisGesture = 0
        barAccumDy = 0f
        barNetDragDy = 0f
    }

    fun onUpOrCancelPointerReset() {
        isPointerDown = false
        touchDetailPendingThisGesture = false
        moveDetailQueriesThisGesture = 0
        clearUserFlingState()
    }

    fun resetAll() {
        isPointerDown = false
        wasMultiTouchGesture = false
        touchInputBlockedForBars = false
        touchDetailPendingThisGesture = false
        moveDetailQueriesThisGesture = 0
        gestureAxis = GestureAxis.NONE
        hasScrolledDuringGesture = false
        clearUserFlingState()
        resetBarTrackingState()
        chromeScrollCoordinator?.settleIfInterrupted()
    }

    fun clearDragAfterPullTriggered() {
        hasClearedBarSlop = false
        barAccumDy = 0f
        barNetDragDy = 0f
    }

    fun isMultiTouchActive(): Boolean = wasMultiTouchGesture

    private fun settleScrubOnMultiTouch() {
        val coord = chromeScrollCoordinator ?: return
        if (coord.isScrubbing) {
            val visible = coord.overlayProgress >= 0.5f
            coord.finishScrub(visible)
            if (barsCurrentlyHidden == visible) {
                barsCurrentlyHidden = !visible
                onScrollBarsVisibilityChanged?.invoke(visible)
            }
        } else {
            coord.settleIfInterrupted()
        }
    }

    private fun restoreBarsIfScrubBlocked() {
        val coord = chromeScrollCoordinator ?: return
        if (!coord.isScrubbing) return
        val revertVisible = !barsStartedHiddenThisGesture
        coord.finishScrub(revertVisible)
        if (barsCurrentlyHidden == revertVisible) {
            barsCurrentlyHidden = !revertVisible
            onScrollBarsVisibilityChanged?.invoke(revertVisible)
        }
        hasClearedBarSlop = false
    }

    private fun setBarsHiddenStateAndNotify(hidden: Boolean, coordinator: WebChromeScrollCoordinator?) {
        barsCurrentlyHidden = hidden
        resetBarTrackingState()
        coordinator?.setOverlayBarsVisible(!hidden)
        onScrollBarsVisibilityChanged?.invoke(!hidden)
    }

    private fun validateAndAdvanceUserFling(absDeltaPx: Int): Boolean {
        if (!isUserFlingActive) return false
        val nowMs = nowMsProvider()
        val idleElapsed = (nowMs - lastFlingFrameTimeMs).coerceAtLeast(0L)
        val totalElapsed = (nowMs - flingStartTimeMs).coerceAtLeast(0L)
        if (idleElapsed > FLING_FRAME_IDLE_MS ||
            totalElapsed > FLING_MAX_WINDOW_MS ||
            absDeltaPx > maxSingleFrameFlingDeltaPx
        ) {
            clearUserFlingState()
            flingScrollAccum = 0
            return false
        }
        lastFlingFrameTimeMs = nowMs
        return true
    }

    private fun clearUserFlingState() {
        isUserFlingActive = false
        flingStartTimeMs = 0L
        lastFlingFrameTimeMs = 0L
    }

    private fun resetBarTrackingState() {
        barAccumDy = 0f
        barNetDragDy = 0f
        lastNonZeroBarStepDy = 0f
        flingScrollAccum = 0
        hasClearedBarSlop = false
    }

    internal companion object {
        private const val MAX_MOVE_DETAIL_QUERIES = 1
        internal const val PULL_DETAIL_GRACE_MS = 65L
        internal const val PULL_IMMEDIATE_OVERRIDE_SLOP_MULT = 4.2f
        internal const val FLING_FRAME_IDLE_MS = 450L
        internal const val FLING_MAX_WINDOW_MS = 2200L
        internal const val MAX_SINGLE_FRAME_FLING_DELTA_DP = 280f
    }
}
