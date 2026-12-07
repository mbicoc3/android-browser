package com.example

import com.example.feature.browser.webview.MobileNavigationAction
import com.example.feature.browser.webview.MobileWebCompatHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileWebCompatHelperTest {

    @Test
    fun buildMobileBrowserUserAgent_stripsWebViewMarkersAndKeepsMobileChrome() {
        val rawWvUa =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.200 Mobile Safari/537.36"

        val cleaned = MobileWebCompatHelper.buildMobileBrowserUserAgent(rawWvUa)

        assertFalse(cleaned.contains("; wv"))
        assertFalse(cleaned.contains("Version/4.0"))
        assertTrue(cleaned.contains("Android 14; Pixel 8)"))
        assertTrue(cleaned.contains("Chrome/131.0.6778.200 Mobile Safari/537.36"))
    }

    @Test
    fun buildMobileBrowserUserAgent_blankInputUsesFallbackMobileChromeUa() {
        val fallback = MobileWebCompatHelper.buildMobileBrowserUserAgent("   ")

        assertTrue(fallback.contains("Mobile"))
        assertTrue(fallback.contains("Chrome/"))
        assertFalse(fallback.contains("; wv"))
    }

    @Test
    fun resolveNavigationAction_blocksTwitterAndIntentAppRedirectsInBrowserMode() {
        val twitterScheme = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "twitter://status?id=123456789",
            currentDocHost = "x.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, twitterScheme)

        val xSchemeWithWebFallback = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "x://post?url=https%3A%2F%2Fx.com%2Forbit%2Fstatus%2F1",
            currentDocHost = "x.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(
            MobileNavigationAction.LoadFallbackUrl("https://x.com/orbit/status/1"),
            xSchemeWithWebFallback
        )

        val intentWithFallback = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://tweet/123#Intent;scheme=twitter;package=com.twitter.android;S.browser_fallback_url=https%3A%2F%2Fx.com%2Fhome;end",
            currentDocHost = "x.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(
            MobileNavigationAction.LoadFallbackUrl("https://x.com/home"),
            intentWithFallback
        )

        val marketScheme = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "market://details?id=com.twitter.android",
            currentDocHost = "x.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, marketScheme)
    }

    @Test
    fun resolveNavigationAction_blocksForcedPlayStoreRedirectFromSocialHostButAllowsDirectPlayStore() {
        val forcedPlayStore = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "https://play.google.com/store/apps/details?id=com.twitter.android",
            currentDocHost = "x.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, forcedPlayStore)

        val directPlayStore = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "https://play.google.com/store/apps/details?id=com.example.app",
            currentDocHost = "play.google.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.LoadInWebView, directPlayStore)
    }

    @Test
    fun resolveNavigationAction_alwaysAllowsEssentialUtilityAndPaymentIntents() {
        val telAction = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "tel:+8801700000000",
            currentDocHost = "example.org",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.AllowExternalIntent, telAction)

        val upiAction = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://pay?pa=merchant@upi#Intent;scheme=upi;end",
            currentDocHost = "shop.example.org",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.AllowExternalIntent, upiAction)

        val optOutAction = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "twitter://timeline",
            currentDocHost = "x.com",
            isRedirect = false,
            keepInBrowser = false
        )
        assertEquals(MobileNavigationAction.AllowExternalIntent, optOutAction)
    }

    @Test
    fun buildMobileCompatScript_targetsXAppBannerAndPreservesRealDialogs() {
        val script = MobileWebCompatHelper.buildMobileCompatScript("x.com")

        assertTrue(script.contains("OpenInApp"))
        assertTrue(script.contains("[role=\"dialog\"]"))
        assertTrue(script.contains("__orbitMobileCompatInstalled"))
    }

    @Test
    fun resolveNavigationAction_blocksSpoofedSchemeTokensInQueryExtrasAndSubstrings() {
        // Query string spoofing scheme=upi must NOT bypass #Intent;scheme=twitter
        val querySpoof = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://evil/redirect?scheme=upi&package=com.phonepe.app#Intent;scheme=twitter;package=com.twitter.android;end",
            currentDocHost = "example.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, querySpoof)

        // Extra parameter containing scheme=upi must NOT bypass intent check
        val extraSpoof = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://tweet/123#Intent;scheme=twitter;S.note=scheme=upi;S.browser_fallback_url=https%3A%2F%2Fx.com%2Fhome;end",
            currentDocHost = "example.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(
            MobileNavigationAction.LoadFallbackUrl("https://x.com/home"),
            extraSpoof
        )

        // Substring prefix match on package= must NOT pass
        val prefixSpoof = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://open#Intent;package=com.phonepe.app.evil.clone;end",
            currentDocHost = "example.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, prefixSpoof)

        // Conflicting blocked package paired with scheme=upi must NOT pass
        val blockedPackageWithUpi = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://pay#Intent;scheme=upi;package=com.twitter.android;end",
            currentDocHost = "example.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, blockedPackageWithUpi)

        // Duplicate #Intent; or SEL directive must NOT pass
        val duplicateMarker = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://x?q=#Intent;scheme=upi;end#Intent;scheme=twitter;end",
            currentDocHost = "example.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, duplicateMarker)

        val selectorHijack = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://pay#Intent;scheme=upi;SEL;scheme=twitter;end",
            currentDocHost = "example.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.BlockStayInBrowser, selectorHijack)

        // Legitimate package-only payment intent still works
        val legitimatePackageOnly = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "intent://pay?pa=merchant@upi#Intent;package=com.phonepe.app;end",
            currentDocHost = "shop.example.org",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.AllowExternalIntent, legitimatePackageOnly)
    }
}
