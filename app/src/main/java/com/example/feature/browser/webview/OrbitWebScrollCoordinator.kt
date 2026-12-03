package com.example.feature.browser.webview

import android.view.MotionEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
        if (!canScrollPage && scrollY <= topSafePx) {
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
}

/**
 * Coordinates 1:1 finger-tracked top-header collapse/reveal at `scrollY == 0` and GPU-composited
 * overlay chrome slides mid-page (`scrollY > 0`) so [OrbitPullRefreshWebView] never shifts or
 * resizes underneath the user's finger during active page scrolling.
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

    var headerSpacerPx by mutableFloatStateOf(initialTopBarPx.coerceAtLeast(0f))
        private set

    var overlayProgress by mutableFloatStateOf(1f)
        private set

    private var _overlayBarsVisible by mutableStateOf(true)
    val overlayBarsVisible: Boolean
        get() = _overlayBarsVisible

    private var headerAnimJob: Job? = null
    private var overlayAnimJob: Job? = null
    private var headerTargetPx = initialTopBarPx.coerceAtLeast(0f)
    private var overlayTarget = 1f

    private val animSpec = tween<Float>(durationMillis = 180, easing = FastOutSlowInEasing)

    fun updateMeasuredSizes(topPx: Int, bottomPx: Int) {
        if (topPx > 0) {
            val prevTop = topHeaderHeightPx
            val nextTop = topPx.toFloat()
            val wasFullyExpanded = headerSpacerPx >= (prevTop - 1f)
            topHeaderHeightPx = nextTop
            if (wasFullyExpanded && headerAnimJob?.isActive != true) {
                headerSpacerPx = nextTop
                headerTargetPx = nextTop
            }
        }
        if (bottomPx > 0) {
            bottomChromeHeightPx = bottomPx.toFloat()
        }
    }

    fun snapHeaderSpacer(nextSpacerPx: Float) {
        headerAnimJob?.cancel()
        overlayAnimJob?.cancel()
        val clamped = nextSpacerPx.coerceIn(0f, topHeaderHeightPx)
        val fraction = (clamped / topHeaderHeightPx).coerceIn(0f, 1f)
        headerSpacerPx = clamped
        headerTargetPx = clamped
        overlayProgress = fraction
        overlayTarget = fraction
        _overlayBarsVisible = fraction > 0.05f
    }

    fun snapExpandHeaderOnly(nextSpacerPx: Float) {
        headerAnimJob?.cancel()
        val clamped = nextSpacerPx.coerceIn(0f, topHeaderHeightPx)
        val fraction = (clamped / topHeaderHeightPx).coerceIn(0f, 1f)
        headerSpacerPx = clamped
        headerTargetPx = clamped
        if (fraction > overlayProgress) {
            overlayAnimJob?.cancel()
            overlayProgress = fraction
            overlayTarget = fraction
            _overlayBarsVisible = true
        }
    }

    fun settleHeaderAtTop(expand: Boolean) {
        val targetSpacer = if (expand) topHeaderHeightPx else 0f
        val targetOverlay = if (expand) 1f else 0f
        animateHeaderTo(targetSpacer)
        setOverlayBarsVisible(expand)
        if (!expand) {
            overlayTarget = targetOverlay
        }
    }

    fun setOverlayBarsVisible(visible: Boolean) {
        val target = if (visible) 1f else 0f
        if (_overlayBarsVisible == visible &&
            (overlayTarget == target && (overlayAnimJob?.isActive == true || overlayProgress == target))
        ) {
            return
        }
        _overlayBarsVisible = visible
        overlayTarget = target
        overlayAnimJob?.cancel()
        val start = overlayProgress
        if (start == target) return
        overlayAnimJob = scope.launch {
            Animatable(start).animateTo(target, animSpec) {
                overlayProgress = value
            }
        }
    }

    fun stopAnimations() {
        headerAnimJob?.cancel()
        overlayAnimJob?.cancel()
    }

    fun resetShown(animate: Boolean = false, expandHeaderSpacer: Boolean = true) {
        _overlayBarsVisible = true
        val targetHeader = if (expandHeaderSpacer) topHeaderHeightPx else 0f
        if (animate) {
            animateHeaderTo(targetHeader)
            setOverlayBarsVisible(true)
        } else {
            headerAnimJob?.cancel()
            overlayAnimJob?.cancel()
            headerSpacerPx = targetHeader
            headerTargetPx = targetHeader
            overlayProgress = 1f
            overlayTarget = 1f
        }
    }

    private fun animateHeaderTo(targetPx: Float) {
        val clamped = targetPx.coerceIn(0f, topHeaderHeightPx)
        if (headerTargetPx == clamped && (headerAnimJob?.isActive == true || headerSpacerPx == clamped)) {
            return
        }
        headerTargetPx = clamped
        headerAnimJob?.cancel()
        val start = headerSpacerPx
        if (start == clamped) return
        headerAnimJob = scope.launch {
            Animatable(start).animateTo(clamped, animSpec) {
                headerSpacerPx = value
            }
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
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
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
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        val ready = OrbitPullRefreshMath.shouldTriggerRefresh(clampedProgress)
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.action_reload),
                            tint = if (ready) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                    alpha = (0.45f + clampedProgress * 0.55f).coerceIn(0.45f, 1f)
                                )
                            },
                            modifier = Modifier
                                .size(22.dp)
                                .rotate(clampedProgress * 260f)
                        )
                    }
                }
            }
        }
    }
}
