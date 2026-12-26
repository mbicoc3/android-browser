package com.example.feature.browser.webview

import android.view.MotionEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.theme.OrbitMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

interface PullRefreshCallbacks {
    fun onPullProgress(fraction: Float)
    fun onPullTriggered()
    fun onPullCancelled()
}

object OrbitPullRefreshMath {
    /**
     * Converts raw downward drag distance into a damped fraction where 1.0f means ready to trigger.
     */
    fun computeDampedFraction(pullDeltaPx: Float, triggerThresholdPx: Float): Float {
        if (pullDeltaPx <= 0f || triggerThresholdPx <= 0f) return 0f
        val linear = pullDeltaPx / triggerThresholdPx
        return if (linear <= 1f) {
            linear
        } else {
            1f + ((linear - 1f) * 0.35f).coerceAtMost(0.45f)
        }
    }

    fun shouldTriggerRefresh(fraction: Float): Boolean = fraction >= 1f
}

internal object OrbitWebTouchHandoff {
    fun dispatchSyntheticDownAndMove(
        source: MotionEvent,
        downTimeMs: Long,
        touchSlop: Float,
        viewHeight: Int,
        dispatchSuper: (MotionEvent) -> Boolean
    ) {
        val maxY = (viewHeight - 1).coerceAtLeast(0).toFloat()
        val downY = (source.y + touchSlop + 1f).coerceIn(0f, maxY)
        val downEvent = MotionEvent.obtain(
            downTimeMs,
            downTimeMs,
            MotionEvent.ACTION_DOWN,
            source.x,
            downY,
            source.metaState
        )
        dispatchSuper(downEvent)
        downEvent.recycle()

        val moveEvent = MotionEvent.obtain(
            downTimeMs,
            source.eventTime,
            MotionEvent.ACTION_MOVE,
            source.x,
            source.y,
            source.metaState
        )
        dispatchSuper(moveEvent)
        moveEvent.recycle()
    }

    fun dispatchAdjustedMove(
        event: MotionEvent,
        downTimeMs: Long,
        handoffRawY: Float,
        handoffLocalY: Float,
        dispatchSuper: (MotionEvent) -> Boolean
    ): Boolean {
        val adjustedY = handoffLocalY + (event.rawY - handoffRawY)
        val adjusted = MotionEvent.obtain(
            downTimeMs,
            event.eventTime,
            event.actionMasked,
            event.x,
            adjustedY,
            event.metaState
        )
        val handled = dispatchSuper(adjusted)
        adjusted.recycle()
        return handled
    }

    fun sendCancel(source: MotionEvent, dispatchSuper: (MotionEvent) -> Boolean) {
        val cancelEvent = MotionEvent.obtain(source).apply {
            action = MotionEvent.ACTION_CANCEL
        }
        dispatchSuper(cancelEvent)
        cancelEvent.recycle()
    }

    /**
     * Keeps child pan/fling tracking 1:1 with raw finger motion even while the hosting viewport
     * translates vertically during dynamic toolbar transitions.
     */
    fun dispatchWithStationaryCompensation(
        source: MotionEvent,
        downLocalY: Float,
        downRawY: Float,
        dispatch: (MotionEvent) -> Boolean
    ): Boolean {
        val desiredLocalY = downLocalY + (source.rawY - downRawY)
        val correctionY = desiredLocalY - source.y
        if (abs(correctionY) < 0.5f) {
            return dispatch(source)
        }
        val compensated = MotionEvent.obtain(source)
        compensated.offsetLocation(0f, correctionY)
        return try {
            dispatch(compensated)
        } finally {
            compensated.recycle()
        }
    }
}

object OrbitScrollBarMath {
    /**
     * Computes whether scrolling gesture should toggle overlay toolbar/bottom-bar visibility.
     * Returns true to show bars, false to hide bars, or null when no state change is needed.
     */
    fun evaluateGestureTransition(
        accumDy: Float,
        currentlyHidden: Boolean,
        canScrollPage: Boolean,
        scrollY: Int,
        hideThresholdPx: Float,
        showThresholdPx: Float,
        topSafePx: Float
    ): Boolean? {
        if (!canScrollPage && scrollY <= topSafePx && accumDy >= 0f) {
            return if (currentlyHidden) true else null
        }
        if (scrollY <= topSafePx && accumDy > 0f) {
            return if (currentlyHidden) true else null
        }
        if (!currentlyHidden && accumDy <= -hideThresholdPx && canScrollPage) {
            return false
        }
        if (currentlyHidden && accumDy >= showThresholdPx) {
            return true
        }
        return null
    }

