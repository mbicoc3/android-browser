package com.example.feature.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTextStyles
import com.example.feature.browser.model.MiniBrowserHeightMode
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val MINI_RESIZE_MIN_FRACTION = 0.28f
internal const val MINI_RESIZE_MAX_FRACTION = 0.90f
private const val MINI_RESIZE_SNAP_TOLERANCE = 0.045f
private const val MINI_RESIZE_FLING_VELOCITY_PX = 1050f

internal sealed interface MiniResizeReleaseResult {
    data class SnapPreset(val mode: MiniBrowserHeightMode) : MiniResizeReleaseResult
    data class KeepCustom(val fraction: Float, val nearestMode: MiniBrowserHeightMode) : MiniResizeReleaseResult
    data object Minimize : MiniResizeReleaseResult
}

internal fun resolveNearestMiniHeightMode(fraction: Float): MiniBrowserHeightMode =
    MiniBrowserHeightMode.entries.minByOrNull { abs(it.viewportFraction - fraction) }
        ?: MiniBrowserHeightMode.COMPACT

internal fun resolveMiniBrowserHeightRelease(
    fraction: Float,
    velocityY: Float,
    canMinimize: Boolean
): MiniResizeReleaseResult {
    val clamped = fraction.coerceIn(MINI_RESIZE_MIN_FRACTION, MINI_RESIZE_MAX_FRACTION)
    val sortedModes = MiniBrowserHeightMode.entries.sortedBy { it.viewportFraction }

    // Fast upward fling -> step up to next taller preset
    if (velocityY < -MINI_RESIZE_FLING_VELOCITY_PX) {
        val nextUp = sortedModes.firstOrNull { it.viewportFraction > clamped + 0.02f }
            ?: sortedModes.last()
        return MiniResizeReleaseResult.SnapPreset(nextUp)
    }

    // Fast downward fling -> step down or dismiss when already near bottom
    if (velocityY > MINI_RESIZE_FLING_VELOCITY_PX) {
        if (canMinimize && clamped <= MiniBrowserHeightMode.COMPACT.viewportFraction + 0.08f) {
            return MiniResizeReleaseResult.Minimize
        }
        val nextDown = sortedModes.lastOrNull { it.viewportFraction < clamped - 0.02f }
            ?: sortedModes.first()
        return MiniResizeReleaseResult.SnapPreset(nextDown)
    }

    // Dragged clearly below compact threshold in modal mode -> minimize cleanly
    if (canMinimize && clamped < MiniBrowserHeightMode.COMPACT.viewportFraction - 0.13f) {
        return MiniResizeReleaseResult.Minimize
    }

    // Magnetic snap near canonical heights; otherwise keep exact custom height
    val nearest = resolveNearestMiniHeightMode(clamped)
    return if (abs(nearest.viewportFraction - clamped) <= MINI_RESIZE_SNAP_TOLERANCE) {
        MiniResizeReleaseResult.SnapPreset(nearest)
    } else {
        MiniResizeReleaseResult.KeepCustom(fraction = clamped, nearestMode = nearest)
    }
}

internal fun didCrossMiniHeightPreset(previousFraction: Float, nextFraction: Float): Boolean {
    return MiniBrowserHeightMode.entries.any { mode ->
        val preset = mode.viewportFraction
        (previousFraction < preset && nextFraction >= preset) ||
            (previousFraction > preset && nextFraction <= preset)
    }
}

@Stable
internal class MiniBrowserResizeController(
    private val density: Density,
    private val haptics: HapticFeedback,
    private val heightModeProvider: () -> MiniBrowserHeightMode,
    private val canMinimizeProvider: () -> Boolean,
    private val onSelectHeightModeProvider: () -> (MiniBrowserHeightMode) -> Unit,
    private val onToggleHeightProvider: () -> () -> Unit,
    private val onMinimizeProvider: () -> () -> Unit
) {
    var customFraction by mutableStateOf<Float?>(null)
        private set
    var isDragging by mutableStateOf(false)
        private set
    var containerMaxHeightPx by mutableFloatStateOf(with(density) { 640.dp.toPx() })
        private set

    val effectiveFraction: Float
        get() = (customFraction ?: heightModeProvider().viewportFraction)
            .coerceIn(MINI_RESIZE_MIN_FRACTION, MINI_RESIZE_MAX_FRACTION)

    fun updateAvailableHeight(heightPx: Float) {
        if (heightPx > 0f && !isDragging) {
            containerMaxHeightPx = heightPx
        }
    }

    fun selectPreset(mode: MiniBrowserHeightMode) {
        customFraction = null
        onSelectHeightModeProvider()(mode)
    }

    fun togglePreset() {
        customFraction = null
        onToggleHeightProvider()()
    }

    fun onDragStart() {
        isDragging = true
    }

    fun onDragDeltaPx(deltaPx: Float) {
        val minAvailablePx = with(density) { 320.dp.toPx() }
        val availablePx = containerMaxHeightPx.coerceAtLeast(minAvailablePx)
        val previous = effectiveFraction
        val next = (previous - (deltaPx / availablePx))
            .coerceIn(MINI_RESIZE_MIN_FRACTION, MINI_RESIZE_MAX_FRACTION)
        if (didCrossMiniHeightPreset(previous, next)) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        customFraction = next
    }

    fun onDragEnd(velocityY: Float) {
        val finalFraction = effectiveFraction
        isDragging = false
        when (
            val result = resolveMiniBrowserHeightRelease(
                fraction = finalFraction,
                velocityY = velocityY,
                canMinimize = canMinimizeProvider()
            )
        ) {
            MiniResizeReleaseResult.Minimize -> {
                customFraction = null
                onMinimizeProvider()()
            }
            is MiniResizeReleaseResult.SnapPreset -> {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                customFraction = null
                onSelectHeightModeProvider()(result.mode)
            }
            is MiniResizeReleaseResult.KeepCustom -> {
                customFraction = result.fraction
            }
        }
    }

    fun onDragCancel() {
        isDragging = false
    }
}

