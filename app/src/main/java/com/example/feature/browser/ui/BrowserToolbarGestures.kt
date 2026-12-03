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
    onOpenTabs: () -> Unit,
    onSwitchTab: (Int) -> Unit
): Modifier = pointerInput(Unit) {
    val touchSlop = viewConfiguration.touchSlop
    val horizThreshold = 28.dp.toPx()
    val downThreshold = 24.dp.toPx()
    val maxSlidePx = 12.dp.toPx()
    val settleSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 560f)
    val velocityTracker = VelocityTracker()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (isBlockedProvider()) return@awaitEachGesture
        velocityTracker.resetTracking()
        velocityTracker.addPosition(down.uptimeMillis, down.position)
        var trackingHoriz = false
        var switched = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id }
                ?: event.changes.firstOrNull()
            if (change == null || !change.pressed || change.isConsumed) {
                if (trackingHoriz && !switched && change != null) {
                    val dx = change.position.x - down.position.x
                    val vx = velocityTracker.calculateVelocity().x
                    if (abs(dx) >= 14.dp.toPx() && abs(vx) >= 320.dp.toPx()) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSwitchTab(if (dx < 0f) 1 else -1)
                    }
                }
                if (trackingHoriz) {
                    pillScope.launch { pillOffsetX.animateTo(0f, settleSpring) }
                }
                break
            }
            velocityTracker.addPosition(change.uptimeMillis, change.position)
            val dx = change.position.x - down.position.x
            val dy = change.position.y - down.position.y
            if (!trackingHoriz && dy >= downThreshold && abs(dy) > abs(dx) * 1.2f) {
                change.consume()
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onOpenTabs()
                break
            }
            if (!trackingHoriz && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.25f) {
                trackingHoriz = true
            }
            if (trackingHoriz) {
                change.consume()
                pillScope.launch {
                    pillOffsetX.snapTo((dx * 0.35f).coerceIn(-maxSlidePx, maxSlidePx))
                }
                if (abs(dx) >= horizThreshold) {
                    switched = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSwitchTab(if (dx < 0f) 1 else -1)
                    pillScope.launch { pillOffsetX.animateTo(0f, settleSpring) }
                    break
                }
            }
        }
    }
}
