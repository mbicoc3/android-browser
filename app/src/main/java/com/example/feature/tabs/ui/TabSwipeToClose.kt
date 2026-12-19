package com.example.feature.tabs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.core.ui.theme.OrbitMotion
import com.example.R
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

private const val SWIPE_DISMISS_FRACTION = 0.40f
private const val SWIPE_DIRECTION_LOCK_RATIO = 1.25f
private const val HYSTERESIS_RESET_FACTOR = 0.85f

/**
 * GPU-accelerated horizontal swipe-to-close container for tab cards and tab list rows.
 *
 * Yields cleanly to parent vertical scrolling in grids, lists, and bottom sheets, locks onto
 * horizontal drags only past touch slop, supports high-velocity flicks as well as reverse-flick
 * cancellation, and avoids overdraw by composing its reveal backdrop only while dragging.
 */
@Composable
internal fun TabSwipeToCloseContainer(
    itemKey: String,
    shape: Shape,
    enabled: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    compactBackdrop: Boolean = false,
    content: @Composable () -> Unit
) {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentEnabled by rememberUpdatedState(enabled)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val offsetX = remember(itemKey) { Animatable(0f) }
    var containerWidthPx by remember { mutableIntStateOf(0) }
    var isDismissed by remember(itemKey) { mutableStateOf(false) }

    val flickVelocityPx = with(density) { 620.dp.toPx() }
    val minFlickDistancePx = with(density) { 28.dp.toPx() }
    val reverseCancelVelocityPx = with(density) { 150.dp.toPx() }

    val isSwiping by remember(itemKey) {
        derivedStateOf { abs(offsetX.value) > 1.5f }
    }

    Box(
        modifier = modifier
            .clip(shape)
            .onSizeChanged { size ->
                if (size.width > 0) containerWidthPx = size.width
            }
            .pointerInput(itemKey, flickVelocityPx, minFlickDistancePx, reverseCancelVelocityPx) {
                val touchSlop = viewConfiguration.touchSlop
                val settleSpring = spring<Float>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
                val velocityTracker = VelocityTracker()

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEnabled || isDismissed) return@awaitEachGesture

                    velocityTracker.resetTracking()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var trackingHoriz = false
                    var crossedThreshold = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()

                            if (change == null || !change.pressed) {
                                if (trackingHoriz && !isDismissed) {
                                    val widthPx = (if (containerWidthPx > 0) containerWidthPx else size.width)
                                        .coerceAtLeast(1)
                                    val thresholdPx = widthPx * SWIPE_DISMISS_FRACTION
                                    val current = offsetX.value
                                    val vx = velocityTracker.calculateVelocity().x

                                    val flingingBack = (current > 0f && vx < -reverseCancelVelocityPx) ||
                                        (current < 0f && vx > reverseCancelVelocityPx)
                                    val distanceCommit = abs(current) >= thresholdPx && !flingingBack
                                    val flickCommit = abs(vx) >= flickVelocityPx &&
                                        abs(current) >= minFlickDistancePx &&
                                        current * vx > 0f

                                    if (distanceCommit || flickCommit) {
                                        val direction = if (abs(current) > 1f) current else vx
                                        val targetX = if (direction >= 0f) {
                                            widthPx * 1.12f
                                        } else {
                                            -widthPx * 1.12f
                                        }
                                        isDismissed = true
                                        scope.launch {
                                            offsetX.animateTo(
                                                targetValue = targetX,
                                                animationSpec = tween(
                                                    durationMillis = OrbitMotion.FastMs,
                                                    easing = FastOutSlowInEasing
                                                )
                                            )
                                            currentOnDismiss()
                                        }
                                    } else {
                                        scope.launch { offsetX.animateTo(0f, settleSpring) }
                                    }
                                } else if (offsetX.value != 0f && !isDismissed) {
                                    scope.launch { offsetX.animateTo(0f, settleSpring) }
                                }
                                break
                            }

                            if (!currentEnabled) {
                                if (trackingHoriz || offsetX.value != 0f) {
                                    scope.launch { offsetX.animateTo(0f, settleSpring) }
                                }
                                break
                            }

                            if (!trackingHoriz && change.isConsumed) {
                                break
                            }

                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val totalDx = change.position.x - down.position.x
                            val totalDy = change.position.y - down.position.y

                            if (!trackingHoriz) {
                                if (abs(totalDy) > touchSlop && abs(totalDy) >= abs(totalDx)) {
                                    // Yield cleanly to parent LazyVerticalGrid / LazyColumn / sheet scroll.
                                    break
                                }
                                if (abs(totalDx) > touchSlop &&
                                    abs(totalDx) > abs(totalDy) * SWIPE_DIRECTION_LOCK_RATIO
                                ) {
                                    trackingHoriz = true
                                    change.consume()
                                }
                            } else {
                                change.consume()
                                val widthPx = (if (containerWidthPx > 0) containerWidthPx else size.width)
                                    .coerceAtLeast(1)
                                val thresholdPx = widthPx * SWIPE_DISMISS_FRACTION
                                val maxDrag = widthPx * 1.15f
                                val clamped = totalDx.coerceIn(-maxDrag, maxDrag)
                                scope.launch { offsetX.snapTo(clamped) }

                                val absOffset = abs(clamped)
                                if (!crossedThreshold && absOffset >= thresholdPx) {
                                    crossedThreshold = true
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                } else if (crossedThreshold && absOffset < thresholdPx * HYSTERESIS_RESET_FACTOR) {
                                    crossedThreshold = false
                                }
                            }
                        }
                    } catch (_: CancellationException) {
                        if (trackingHoriz && !isDismissed) {
                            scope.launch { offsetX.animateTo(0f, settleSpring) }
                        }
                    }
                }
            }
    ) {
        if (isSwiping) {
            SwipeCloseRevealBackdrop(
                offsetPx = offsetX.value,
                widthPx = containerWidthPx,
                compact = compactBackdrop,
                modifier = Modifier
                    .matchParentSize()
                    .testTag("tab_swipe_backdrop_$itemKey")
            )
        }

        Box(
            modifier = Modifier.graphicsLayer {
                val safeWidth = containerWidthPx.coerceAtLeast(1).toFloat()
                val tx = offsetX.value
                val thresholdPx = safeWidth * SWIPE_DISMISS_FRACTION
                val progress = (abs(tx) / thresholdPx).coerceIn(0f, 1.3f)
                translationX = tx
                alpha = (1f - (abs(tx) / (safeWidth * 1.15f)) * 0.55f).coerceIn(0.22f, 1f)
                rotationZ = ((tx / safeWidth) * 3.2f).coerceIn(-3.5f, 3.5f)
                val scale = (1f - progress * 0.022f).coerceIn(0.96f, 1f)
                scaleX = scale
                scaleY = scale
            }
        ) {
            content()
        }
    }
}

@Composable
private fun SwipeCloseRevealBackdrop(
    offsetPx: Float,
    widthPx: Int,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val safeWidth = widthPx.coerceAtLeast(1).toFloat()
    val progress = (abs(offsetPx) / (safeWidth * SWIPE_DISMISS_FRACTION)).coerceIn(0f, 1f)
    val pastThreshold = progress >= 1f
    val swipingRight = offsetPx >= 0f

    val bgAlpha = (0.45f + progress * 0.55f).coerceIn(0.45f, 1f)
    val badgeScale = (0.78f + progress * 0.28f).coerceIn(0.78f, 1.08f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = bgAlpha))
            .padding(horizontal = if (compact) 14.dp else 18.dp),
        contentAlignment = if (swipingRight) Alignment.CenterStart else Alignment.CenterEnd
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = CircleShape,
                color = if (pastThreshold) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                },
                modifier = Modifier
                    .size(if (compact) 34.dp else 40.dp)
                    .graphicsLayer {
                        scaleX = badgeScale
                        scaleY = badgeScale
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = if (pastThreshold) {
                            MaterialTheme.colorScheme.onError
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.size(if (compact) 18.dp else 20.dp)
                    )
                }
            }
        }
    }
}
