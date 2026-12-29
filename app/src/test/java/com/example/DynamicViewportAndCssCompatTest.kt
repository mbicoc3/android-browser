package com.example

import android.content.Context
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.example.core.webengine.DynamicToolbarInsets
import com.example.core.webengine.OrbitGeckoContainer
import com.example.core.webengine.OrbitGeckoView
import com.example.core.webengine.OrbitViewportMetrics
import com.example.feature.browser.webview.MobileWebCompatHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DynamicViewportAndCssCompatTest {

    @Test
    fun dynamicToolbarInsets_matchGeckoSvhLvhDvhContract() {
        // top=120px, bottom=156px, navBottom=36px => extraBottom=120px => max=240px
        val shown = OrbitViewportMetrics.computeDynamicToolbarInsets(
            pinBarsInLayout = false,
            isFullscreenVideo = false,
            topHeaderHeightPx = 120f,
            bottomChromeHeightPx = 156f,
            navBottomPx = 36f,
            overlayProgress = 1f
        )
        assertEquals("Bars fully shown (svh) must pass verticalClippingPx == 0", DynamicToolbarInsets(240, 0), shown)

        val hidden = OrbitViewportMetrics.computeDynamicToolbarInsets(
            pinBarsInLayout = false,
            isFullscreenVideo = false,
            topHeaderHeightPx = 120f,
            bottomChromeHeightPx = 156f,
            navBottomPx = 36f,
            overlayProgress = 0f
        )
        assertEquals("Bars fully hidden (lvh) must pass verticalClippingPx == -max", DynamicToolbarInsets(240, -240), hidden)

        val mid = OrbitViewportMetrics.computeDynamicToolbarInsets(
            pinBarsInLayout = false,
            isFullscreenVideo = false,
            topHeaderHeightPx = 120f,
            bottomChromeHeightPx = 156f,
            navBottomPx = 36f,
            overlayProgress = 0.25f
        )
        assertEquals("Dynamic mid-scroll (dvh) must report -75% of max when 25% shown", DynamicToolbarInsets(240, -180), mid)

        val pinned = OrbitViewportMetrics.computeDynamicToolbarInsets(
            pinBarsInLayout = true,
            isFullscreenVideo = false,
            topHeaderHeightPx = 120f,
            bottomChromeHeightPx = 156f,
            navBottomPx = 36f,
            overlayProgress = 0f
        )
        assertEquals(DynamicToolbarInsets(0, 0), pinned)

        val fullscreen = OrbitViewportMetrics.computeDynamicToolbarInsets(
            pinBarsInLayout = false,
            isFullscreenVideo = true,
            topHeaderHeightPx = 120f,
            bottomChromeHeightPx = 156f,
            navBottomPx = 36f,
            overlayProgress = 0.5f
        )
        assertEquals(DynamicToolbarInsets(0, 0), fullscreen)
    }

    @Test
    fun dynamicToolbarInsets_clampBoundsSafely() {
        assertEquals(
            DynamicToolbarInsets(0, 0),
            OrbitViewportMetrics.clampDynamicToolbarInsets(200, -100, viewHeightPx = 0)
        )
        assertEquals(
            DynamicToolbarInsets(0, 0),
            OrbitViewportMetrics.clampDynamicToolbarInsets(requestedMaxPx = 800, requestedClippingPx = -400, viewHeightPx = 800)
        )
        assertEquals(
            DynamicToolbarInsets(200, -200),
            OrbitViewportMetrics.clampDynamicToolbarInsets(requestedMaxPx = 200, requestedClippingPx = -500, viewHeightPx = 1200)
        )
        assertEquals(
            DynamicToolbarInsets(200, 0),
            OrbitViewportMetrics.clampDynamicToolbarInsets(requestedMaxPx = 200, requestedClippingPx = 75, viewHeightPx = 1200)
        )
    }

    @Test
    fun dynamicToolbarInsets_handleGroupBarHeightChangeAndNavBiggerThanBottomChrome() {
        val navOnly = OrbitViewportMetrics.computeDynamicToolbarInsets(
            pinBarsInLayout = false,
            isFullscreenVideo = false,
            topHeaderHeightPx = 100f,
            bottomChromeHeightPx = 40f,
            navBottomPx = 64f,
            overlayProgress = 0f
        )
        assertEquals(DynamicToolbarInsets(100, -100), navOnly)

        val withGroupBar = OrbitViewportMetrics.computeDynamicToolbarInsets(
            pinBarsInLayout = false,
            isFullscreenVideo = false,
            topHeaderHeightPx = 100f,
            bottomChromeHeightPx = 200f,
            navBottomPx = 48f,
            overlayProgress = 0.5f
        )
        assertEquals(DynamicToolbarInsets(252, -126), withGroupBar)
    }

    @Test
    fun stripConsumedWindowInsets_zerosTopBottomAndImeWhilePreservingHorizontal() {
        val raw = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(12, 88, 16, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(8, 0, 20, 48))
            .setInsets(WindowInsetsCompat.Type.mandatorySystemGestures(), Insets.of(24, 90, 28, 52))
            .setInsets(WindowInsetsCompat.Type.tappableElement(), Insets.of(4, 88, 6, 48))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 620))
            .build()

        val stripped = OrbitViewportMetrics.stripConsumedWindowInsets(
            insets = raw,
            suppressTop = true,
            suppressBottom = true,
            suppressIme = true
        )
        assertEquals(Insets.of(12, 0, 16, 0), stripped.getInsets(WindowInsetsCompat.Type.statusBars()))
        assertEquals(Insets.of(8, 0, 20, 0), stripped.getInsets(WindowInsetsCompat.Type.navigationBars()))
        assertEquals(Insets.of(24, 0, 28, 0), stripped.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()))
        assertEquals(Insets.of(4, 0, 6, 0), stripped.getInsets(WindowInsetsCompat.Type.tappableElement()))
        assertEquals(Insets.NONE, stripped.getInsets(WindowInsetsCompat.Type.ime()))

        val untouched = OrbitViewportMetrics.stripConsumedWindowInsets(
            insets = raw,
            suppressTop = false,
            suppressBottom = false,
            suppressIme = false
        )
        assertEquals(88, untouched.getInsets(WindowInsetsCompat.Type.statusBars()).top)
        assertEquals(48, untouched.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
        assertEquals(620, untouched.getInsets(WindowInsetsCompat.Type.ime()).bottom)
    }

    @Test
    fun orbitGeckoView_dispatchApplyWindowInsetsRespectsSuppressionFlags() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = OrbitGeckoContainer(context)
        val geckoView = container.geckoView
        var observed: WindowInsetsCompat? = null
        geckoView.setOnApplyWindowInsetsListener { v, insets ->
            observed = WindowInsetsCompat.toWindowInsetsCompat(insets, v)
            insets
        }

        val platformInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(10, 72, 14, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(6, 0, 12, 42))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 500))
            .build()
            .toWindowInsets()!!

        container.syncWindowInsetPolicy(
            suppressConsumedTopBottomInsets = true,
            suppressConsumedImeInset = true
        )
        geckoView.dispatchApplyWindowInsets(platformInsets)
        val masked = observed!!
        assertEquals(0, masked.getInsets(WindowInsetsCompat.Type.statusBars()).top)
        assertEquals(10, masked.getInsets(WindowInsetsCompat.Type.statusBars()).left)
        assertEquals(14, masked.getInsets(WindowInsetsCompat.Type.statusBars()).right)
        assertEquals(0, masked.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
        assertEquals(0, masked.getInsets(WindowInsetsCompat.Type.ime()).bottom)

        container.syncWindowInsetPolicy(
            suppressConsumedTopBottomInsets = false,
            suppressConsumedImeInset = false
        )
        geckoView.dispatchApplyWindowInsets(platformInsets)
        val fullscreen = checkNotNull(observed)
        assertEquals(72, fullscreen.getInsets(WindowInsetsCompat.Type.statusBars()).top)
        assertEquals(42, fullscreen.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
        assertEquals(500, fullscreen.getInsets(WindowInsetsCompat.Type.ime()).bottom)
    }

    @Test
    fun orbitGeckoContainer_guardsZeroAndOversizedHeightsWhenApplyingToolbarInsets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = OrbitGeckoContainer(context)
        val geckoView = container.geckoView
        // Zero height before layout must not throw or corrupt state
        container.updateDynamicToolbarInsets(maxToolbarHeightPx = 180, verticalClippingPx = -90)
        geckoView.measure(
            View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY)
        )
        geckoView.layout(0, 0, 480, 960)
        container.updateDynamicToolbarInsets(maxToolbarHeightPx = 180, verticalClippingPx = -90)
        container.updateDynamicToolbarInsets(maxToolbarHeightPx = 180, verticalClippingPx = -180)
        container.updateDynamicToolbarInsets(maxToolbarHeightPx = 0, verticalClippingPx = 0)
        assertEquals(960, geckoView.height)
    }

    @Test
    fun mobileWebCompatScript_preservesNativeDialogAndPopoverScrollLock() {
        val script = MobileWebCompatHelper.buildMobileCompatScript("x.com")
        assertTrue("Expected native dialog[open] guard", script.contains("dialog[open]"))
        assertTrue("Expected Popover API :popover-open guard", script.contains("[popover]:popover-open"))
        assertTrue("Expected guarded querySelector for :popover-open", script.contains("try{hasModal=!!document.querySelector('[popover]:popover-open');}"))
        assertFalse("Must never rewrite CSS viewport units", script.contains("dvh") || script.contains("svh") || script.contains("lvh"))
        assertTrue("Must only unlock overflow==='hidden', leaving overflow: clip alone", script.contains("overflow==='hidden'"))
        assertTrue("Must unlock overflow-y only to preserve overflow-x locking", script.contains("'overflow-y','auto','important'"))
        assertFalse("Must never clobber overflow-x via shorthand overflow:auto", script.contains("setProperty('overflow','auto'"))
        assertTrue("Must check vertical scroll overflow before unlocking root/body", script.contains("scrollHeight>window.innerHeight+2"))
        assertTrue("Must skip unlocking body when html was already unlocked", script.contains("!htmlUnlocked"))
    }
}