@Composable
internal fun rememberMiniBrowserResizeController(
    heightMode: MiniBrowserHeightMode,
    canMinimize: Boolean,
    onSelectHeightMode: (MiniBrowserHeightMode) -> Unit,
    onToggleHeight: () -> Unit,
    onMinimize: () -> Unit
): MiniBrowserResizeController {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val latestMode by rememberUpdatedState(heightMode)
    val latestCanMinimize by rememberUpdatedState(canMinimize)
    val latestSelect by rememberUpdatedState(onSelectHeightMode)
    val latestToggle by rememberUpdatedState(onToggleHeight)
    val latestMinimize by rememberUpdatedState(onMinimize)
    return remember(density, haptics) {
        MiniBrowserResizeController(
            density = density,
            haptics = haptics,
            heightModeProvider = { latestMode },
            canMinimizeProvider = { latestCanMinimize },
            onSelectHeightModeProvider = { latestSelect },
            onToggleHeightProvider = { latestToggle },
            onMinimizeProvider = { latestMinimize }
        )
    }
}

@Composable
internal fun MiniBrowserResizeHandle(
    controller: MiniBrowserResizeController,
    accentColor: Color,
    isPinnedDock: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = rememberOrbitSurfacePalette()
    val haptics = LocalHapticFeedback.current
    val handleDesc = stringResource(R.string.mini_browser_resize_handle_desc)

    val pillWidth by animateDpAsState(
        targetValue = if (controller.isDragging) 54.dp else OrbitSizes.DragHandleWidth,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "mini_handle_width"
    )
    val pillColor by animateColorAsState(
        targetValue = when {
            controller.isDragging -> accentColor
            isPinnedDock -> accentColor.copy(alpha = 0.48f)
            else -> palette.handle
        },
        label = "mini_handle_color"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = handleDesc }
            .pointerInput(controller) {
                val velocityTracker = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = {
                        velocityTracker.resetTracking()
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        controller.onDragStart()
                    },
                    onDragEnd = {
                        val velocityY = velocityTracker.calculateVelocity().y
                        controller.onDragEnd(velocityY)
                    },
                    onDragCancel = {
                        velocityTracker.resetTracking()
                        controller.onDragCancel()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        controller.onDragDeltaPx(dragAmount)
                    }
                )
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    controller.togglePreset()
                }
            )
            .padding(top = 10.dp, bottom = 8.dp)
            .testTag("mini_browser_resize_handle"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = pillWidth, height = OrbitSizes.DragHandleHeight)
                .clip(CircleShape)
                .background(pillColor)
        )
        AnimatedVisibility(
            visible = controller.isDragging,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            val percent = (controller.effectiveFraction * 100f).roundToInt()
            Surface(
                shape = CircleShape,
                color = palette.panel,
                border = BorderStroke(OrbitBorders.Hairline, palette.hairline)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "$percent%",
                        style = OrbitTextStyles.MicroBadge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

/**
 * Computes the layout height given to the inner web viewport while the Mini Browser sheet
 * container animates or drags 1:1 with the finger:
 * - Shrinking keeps the inner viewport pinned and GPU-clipped (zero per-frame Gecko reflow).
 * - Dragging taller steps in 48.dp increments so there is never a blank strip while minimizing reflows.
 * - Preset expansions snap the inner viewport once while the clipped container springs open.
 */
internal fun resolveMiniViewportLayoutHeightDp(
    targetHeightDp: Float,
    displayHeightDp: Float,
    anchorHeightDp: Float,
    maxCapDp: Float,
    isDragging: Boolean,
    dragStepDp: Float = 48f
): Float {
    val safeMax = maxCapDp.coerceAtLeast(200f)
    val safeTarget = targetHeightDp.coerceIn(200f, safeMax)
    val safeDisplay = displayHeightDp.coerceIn(200f, safeMax)
    if (isDragging) {
        val safeAnchor = anchorHeightDp.coerceIn(200f, safeMax)
        if (safeDisplay <= safeAnchor) return safeAnchor
        val step = dragStepDp.coerceAtLeast(16f)
        val delta = safeDisplay - safeAnchor
        val stepped = safeAnchor + kotlin.math.ceil(delta / step) * step
        return stepped.coerceIn(safeDisplay, safeMax)
    }
    return maxOf(safeTarget, safeDisplay).coerceIn(200f, safeMax)
}