    /**
     * Computes updated bar visibility progress in [0f..1f] for continuous finger-linked scrubbing.
     */
    fun computeScrubbedProgress(
        currentProgress: Float,
        stepDyPx: Float,
        scrubDistancePx: Float
    ): Float {
        val range = scrubDistancePx.coerceAtLeast(1f)
        return (currentProgress + (stepDyPx / range)).coerceIn(0f, 1f)
    }

    /**
     * Resolves target visibility when finger lifts based on fling velocity and scrubbed progress.
     */
    fun resolveReleaseVisibility(
        currentProgress: Float,
        netDyPx: Float,
        velocityYPxPerSec: Float,
        scrollY: Int,
        topSafePx: Float,
        flingVelocityThresholdPx: Float
    ): Boolean {
        if (scrollY <= topSafePx && netDyPx >= 0f) {
            return true
        }
        if (velocityYPxPerSec <= -flingVelocityThresholdPx) {
            return false
        }
        if (velocityYPxPerSec >= flingVelocityThresholdPx) {
            return true
        }
        return when {
            netDyPx < 0f -> currentProgress >= 0.72f
            netDyPx > 0f -> currentProgress >= 0.28f
            else -> currentProgress >= 0.5f
        }
    }

    /**
     * Evaluates compositor momentum fling scroll updates (while finger is lifted) to hide bars
     * on sustained downward flings and reveal them on upward flings or upon reaching page top.
     */
    fun computeFlingTransition(
        deltaAccumPx: Int,
        currentlyHidden: Boolean,
        scrollY: Int,
        prevScrollY: Int,
        topSafePx: Float,
        hideDeltaPx: Float,
        showDeltaPx: Float
    ): Boolean? {
        if (currentlyHidden && scrollY <= topSafePx && (scrollY < prevScrollY || prevScrollY > topSafePx)) {
            return true
        }
        if (!currentlyHidden && deltaAccumPx >= hideDeltaPx && scrollY > topSafePx * 3f) {
            return false
        }
        if (currentlyHidden && deltaAccumPx <= -showDeltaPx) {
            return true
        }
        return null
    }
}

/**
 * Coordinates finger-scrubbed and compositor-driven chrome bar transitions while keeping viewport
 * surface dimensions stable during active scrolling.
 */
