package com.example.core.webengine

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import com.example.feature.browser.webview.OrbitPullRefreshMath
import com.example.feature.browser.webview.OrbitScrollBarMath
import com.example.feature.browser.webview.OrbitWebTouchHandoff
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator
import org.mozilla.geckoview.PanZoomController
import kotlin.math.abs

/**
 * Container hosting an [OrbitGeckoView] and coordinating pull-to-refresh,
 * scroll-linked chrome transitions, dynamic toolbar insets, and system autofill policies.
 */
class OrbitGeckoContainer(context: Context) : FrameLayout(context) {

    val geckoView: OrbitGeckoView = OrbitGeckoView(context).apply {
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    var pullRefreshEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) resetPullState(notifyCancel = true)
            }
        }

    var pullRefreshCallbacks: PullRefreshCallbacks? = null
    var chromeScrollCoordinator: WebChromeScrollCoordinator? = null

    var scrollToHideEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                barAccumDy = 0f
                barNetDragDy = 0f
                flingScrollAccum = 0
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
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
    private val maxFlingVelocity = viewConfig.scaledMaximumFlingVelocity.toFloat()
    private val flingBarToggleVelocityPx = (viewConfig.scaledMinimumFlingVelocity * 6f).coerceAtLeast(320f * density)
    private val triggerThresholdPx = 112f * density
    private val hideBarsThresholdPx = 56f * density
    private val showBarsThresholdPx = 40f * density
    private val minScrubDistancePx = 56f * density
    private val topRevealSafePx = 10f * density
    private val flingHideScrollDeltaPx = 48f * density

    private var downRawX = 0f
    private var downRawY = 0f
    private var barTrackLastRawY = 0f
    private var barAccumDy = 0f
    private var barNetDragDy = 0f
    private var lastNonZeroBarStepDy = 0f
    private var hasClearedBarSlop = false
    private var barsCurrentlyHidden = false

    private var isPointerDown = false
    private var canEnterPullThisGesture = false
    private var isPullActive = false
    private var pullOriginRawY = 0f
    private var currentFraction = 0f
    private var sentCancelToChild = false

    private var handedOffAfterPull = false
    private var handoffDownTimeMs = 0L
    private var handoffRawY = 0f
    private var handoffLocalY = 0f

    private var velocityTracker: VelocityTracker? = null

    @Volatile
    private var lastReportedScrollY = 0
    private var gestureStartScrollY = 0
    private var hasScrolledDuringGesture = false
    private var flingScrollAccum = 0

    private var requestedMaxToolbarHeightPx = 0
    private var requestedVerticalClippingPx = 0
    private var appliedMaxToolbarHeightPx = Int.MIN_VALUE
    private var appliedVerticalClippingPx = Int.MIN_VALUE

    private var boundWrapper: GeckoWebEngineSession? = null

    init {
        addView(geckoView)
        geckoView.onTouchInputDetail = ::handleGeckoTouchDetail
        geckoView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if ((bottom - top) != (oldBottom - oldTop)) {
                applyDynamicToolbarInsetsIfReady()
            }
        }
    }

    private fun handleGeckoTouchDetail(detail: PanZoomController.InputResultDetail) {
        if (!isPointerDown) return
        val handledByContent = detail.handledResult() == PanZoomController.INPUT_RESULT_HANDLED_CONTENT
        val innerScrollableTop = (detail.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP) != 0
        if (handledByContent || innerScrollableTop) {
            canEnterPullThisGesture = false
            if (isPullActive) resetPullState(notifyCancel = true)
        }
    }

    fun bindSession(session: WebEngineSession) {
        val geckoWrapper = session as? GeckoWebEngineSession ?: return
        val previous = boundWrapper
        if (previous != null && previous !== geckoWrapper) {
            previous.detachGeckoView(geckoView)
        }
        boundWrapper = geckoWrapper
        val target = geckoWrapper.geckoSession
        if (geckoView.session !== target) {
            if (geckoView.session != null) {
                runCatching { geckoView.releaseSession() }
            }
            geckoView.setSession(target)
            appliedMaxToolbarHeightPx = Int.MIN_VALUE
            appliedVerticalClippingPx = Int.MIN_VALUE
        }
        geckoWrapper.attachGeckoView(geckoView)
        lastReportedScrollY = geckoWrapper.lastKnownScrollY
        applyDynamicToolbarInsetsIfReady()
    }

    fun unbindSession() {
        boundWrapper?.detachGeckoView(geckoView)
        boundWrapper = null
        runCatching { geckoView.releaseSession() }
        geckoView.onSystemAutofillApplied = null
        chromeScrollCoordinator = null; pullRefreshCallbacks = null; onScrollBarsVisibilityChanged = null
        appliedMaxToolbarHeightPx = Int.MIN_VALUE; appliedVerticalClippingPx = Int.MIN_VALUE
    }

    fun syncAutofillPolicy(enabled: Boolean, isIncognito: Boolean, allowInPrivate: Boolean, url: String?) =
        geckoView.syncAutofillPolicy(enabled, isIncognito, allowInPrivate, url)

    fun setOnSystemAutofillApplied(listener: (() -> Unit)?) { geckoView.onSystemAutofillApplied = listener }

    fun requestSystemAutofillWhenFocused(onResult: ((Boolean) -> Unit)? = null) =
        geckoView.requestSystemAutofillWhenFocused(onResult = onResult)

    fun updateDynamicToolbarInsets(maxToolbarHeightPx: Int, verticalClippingPx: Int) {
        requestedMaxToolbarHeightPx = maxToolbarHeightPx.coerceAtLeast(0)
        requestedVerticalClippingPx = verticalClippingPx
        applyDynamicToolbarInsetsIfReady()
    }

    private fun applyDynamicToolbarInsetsIfReady() {
        val viewHeight = geckoView.height
        if (viewHeight <= 0) return
        val safeMax = if (requestedMaxToolbarHeightPx in 1 until viewHeight) {
            requestedMaxToolbarHeightPx
        } else {
            0
        }
        if (safeMax != appliedMaxToolbarHeightPx) {
            appliedMaxToolbarHeightPx = safeMax
            appliedVerticalClippingPx = 0
            runCatching { geckoView.setDynamicToolbarMaxHeight(safeMax) }
        }
        val safeClipping = if (safeMax > 0) {
            requestedVerticalClippingPx.coerceIn(-safeMax, 0)
        } else {
            0
        }
        if (safeClipping != appliedVerticalClippingPx) {
            appliedVerticalClippingPx = safeClipping
            runCatching { geckoView.setVerticalClipping(safeClipping) }
        }
    }

    fun syncBarsHiddenState(hidden: Boolean) {
        if (barsCurrentlyHidden != hidden) {
            barsCurrentlyHidden = hidden
            barAccumDy = 0f
            barNetDragDy = 0f
            flingScrollAccum = 0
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
        if (!scrollToHideEnabled) return

        val coordinator = chromeScrollCoordinator
        if (coordinator?.isScrubbing == true) return

        if (barsCurrentlyHidden && scrollY <= topRevealSafePx && scrollY < prevScrollY) {
            setBarsHiddenStateAndNotify(hidden = false, coordinator = coordinator)
            return
        }

        if (!isPointerDown && scrollY != prevScrollY) {
            val delta = scrollY - prevScrollY
            if ((delta > 0 && flingScrollAccum < 0) || (delta < 0 && flingScrollAccum > 0)) {
                flingScrollAccum = delta
            } else {
                flingScrollAccum += delta
            }
            if (!barsCurrentlyHidden &&
                flingScrollAccum >= flingHideScrollDeltaPx &&
                scrollY > topRevealSafePx * 3f
            ) {
                setBarsHiddenStateAndNotify(hidden = true, coordinator = coordinator)
            }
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
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                chromeScrollCoordinator?.stopAnimations()
                downRawX = event.rawX; downRawY = event.rawY; barTrackLastRawY = event.rawY
                barAccumDy = 0f; barNetDragDy = 0f; lastNonZeroBarStepDy = 0f
                flingScrollAccum = 0; hasClearedBarSlop = false; handedOffAfterPull = false
                isPointerDown = true
                val currentScrollY = currentScrollYProvider()
                lastReportedScrollY = currentScrollY; gestureStartScrollY = currentScrollY
                hasScrolledDuringGesture = false
                canEnterPullThisGesture = pullRefreshEnabled && currentScrollY <= 0
                isPullActive = false; sentCancelToChild = false; currentFraction = 0f
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                canEnterPullThisGesture = false
                barAccumDy = 0f
                hasClearedBarSlop = false
                if (isPullActive) resetPullState(notifyCancel = true)
                chromeScrollCoordinator?.let { coord ->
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
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (event.pointerCount > 1) {
                    canEnterPullThisGesture = false
                    barAccumDy = 0f
                    hasClearedBarSlop = false
                    if (isPullActive) {
                        resetPullState(notifyCancel = true)
                    }
                    return dispatchChildEvent(event)
                }

                val totalDx = event.rawX - downRawX
                val totalDy = event.rawY - downRawY
                val currentScrollY = currentScrollYProvider()

                if (pullRefreshEnabled && isPullActive) {
                    if (!sentCancelToChild) sendCancelToChild(event)
                    val pullPx = event.rawY - pullOriginRawY
                    if (pullPx <= 0f) {
                        handTouchBackAfterPull(event)
                        return true
                    }
                    currentFraction = OrbitPullRefreshMath.computeDampedFraction(pullPx, triggerThresholdPx)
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
                    !handedOffAfterPull &&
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
                return dispatchChildEvent(event)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPointerDown = false
                canEnterPullThisGesture = false
                if (event.actionMasked != MotionEvent.ACTION_UP) {
                    velocityTracker?.addMovement(event)
                }
                velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocity)
                val rawVy = if (event.actionMasked == MotionEvent.ACTION_UP) velocityTracker?.yVelocity ?: 0f else 0f
                val velocityY = when {
                    lastNonZeroBarStepDy < 0f -> rawVy.coerceAtMost(0f)
                    lastNonZeroBarStepDy > 0f -> rawVy.coerceAtLeast(0f)
                    else -> rawVy
                }
                recycleVelocityTracker()

                if (pullRefreshEnabled && isPullActive) {
                    val trigger = event.actionMasked == MotionEvent.ACTION_UP && OrbitPullRefreshMath.shouldTriggerRefresh(currentFraction)
                    isPullActive = false; sentCancelToChild = false; handedOffAfterPull = false
                    currentFraction = 0f; hasClearedBarSlop = false; barAccumDy = 0f; barNetDragDy = 0f
                    if (trigger) pullRefreshCallbacks?.onPullTriggered() else pullRefreshCallbacks?.onPullCancelled()
                    chromeScrollCoordinator?.settleIfInterrupted()
                    return true
                }

                val handled = dispatchChildEvent(event)
                handedOffAfterPull = false
                finishGestureScrollBars(event, velocityY)
                return handled
            }
        }

        return super.dispatchTouchEvent(event)
    }

    private fun handTouchBackAfterPull(event: MotionEvent) {
        resetPullState(notifyCancel = true)
        canEnterPullThisGesture = false
        handedOffAfterPull = true
        handoffDownTimeMs = event.eventTime
        handoffRawY = event.rawY
        handoffLocalY = event.y
        barTrackLastRawY = event.rawY
        hasClearedBarSlop = true
        barNetDragDy = 0f
        barAccumDy = 0f
        lastNonZeroBarStepDy = 0f
        velocityTracker?.clear()
        velocityTracker?.addMovement(event)
        OrbitWebTouchHandoff.dispatchSyntheticDownAndMove(
            source = event,
            downTimeMs = handoffDownTimeMs,
            touchSlop = touchSlop,
            viewHeight = height
        ) { ev -> super.dispatchTouchEvent(ev) }
    }

    private fun dispatchChildEvent(event: MotionEvent): Boolean = if (handedOffAfterPull) {
        OrbitWebTouchHandoff.dispatchAdjustedMove(event, handoffDownTimeMs, handoffRawY, handoffLocalY) { super.dispatchTouchEvent(it) }
    } else {
        super.dispatchTouchEvent(event)
    }

    private fun finishGestureScrollBars(event: MotionEvent, velocityY: Float) {
        val scrollY = currentScrollYProvider()
        val coordinator = chromeScrollCoordinator
        if (scrollToHideEnabled) {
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
            }
        } else {
            coordinator?.settleIfInterrupted()
        }
        hasClearedBarSlop = false
        barAccumDy = 0f
        barNetDragDy = 0f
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
            barNetDragDy = 0f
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
            barNetDragDy = 0f
            chromeScrollCoordinator?.beginScrub()
            return
        }
        val stepDy = rawY - barTrackLastRawY
        barTrackLastRawY = rawY
        if (abs(totalDx) > abs(totalDy) * 1.35f && abs(totalDx) > touchSlop * 2f) {
            return
        }
        if (abs(stepDy) > 0.5f) {
            lastNonZeroBarStepDy = stepDy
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

    private fun setBarsHiddenStateAndNotify(
        hidden: Boolean,
        coordinator: WebChromeScrollCoordinator?
    ) {
        barsCurrentlyHidden = hidden
        barAccumDy = 0f
        barNetDragDy = 0f
        flingScrollAccum = 0
        coordinator?.setOverlayBarsVisible(!hidden)
        onScrollBarsVisibilityChanged?.invoke(!hidden)
    }

    private fun sendCancelToChild(source: MotionEvent) {
        sentCancelToChild = true
        OrbitWebTouchHandoff.sendCancel(source) { ev -> super.dispatchTouchEvent(ev) }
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

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun resetAllTouchTracking(notifyCancel: Boolean) {
        recycleVelocityTracker()
        isPointerDown = false; canEnterPullThisGesture = false; handedOffAfterPull = false
        barAccumDy = 0f; barNetDragDy = 0f; flingScrollAccum = 0
        hasClearedBarSlop = false; hasScrolledDuringGesture = false
        resetPullState(notifyCancel = notifyCancel)
        chromeScrollCoordinator?.settleIfInterrupted()
    }
}
