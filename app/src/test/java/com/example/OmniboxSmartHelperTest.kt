package com.example

import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.OmniboxCommandAction
import com.example.feature.browser.model.OmniboxSmartHelper
import com.example.feature.browser.webview.OrbitScrollBarMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniboxSmartHelperTest {

    @Test
    fun `evaluateSmartQuery calculates arithmetic and percentages`() {
        val calc = OmniboxSmartHelper.evaluateSmartQuery("= (1920 + 1080) * 2")
        assertNotNull(calc)
        assertEquals("6000", calc?.value)

        val pct = OmniboxSmartHelper.evaluateSmartQuery("25% of 400")
        assertNotNull(pct)
        assertEquals("100", pct?.value)

        assertNull(OmniboxSmartHelper.evaluateSmartQuery("https://example.com/1+2"))
        assertNull(OmniboxSmartHelper.evaluateSmartQuery("orbit browser"))
    }

    @Test
    fun `evaluateSmartQuery converts data length and temperature units`() {
        val data = OmniboxSmartHelper.evaluateSmartQuery("2 gb to mb")
        assertNotNull(data)
        assertEquals("2048 MB", data?.value)

        val temp = OmniboxSmartHelper.evaluateSmartQuery("100 c to f")
        assertNotNull(temp)
        assertEquals("212 F", temp?.value)

        val len = OmniboxSmartHelper.evaluateSmartQuery("5 km in m")
        assertNotNull(len)
        assertEquals("5000 M", len?.value)
    }

    @Test
    fun `matchCommands filters page-dependent commands cleanly`() {
        val activeCommands = OmniboxSmartHelper.matchCommands("/", isPageActive = true)
        assertTrue(activeCommands.isNotEmpty())

        val findActive = OmniboxSmartHelper.matchCommands("/find", isPageActive = true)
        assertEquals(listOf(OmniboxCommandAction.FIND_IN_PAGE), findActive.map { it.action })

        val findStart = OmniboxSmartHelper.matchCommands("/find", isPageActive = false)
        assertTrue(findStart.isEmpty())
    }

    @Test
    fun `formatImageSummary computes aspect ratio and megapixels`() {
        val info = DirectImageInfo(
            url = "https://example.com/sample.jpg",
            width = 1920,
            height = 1080,
            mimeType = "image/jpeg"
        )
        assertEquals("1920×1080", info.dimensionLabel)
        val summary = OmniboxSmartHelper.formatImageSummary(info)
        assertTrue(summary.contains("1920 × 1080 px"))
        assertTrue(summary.contains("16:9"))
        assertTrue(summary.contains("2.1 MP"))
        assertTrue(summary.contains("JPG"))

        val withSize = info.copy(fileSizeBytes = 430_080L)
        assertEquals("420.0 KB", withSize.fileSizeLabel)
        assertEquals("1920×1080 · 420.0 KB", withSize.compactBadgeLabel)
        val sizedSummary = OmniboxSmartHelper.formatImageSummary(withSize)
        assertTrue(sizedSummary.contains("1920 × 1080 px"))
        assertTrue(sizedSummary.contains("420.0 KB"))
        assertTrue(sizedSummary.contains("JPG"))
    }

    @Test
    fun `urlUtils rejects numeric decimals as direct urls and validates shortcut urls`() {
        org.junit.Assert.assertFalse(com.example.core.common.UrlUtils.looksLikeDirectUrl("3.14"))
        org.junit.Assert.assertFalse(com.example.core.common.UrlUtils.looksLikeDirectUrl("12.50"))
        assertTrue(com.example.core.common.UrlUtils.looksLikeDirectUrl("github.com"))
        assertTrue(com.example.core.common.UrlUtils.looksLikeDirectUrl("localhost:3000"))
        assertTrue(com.example.core.common.UrlUtils.looksLikeDirectUrl("192.168.1.1:8080/admin"))

        val searchResult = com.example.core.common.UrlUtils.resolveInputToUrl(
            "3.14",
            com.example.core.common.SearchEngine.DUCKDUCKGO
        )
        assertTrue(searchResult.startsWith("https://duckduckgo.com/?q="))

        assertEquals(
            "https://github.com/trending",
            com.example.core.common.UrlUtils.normalizeShortcutUrl("github.com/trending")
        )
        assertEquals(
            "http://localhost:3000",
            com.example.core.common.UrlUtils.normalizeShortcutUrl("http://localhost:3000")
        )
        assertNull(com.example.core.common.UrlUtils.normalizeShortcutUrl("not a url"))
        assertNull(com.example.core.common.UrlUtils.normalizeShortcutUrl("orbit://start"))
        assertNull(com.example.core.common.UrlUtils.normalizeShortcutUrl("3.14"))
    }

    @Test
    fun `scroll bar math hides on downward scroll and reveals on upward scroll or page top`() {
        val hideThreshold = 90f
        val showThreshold = 54f
        val topSafe = 30f

        // Short unscrollable page never hides bars
        assertNull(
            OrbitScrollBarMath.evaluateGestureTransition(
                accumDy = -140f,
                currentlyHidden = false,
                canScrollPage = false,
                scrollY = 0,
                hideThresholdPx = hideThreshold,
                showThresholdPx = showThreshold,
                topSafePx = topSafe
            )
        )

        // Scrollable page hides after passing downward drag threshold
        val shouldHide = OrbitScrollBarMath.evaluateGestureTransition(
            accumDy = -95f,
            currentlyHidden = false,
            canScrollPage = true,
            scrollY = 180,
            hideThresholdPx = hideThreshold,
            showThresholdPx = showThreshold,
            topSafePx = topSafe
        )
        assertNotNull(shouldHide)
        assertFalse(shouldHide!!)

        // Scrollable page reveals on smaller upward drag threshold
        val shouldShow = OrbitScrollBarMath.evaluateGestureTransition(
            accumDy = 60f,
            currentlyHidden = true,
            canScrollPage = true,
            scrollY = 240,
            hideThresholdPx = hideThreshold,
            showThresholdPx = showThreshold,
            topSafePx = topSafe
        )
        assertEquals(true, shouldShow)

        // Near top of page always reveals bars if currently hidden
        assertEquals(
            true,
            OrbitScrollBarMath.evaluateGestureTransition(
                accumDy = 5f,
                currentlyHidden = true,
                canScrollPage = true,
                scrollY = 10,
                hideThresholdPx = hideThreshold,
                showThresholdPx = showThreshold,
                topSafePx = topSafe
            )
        )
    }
}
