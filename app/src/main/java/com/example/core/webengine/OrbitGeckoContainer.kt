package com.example.core.webengine

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import com.example.feature.browser.webview.OrbitPullRefreshMath
import com.example.feature.browser.webview.OrbitWebTouchHandoff
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeScrollCoordinator
import org.mozilla.geckoview.PanZoomController
import kotlin.math.abs

/**
 * Container hosting an [OrbitGeckoView] and coordinating pull-to-refresh,
 * stationary-frame touch compensation, dynamic toolbar insets, and system autofill policies.
 */
class OrbitGeckoContainer(context: Context) : FrameLayout(context) {

    val geckoView: OrbitGeckoView = OrbitGeckoView(context).apply {
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private val scrollController = OrbitGeckoScrollController(context)

    var pullRefreshEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) resetPullState(notifyCancel = true)
            }
        }

    var pullRefreshCallbacks: PullRefreshCallbacks? = null

    var chromeScrollCoordinator: WebChromeScrollCoordinator?
        get() = scrollController.chromeScrollCoordinator
        set(value) { scrollController.chromeScrollCoordinator = value }

    var scrollToHideEnabled: Boolean
        get() = scrollController.scrollToHideEnabled
        set(value) { scrollController.scrollToHideEnabled = value }

    var onScrollBarsVisibilityChanged: ((visible: Boolean) -> Unit)?
        get() = scrollController.onScrollBarsVisibilityChanged
        set(value) { scrollController.onScrollBarsVisibilityChanged = value }

    var currentScrollYProvider: () -> Int = { scrollController.lastReportedScrollY }

    val isBarsCurrentlyHidden: Boolean
        get() = scrollController.barsCurrentlyHidden

    private val density = resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
    private val maxFlingVelocity = viewConfig.scaledMaximumFlingVelocity.toFloat()
    private val triggerThresholdPx = 112f * density
    private val dynamicClippingMinStepPx = (DYNAMIC_CLIPPING_MIN_STEP_DP * density).toInt().coerceAtLeast(24)

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downRawX = 0f
    private var downRawY = 0f
    private var downLocalY = 0f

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

    private var requestedMaxToolbarHeightPx = 0
    private var requestedVerticalClippingPx = 0
    private var appliedMaxToolbarHeightPx = Int.MIN_VALUE
    private var appliedVerticalClippingPx = Int.MIN_VALUE

    private var boundWrapper: GeckoWebEngineSession? = null
    private var surfaceCoverColor: Int? = null

    init {
        addView(geckoView)
        geckoView.onTouchInputDetail = ::handleGeckoTouchDetail
        geckoView.shouldQueryTouchDetail = { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> true
                MotionEvent.ACTION_MOVE -> scrollController.needsTouchDetailCheck()
                else -> false
            }
        }
        geckoView.onWindowBecameVisible = { boundWrapper?.onHostWindowVisible() }
        geckoView.onWindowHidden = { boundWrapper?.onHostWindowHidden() }
        geckoView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if ((bottom - top) != (oldBottom - oldTop)) {
                applyDynamicToolbarInsetsIfReady()
            }
        }
    }

    fun syncSurfaceCoverColor(argbColor: Int) {
        surfaceCoverColor = argbColor
    }

    private fun handleGeckoTouchDetail(detail: PanZoomController.InputResultDetail) {
        if (!scrollController.isPointerDown) return
        val (handledByContent, innerScrollableTop) = scrollController.onGeckoTouchDetail(detail)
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
        if (geckoWrapper.isClosedOrDestroyed) {
            boundWrapper = null
            if (geckoView.session != null) {
                runCatching { geckoView.releaseSession() }
            }
            return
        }
        boundWrapper = geckoWrapper
        geckoWrapper.syncExternalOpenStateIfNeeded()
        val target = geckoWrapper.geckoSession
        val sessionChanged = previous !== geckoWrapper
        val forceDisplayRebind = geckoWrapper.consumeDisplayRebindPending()
        val sessionSwappedOnView = geckoView.session !== target
        if (target.isOpen && (sessionSwappedOnView || forceDisplayRebind)) {
            if (geckoView.session != null) {
                runCatching { geckoView.releaseSession() }
            }
            surfaceCoverColor?.let { color ->
                if (!geckoWrapper.hasPaintedForCurrentOpen || sessionSwappedOnView || forceDisplayRebind) {
                    runCatching { geckoView.coverUntilFirstPaint(color) }
                }
            }
            runCatching { geckoView.setSession(target) }
            if (forceDisplayRebind) {
                geckoView.post {
                    if (geckoView.session === target && geckoView.isAttachedToWindow) {
                        geckoView.refreshSurfaceIfAttached(minIntervalMs = 150L)
                    }
                }
            } else {
                geckoView.requestLayout()
                geckoView.postInvalidateOnAnimation()
            }
            appliedMaxToolbarHeightPx = Int.MIN_VALUE
            appliedVerticalClippingPx = Int.MIN_VALUE
        }
        geckoWrapper.attachGeckoView(geckoView)
        if (sessionChanged || sessionSwappedOnView) {
            scrollController.resetForBoundSession(geckoWrapper.lastKnownScrollY)
        }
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

    fun syncWindowInsetPolicy(
        suppressConsumedTopBottomInsets: Boolean,
        suppressConsumedImeInset: Boolean
    ) {
        val changed = geckoView.suppressConsumedTopBottomInsets != suppressConsumedTopBottomInsets ||
            geckoView.suppressConsumedImeInset != suppressConsumedImeInset
        geckoView.suppressConsumedTopBottomInsets = suppressConsumedTopBottomInsets
        geckoView.suppressConsumedImeInset = suppressConsumedImeInset
        if (changed && geckoView.isAttachedToWindow) {
            geckoView.requestApplyInsets()
        }
    }

    fun updateDynamicToolbarInsets(maxToolbarHeightPx: Int, verticalClippingPx: Int) {
        requestedMaxToolbarHeightPx = maxToolbarHeightPx.coerceAtLeast(0)
        requestedVerticalClippingPx = verticalClippingPx
        applyDynamicToolbarInsetsIfReady()
    }

    private fun applyDynamicToolbarInsetsIfReady() {
        val viewHeight = geckoView.height
        if (viewHeight <= 0) return
        val clamped = OrbitViewportMetrics.clampDynamicToolbarInsets(
            requestedMaxPx = requestedMaxToolbarHeightPx,
            requestedClippingPx = requestedVerticalClippingPx,
            viewHeightPx = viewHeight
        )
        if (clamped.maxToolbarHeightPx != appliedMaxToolbarHeightPx) {
            val hadNonZeroClipping = appliedVerticalClippingPx != 0 && appliedVerticalClippingPx != Int.MIN_VALUE
            appliedMaxToolbarHeightPx = clamped.maxToolbarHeightPx
            if (clamped.maxToolbarHeightPx == 0) {
                appliedVerticalClippingPx = 0
                if (hadNonZeroClipping) {
                    runCatching { geckoView.setVerticalClipping(0) }
                }
                runCatching { geckoView.setDynamicToolbarMaxHeight(0) }
            } else {
                appliedVerticalClippingPx = Int.MIN_VALUE
                runCatching { geckoView.setDynamicToolbarMaxHeight(clamped.maxToolbarHeightPx) }
            }
        }
        if (shouldDispatchDynamicClipping(
                requestedClippingPx = clamped.verticalClippingPx,
                appliedClippingPx = appliedVerticalClippingPx,
                maxToolbarHeightPx = clamped.maxToolbarHeightPx,
                minStepPx = dynamicClippingMinStepPx
            )
        ) {
            appliedVerticalClippingPx = clamped.verticalClippingPx
            runCatching { geckoView.setVerticalClipping(clamped.verticalClippingPx) }
        }
    }

    fun syncBarsHiddenState(hidden: Boolean) = scrollController.syncBarsHiddenState(hidden)

    fun onNavigationReset(scrollY: Int = currentScrollYProvider()) =
        scrollController.onNavigationReset(scrollY)

    fun onGeckoScrollChanged(scrollY: Int) {
        if (scrollController.onGeckoScrollChanged(scrollY)) {
            canEnterPullThisGesture = false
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
                activePointerId = event.getPointerId(0)
                downRawX = event.rawX; downRawY = event.rawY; downLocalY = event.y
                handedOffAfterPull = false
                val currentScrollY = currentScrollYProvider()
                scrollController.onDown(rawY = event.rawY, currentScrollY = currentScrollY, eventTimeMs = event.eventTime)
                canEnterPullThisGesture = pullRefreshEnabled && currentScrollY <= 0 && !isBarsCurrentlyHidden
                isPullActive = false; sentCancelToChild = false; currentFraction = 0f
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                canEnterPullThisGesture = false
                scrollController.onPointerDown()
                if (isPullActive) resetPullState(notifyCancel = true)
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) {
                    val remainingIdx = if (event.actionIndex == 0) 1 else 0
                    if (remainingIdx < event.pointerCount) {
                        activePointerId = event.getPointerId(remainingIdx)
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (scrollController.isMultiTouchActive() || event.pointerCount > 1) {
                    canEnterPullThisGesture = false
                    if (isPullActive) resetPullState(notifyCancel = true)
                    return dispatchChildEvent(event, recordVelocity = false)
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

                val awaitingDetail = geckoView.session != null &&
                    geckoView.onTouchInputDetail != null &&
                    scrollController.shouldDeferPullForTouchDetail(event.eventTime, totalDy, touchSlop)
                if (canEnterPullThisGesture &&
                    !handedOffAfterPull &&
                    !awaitingDetail &&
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

                scrollController.onMove(event.rawY, totalDx, totalDy, currentScrollY)
                return dispatchChildEvent(event, recordVelocity = true)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val isCancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                canEnterPullThisGesture = false
                val velocityY = if (!isCancelled) {
                    velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocity)
                    val rawVy = velocityTracker?.yVelocity ?: 0f
                    val lastStep = scrollController.lastNonZeroBarStepDy
                    when {
                        lastStep < 0f -> rawVy.coerceAtMost(0f)
                        lastStep > 0f -> rawVy.coerceAtLeast(0f)
                        else -> rawVy
                    }
                } else {
                    0f
                }
                recycleVelocityTracker()

                if (pullRefreshEnabled && isPullActive) {
                    val trigger = !isCancelled && OrbitPullRefreshMath.shouldTriggerRefresh(currentFraction)
                    isPullActive = false; sentCancelToChild = false; handedOffAfterPull = false
                    currentFraction = 0f
                    scrollController.onUpOrCancelPointerReset()
                    scrollController.clearDragAfterPullTriggered()
                    if (trigger) pullRefreshCallbacks?.onPullTriggered() else pullRefreshCallbacks?.onPullCancelled()
                    chromeScrollCoordinator?.settleIfInterrupted()
                    return true
                }

                val handled = dispatchChildEvent(event, recordVelocity = false)
                handedOffAfterPull = false
                scrollController.onFinishGesture(event, currentScrollYProvider(), velocityY, isCancelled = isCancelled)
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
        scrollController.onPullHandoff(event.rawY)
        velocityTracker?.clear()
        velocityTracker?.addMovement(event)
        OrbitWebTouchHandoff.dispatchSyntheticDownAndMove(
            source = event,
            downTimeMs = handoffDownTimeMs,
            touchSlop = touchSlop,
            viewHeight = height
        ) { ev -> super.dispatchTouchEvent(ev) }
    }

    private fun dispatchChildEvent(event: MotionEvent, recordVelocity: Boolean): Boolean {
        if (handedOffAfterPull) {
            if (recordVelocity) velocityTracker?.addMovement(event)
            return OrbitWebTouchHandoff.dispatchAdjustedMove(
                event = event,
                downTimeMs = handoffDownTimeMs,
                handoffRawY = handoffRawY,
                handoffLocalY = handoffLocalY
            ) { super.dispatchTouchEvent(it) }
        }
        if (scrollController.isMultiTouchActive() || event.pointerCount > 1 || event.getPointerId(0) != activePointerId) {
            if (recordVelocity) velocityTracker?.addMovement(event)
            return super.dispatchTouchEvent(event)
        }
        return OrbitWebTouchHandoff.dispatchWithStationaryCompensation(
            source = event,
            downLocalY = downLocalY,
            downRawY = downRawY
        ) { compensated ->
            if (recordVelocity) velocityTracker?.addMovement(compensated)
            super.dispatchTouchEvent(compensated)
        }
    }

    private fun sendCancelToChild(source: MotionEvent) {
        sentCancelToChild = true
        OrbitWebTouchHandoff.sendCancel(source) { ev -> super.dispatchTouchEvent(ev) }
    }

    private fun resetPullState(notifyCancel: Boolean) {
        val wasActive = isPullActive || currentFraction > 0f
        isPullActive = false; sentCancelToChild = false; currentFraction = 0f
        if (notifyCancel && wasActive) pullRefreshCallbacks?.onPullCancelled()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun resetAllTouchTracking(notifyCancel: Boolean) {
        recycleVelocityTracker()
        canEnterPullThisGesture = false
        handedOffAfterPull = false
        scrollController.resetAll()
        resetPullState(notifyCancel = notifyCancel)
    }

    internal companion object {
        internal const val DYNAMIC_CLIPPING_MIN_STEP_DP = 16f

        internal fun shouldDispatchDynamicClipping(
            requestedClippingPx: Int,
            appliedClippingPx: Int,
            maxToolbarHeightPx: Int,
            minStepPx: Int
        ): Boolean {
            if (requestedClippingPx == appliedClippingPx) return false
            if (appliedClippingPx == Int.MIN_VALUE) return true
            val isSettledEndpoint = requestedClippingPx == 0 || requestedClippingPx == -maxToolbarHeightPx
            if (isSettledEndpoint) return true
            return abs(requestedClippingPx - appliedClippingPx) >= minStepPx.coerceAtLeast(1)
        }
    }
}
