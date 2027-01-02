package com.example.core.webengine

import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

/**
 * Snapshot of dynamic toolbar geometry passed into GeckoView so CSS viewport units
 * (`dvh`, `svh`, `lvh`, `dvb`, `svb`, `lvb`) and `position: fixed; bottom: 0` elements
 * track the visible area accurately without mid-scroll SurfaceView resizing.
 */
data class DynamicToolbarInsets(
    val maxToolbarHeightPx: Int,
    val verticalClippingPx: Int
)

/**
 * Pure geometry helpers synchronizing Orbit's edge-to-edge Compose layout chrome with
 * GeckoView's dynamic toolbar offset (`[-maxToolbarHeightPx, 0]`) and WindowInsets.
 *
 * GeckoView contract (verified against `BrowserChild::RecvDynamicToolbarOffsetChanged`):
 * - `verticalClippingPx == 0`: toolbars fully SHOWN (`mDynamicToolbarHeight == max`, i.e., `100svh`).
 * - `verticalClippingPx == -maxToolbarHeightPx`: toolbars fully HIDDEN (`mDynamicToolbarHeight == 0`, i.e., `100lvh`).
 * - Intermediate values interpolate `100dvh` smoothly between `svh` and `lvh`.
 */
object OrbitViewportMetrics {

    fun computeDynamicToolbarInsets(
        pinBarsInLayout: Boolean,
        isFullscreenVideo: Boolean,
        topHeaderHeightPx: Float,
        bottomChromeHeightPx: Float,
        navBottomPx: Float,
        overlayProgress: Float
    ): DynamicToolbarInsets {
        if (pinBarsInLayout || isFullscreenVideo) {
            return DynamicToolbarInsets(maxToolbarHeightPx = 0, verticalClippingPx = 0)
        }
        val topPx = topHeaderHeightPx.coerceAtLeast(0f)
        val extraBottomPx = (bottomChromeHeightPx - navBottomPx.coerceAtLeast(0f)).coerceAtLeast(0f)
        val maxToolbarPx = (topPx + extraBottomPx).roundToInt().coerceAtLeast(0)
        if (maxToolbarPx == 0) {
            return DynamicToolbarInsets(maxToolbarHeightPx = 0, verticalClippingPx = 0)
        }
        val shownRatio = overlayProgress.coerceIn(0f, 1f)
        val hiddenPx = (maxToolbarPx * (1f - shownRatio)).roundToInt().coerceIn(0, maxToolbarPx)
        return DynamicToolbarInsets(
            maxToolbarHeightPx = maxToolbarPx,
            verticalClippingPx = -hiddenPx
        )
    }

    fun clampDynamicToolbarInsets(
        requestedMaxPx: Int,
        requestedClippingPx: Int,
        viewHeightPx: Int
    ): DynamicToolbarInsets {
        if (viewHeightPx <= 0) {
            return DynamicToolbarInsets(maxToolbarHeightPx = 0, verticalClippingPx = 0)
        }
        val safeMax = if (requestedMaxPx in 1 until viewHeightPx) requestedMaxPx else 0
        val safeClipping = if (safeMax > 0) requestedClippingPx.coerceIn(-safeMax, 0) else 0
        return DynamicToolbarInsets(
            maxToolbarHeightPx = safeMax,
            verticalClippingPx = safeClipping
        )
    }

    /**
     * Clears top, bottom, and/or IME insets that Orbit's Compose layout has already applied around
     * the GeckoView container, while preserving horizontal (`left`/`right`) insets so landscape
     * display cutouts (`env(safe-area-inset-left)` / `env(safe-area-inset-right)`) remain accurate.
     */
    fun stripConsumedWindowInsets(
        insets: WindowInsetsCompat,
        suppressTop: Boolean,
        suppressBottom: Boolean,
        suppressIme: Boolean
    ): WindowInsetsCompat {
        if (!suppressTop && !suppressBottom && !suppressIme) return insets
        val builder = WindowInsetsCompat.Builder(insets)
        if (suppressTop || suppressBottom) {
            val status = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            builder.setInsets(
                WindowInsetsCompat.Type.statusBars(),
                maskVertical(status, suppressTop, suppressBottom)
            )
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            builder.setInsets(
                WindowInsetsCompat.Type.navigationBars(),
                maskVertical(nav, suppressTop, suppressBottom)
            )
            val tappable = insets.getInsets(WindowInsetsCompat.Type.tappableElement())
            builder.setInsets(
                WindowInsetsCompat.Type.tappableElement(),
                maskVertical(tappable, suppressTop, suppressBottom)
            )
            val mandatory = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
            builder.setInsets(
                WindowInsetsCompat.Type.mandatorySystemGestures(),
                maskVertical(mandatory, suppressTop, suppressBottom)
            )
        }
        if (suppressIme) {
            builder.setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
        }
        return builder.build()
    }

    private fun maskVertical(
        source: Insets,
        suppressTop: Boolean,
        suppressBottom: Boolean
    ): Insets = Insets.of(
        source.left,
        if (suppressTop) 0 else source.top,
        source.right,
        if (suppressBottom) 0 else source.bottom
    )

    /**
     * Computes a live IME bottom inset in pixels from `WindowInsets.ime`, ignoring small phantom
     * OEM navigation/chin insets (e.g. HyperOS/MIUI 48-56dp strips) without jumping ahead to
     * `imeAnimationTarget` on frame 0.
     */
    fun resolveLiveImeBottomPx(
        rawImePx: Int,
        navBottomPx: Int,
        minKeyboardPx: Int,
        navMarginPx: Int
    ): Int {
        val safeIme = rawImePx.coerceAtLeast(0)
        val safeNav = navBottomPx.coerceAtLeast(0)
        val threshold = maxOf(minKeyboardPx.coerceAtLeast(0), safeNav + navMarginPx.coerceAtLeast(0))
        return if (safeIme >= threshold) safeIme else 0
    }

    /**
     * Computes a safe IME bottom inset in pixels that ignores small phantom OEM navigation/chin
     * insets (e.g. HyperOS/MIUI 48-56dp strips) and stale non-zero `imeAnimationTarget` values.
     */
    fun resolveEffectiveImeBottomPx(
        rawImePx: Int,
        rawImeTargetPx: Int,
        navBottomPx: Int,
        minKeyboardPx: Int,
        navMarginPx: Int,
        isTargetStale: Boolean
    ): Int {
        val safeIme = rawImePx.coerceAtLeast(0)
        val safeTarget = rawImeTargetPx.coerceAtLeast(0)
        val safeNav = navBottomPx.coerceAtLeast(0)
        val threshold = maxOf(minKeyboardPx.coerceAtLeast(0), safeNav + navMarginPx.coerceAtLeast(0))
        val targetCandidate = if (!isTargetStale && safeTarget >= threshold) safeTarget else 0
        if (targetCandidate > 0) return targetCandidate
        return if (isTargetStale || safeTarget == 0) {
            resolveLiveImeBottomPx(
                rawImePx = safeIme,
                navBottomPx = safeNav,
                minKeyboardPx = minKeyboardPx,
                navMarginPx = navMarginPx
            )
        } else {
            0
        }
    }
}