@Stable
class WebChromeScrollCoordinator(
    initialTopBarPx: Float,
    initialBottomBarPx: Float,
    private val scope: CoroutineScope
) {
    var topHeaderHeightPx by mutableFloatStateOf(initialTopBarPx.coerceAtLeast(1f))
        internal set

    var bottomChromeHeightPx by mutableFloatStateOf(initialBottomBarPx.coerceAtLeast(1f))
        internal set

    var overlayProgress by mutableFloatStateOf(1f)
        private set

    var isScrubbing by mutableStateOf(false)
        private set

    private var _overlayBarsVisible by mutableStateOf(true)
    val overlayBarsVisible: Boolean
        get() = _overlayBarsVisible

    var barsDockedInLayout by mutableStateOf(true)
        private set

    private var overlayAnimJob: Job? = null
    private var overlayTarget = 1f
    private val overlayAnimatable = Animatable(1f)

    private val animSpec = tween<Float>(
        durationMillis = OrbitMotion.StandardMs,
        easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    )

    fun updateMeasuredSizes(topPx: Int, bottomPx: Int) {
        if (topPx > 0) {
            topHeaderHeightPx = topPx.toFloat()
        }
        if (bottomPx > 0) {
            bottomChromeHeightPx = bottomPx.toFloat()
        }
    }

    fun beginScrub() {
        overlayAnimJob?.cancel()
        isScrubbing = true
    }

    fun scrubBy(stepDyPx: Float, scrubDistancePx: Float): Float {
        overlayAnimJob?.cancel()
        isScrubbing = true
        val next = OrbitScrollBarMath.computeScrubbedProgress(
            currentProgress = overlayProgress,
            stepDyPx = stepDyPx,
            scrubDistancePx = scrubDistancePx
        )
        overlayProgress = next
        if (next <= 0.001f) {
            overlayProgress = 0f
            _overlayBarsVisible = false
            overlayTarget = 0f
            barsDockedInLayout = false
        } else if (next >= 0.999f) {
            overlayProgress = 1f
            _overlayBarsVisible = true
            overlayTarget = 1f
            barsDockedInLayout = true
        }
        return overlayProgress
    }

    fun finishScrub(visible: Boolean) {
        isScrubbing = false
        setOverlayBarsVisible(visible = visible, dockImmediatelyIfShown = visible)
    }

    fun settleIfInterrupted() {
        if (!isScrubbing && overlayAnimJob?.isActive != true) {
            val target = if (_overlayBarsVisible) 1f else 0f
            if (kotlin.math.abs(overlayProgress - target) > 0.001f) {
                setOverlayBarsVisible(_overlayBarsVisible, dockImmediatelyIfShown = _overlayBarsVisible)
            }
        }
    }

    fun setOverlayBarsVisible(visible: Boolean, dockImmediatelyIfShown: Boolean = true) {
        isScrubbing = false
        val target = if (visible) 1f else 0f
        if (!visible) {
            barsDockedInLayout = false
        } else if (dockImmediatelyIfShown) {
            barsDockedInLayout = true
        }
        val settledAtTarget = kotlin.math.abs(overlayProgress - target) <= 0.001f
        if (_overlayBarsVisible == visible &&
            overlayTarget == target &&
            (overlayAnimJob?.isActive == true || settledAtTarget)
        ) {
            if (settledAtTarget && overlayProgress != target) {
                overlayProgress = target
            }
            if (visible && !barsDockedInLayout && (dockImmediatelyIfShown || overlayProgress >= 0.99f)) {
                barsDockedInLayout = true
            }
            return
        }
        _overlayBarsVisible = visible
        overlayTarget = target
        overlayAnimJob?.cancel()
        val start = overlayProgress
        if (kotlin.math.abs(start - target) <= 0.001f) {
            overlayProgress = target
            barsDockedInLayout = visible
            return
        }
        overlayAnimJob = scope.launch {
            overlayAnimatable.snapTo(start)
            overlayAnimatable.animateTo(target, animSpec) {
                overlayProgress = value
            }
            if (overlayTarget == target) {
                overlayProgress = target
                barsDockedInLayout = visible
            }
        }
    }

    fun stopAnimations() {
        overlayAnimJob?.cancel()
    }

    fun resetShown(animate: Boolean = false) {
        isScrubbing = false
        _overlayBarsVisible = true
        overlayTarget = 1f
        barsDockedInLayout = true
        if (animate && overlayProgress < 0.99f) {
            overlayAnimJob?.cancel()
            val start = overlayProgress
            overlayAnimJob = scope.launch {
                overlayAnimatable.snapTo(start)
                overlayAnimatable.animateTo(1f, animSpec) {
                    overlayProgress = value
                }
                if (overlayTarget == 1f) {
                    overlayProgress = 1f
                }
            }
        } else {
            overlayAnimJob?.cancel()
            overlayProgress = 1f
        }
    }
}

@Composable
fun OrbitWebPullRefreshOverlay(
    pullFraction: Float,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier
) {
    val visible = isRefreshing || pullFraction > 0.04f
    val clampedProgress = pullFraction.coerceIn(0f, 1.45f)
    val offsetY = if (isRefreshing) 16.dp else (clampedProgress * 44f).dp

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + scaleIn(initialScale = 0.7f),
            exit = fadeOut() + scaleOut(targetScale = 0.7f)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = com.example.core.ui.theme.OrbitElevations.None,
                shadowElevation = com.example.core.ui.theme.OrbitElevations.Popup,
                border = androidx.compose.foundation.BorderStroke(
                    com.example.core.ui.theme.OrbitBorders.Hairline,
                    MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .padding(top = 8.dp)
                    .offset { IntOffset(0, offsetY.roundToPx()) }
                    .size(42.dp)
                    .testTag("web_pull_refresh_indicator")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.4.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        val ready = OrbitPullRefreshMath.shouldTriggerRefresh(clampedProgress)
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.action_reload),
                            tint = if (ready) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                    alpha = (0.45f + clampedProgress * 0.55f).coerceIn(0.45f, 1f)
                                )
                            },
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer { rotationZ = clampedProgress * 260f }
                        )
                    }
                }
            }
        }
    }
}
