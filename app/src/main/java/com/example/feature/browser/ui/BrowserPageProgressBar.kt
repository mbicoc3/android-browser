package com.example.feature.browser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.core.ui.theme.OrbitMotion

/**
 * Computes the monotonic target fraction for the browser page loader so progress never jumps
 * backwards during the same load, smoothly reaches 1.0 on completion, and resets on a new load.
 */
internal object BrowserPageProgressMath {
    fun computeActiveTarget(
        rawProgress: Int,
        currentDisplayed: Float,
        barVisible: Boolean
    ): Pair<Boolean, Float> {
        val clamped = (rawProgress.coerceIn(6, 98)) / 100f
        val isNewLoadJump = !barVisible || clamped < currentDisplayed - 0.35f
        val target = if (isNewLoadJump) {
            clamped
        } else {
            maxOf(currentDisplayed, clamped)
        }
        return isNewLoadJump to target.coerceIn(0.06f, 0.98f)
    }
}

/**
 * Sleek Chromium-style hairline page progress indicator designed to overlay along the bottom
 * edge of the omnibox or viewport top without ever changing container height (0.dp layout jump).
 */
@Composable
fun BrowserPageProgressBar(
    tabId: String,
    isLoading: Boolean,
    progress: Int,
    accentColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 2.5.dp
) {
    val displayProgress = remember(tabId) { Animatable(0f) }
    val barAlpha = remember(tabId) { Animatable(0f) }
    var hasActiveSession by remember(tabId) { mutableStateOf(false) }

    LaunchedEffect(tabId, isLoading, progress) {
        if (isLoading) {
            val (isFreshStart, target) = BrowserPageProgressMath.computeActiveTarget(
                rawProgress = progress,
                currentDisplayed = displayProgress.value,
                barVisible = hasActiveSession && barAlpha.value > 0.05f
            )
            hasActiveSession = true
            if (isFreshStart) {
                displayProgress.snapTo(0.06f)
            }
            if (barAlpha.value < 1f) {
                barAlpha.animateTo(1f, tween(durationMillis = OrbitMotion.ProgressFadeInMs))
            }
            displayProgress.animateTo(
                targetValue = target,
                animationSpec = tween(durationMillis = OrbitMotion.EmphasizedMs, easing = FastOutSlowInEasing)
            )
            // Asymptotic gentle creep during initial DNS/TLS wait so slow connections never look frozen
            if (progress < 25 && displayProgress.value < 0.28f) {
                displayProgress.animateTo(
                    targetValue = 0.28f,
                    animationSpec = tween(durationMillis = OrbitMotion.ProgressCreepMs, easing = LinearOutSlowInEasing)
                )
            }
        } else if (hasActiveSession || displayProgress.value > 0.01f) {
            if (barAlpha.value < 0.2f) {
                barAlpha.snapTo(1f)
            }
            displayProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = OrbitMotion.StandardMs, easing = FastOutSlowInEasing)
            )
            barAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = OrbitMotion.ProgressFadeOutMs,
                    delayMillis = OrbitMotion.ProgressFadeOutDelayMs,
                    easing = FastOutSlowInEasing
                )
            )
            displayProgress.snapTo(0f)
            hasActiveSession = false
        }
    }

    val alpha = barAlpha.value.coerceIn(0f, 1f)
    val fraction = displayProgress.value.coerceIn(0f, 1f)
    if (alpha <= 0.01f && !isLoading) return

    val highlightTip = remember(accentColor) { lerp(accentColor, Color.White, 0.42f) }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = fraction,
                    range = 0f..1f
                )
            }
            .testTag("browser_page_progress_bar")
    ) {
        if (alpha <= 0.01f) return@Canvas
        val barHeight = size.height
        val radius = CornerRadius(barHeight / 2f, barHeight / 2f)

        // Subtle track tint across full width
        drawRoundRect(
            color = accentColor.copy(alpha = 0.14f * alpha),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius
        )

        val fillWidth = (size.width * fraction).coerceAtLeast(barHeight * 2f).coerceAtMost(size.width)
        val gradient = Brush.horizontalGradient(
            colorStops = arrayOf(
                0.0f to accentColor.copy(alpha = 0.86f * alpha),
                0.78f to accentColor.copy(alpha = alpha),
                1.0f to highlightTip.copy(alpha = alpha)
            ),
            startX = 0f,
            endX = fillWidth
        )
        drawRoundRect(
            brush = gradient,
            topLeft = Offset.Zero,
            size = Size(width = fillWidth, height = barHeight),
            cornerRadius = radius
        )
    }
}
