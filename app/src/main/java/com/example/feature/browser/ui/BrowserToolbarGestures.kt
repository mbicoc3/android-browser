package com.example.feature.browser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Handles horizontal swipe-to-switch-tab and downward swipe-to-open-tabs-grid gestures on the
 * omnibox search pill without interfering with unfocused taps or focused text editing.
 */
internal fun Modifier.omniboxPillSwipeGestures(
    pillOffsetX: Animatable<Float, AnimationVector1D>,
    pillScope: CoroutineScope,
    haptic: HapticFeedback,
    isBlockedProvider: () -> Boolean,
    canSwitchTabProvider: () -> Boolean = { true },
    onOpenTabs: () -> Unit,
    onSwitchTab: (Int) -> Unit
): Modifier = pointerInput(Unit) {
    val touchSlop = viewConfiguration.touchSlop
    val horizThreshold = 28.dp.toPx()
    val flickMinDrag = 14.dp.toPx()
    val flickVelocityPx = 320.dp.toPx()
    val downThreshold = 24.dp.toPx()
    val maxSlidePx = 12.dp.toPx()
    val settleSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 560f)
    val velocityTracker = VelocityTracker()
    var pillAnimJob: Job? = null

    fun animatePillToZero() {
        pillAnimJob?.cancel()
        pillAnimJob = pillScope.launch { pillOffsetX.animateTo(0f, settleSpring) }
    }

    fun snapPillTo(offsetPx: Float) {
        pillAnimJob?.cancel()
        pillAnimJob = pillScope.launch { pillOffsetX.snapTo(offsetPx) }
    }

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (isBlockedProvider()) return@awaitEachGesture
        velocityTracker.resetTracking()
        velocityTracker.addPosition(down.uptimeMillis, down.position)
        var trackingHoriz = false
        var switched = false
        var shouldDrain = false
        try {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } > 1) {
                    shouldDrain = true
                    if (trackingHoriz) animatePillToZero()
                    break
                }
                val change = event.changes.firstOrNull { it.id == down.id }
                    ?: event.changes.firstOrNull()
                if (change == null || change.isConsumed) {
                    if (trackingHoriz) animatePillToZero()
                    break
                }
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (!change.pressed) {
                    val velocity = velocityTracker.calculateVelocity()
                    val vx = velocity.x
                    val canSwitch = canSwitchTabProvider()
                    val matchesHoriz = trackingHoriz || abs(dx) > abs(dy) * 1.25f
                    if (!switched && canSwitch && matchesHoriz &&
                        (abs(dx) >= horizThreshold ||
                            (abs(dx) >= flickMinDrag && abs(vx) >= flickVelocityPx && (dx * vx) > 0f))
                    ) {
                        switched = true
                        change.consume()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSwitchTab(if (dx < 0f) 1 else -1)
                    } else if (!trackingHoriz && dy >= downThreshold && abs(dy) > abs(dx) * 1.2f) {
                        change.consume()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onOpenTabs()
                    }
                    if (trackingHoriz) animatePillToZero()
                    break
                }
                if (!trackingHoriz && dy >= downThreshold && abs(dy) > abs(dx) * 1.2f) {
                    change.consume()
                    shouldDrain = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onOpenTabs()
                    break
                }
                if (!trackingHoriz && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.25f) {
                    trackingHoriz = true
                }
                if (trackingHoriz) {
                    change.consume()
                    val canSwitch = canSwitchTabProvider()
                    val visualLimit = if (canSwitch) maxSlidePx else maxSlidePx * 0.35f
                    snapPillTo((dx * 0.35f).coerceIn(-visualLimit, visualLimit))
                    if (canSwitch && abs(dx) >= horizThreshold) {
                        switched = true
                        shouldDrain = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSwitchTab(if (dx < 0f) 1 else -1)
                        animatePillToZero()
                        break
                    }
                }
            }
        } finally {
            if (!switched && pillOffsetX.value != 0f) {
                animatePillToZero()
            }
        }
        if (shouldDrain) {
            while (true) {
                val drain = awaitPointerEvent()
                drain.changes.forEach { it.consume() }
                if (drain.changes.none { it.pressed }) break
            }
        }
    }
}
