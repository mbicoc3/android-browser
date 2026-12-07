package com.example

import com.example.core.webengine.WebResourceCategory
import com.example.feature.shield.engine.OrbitFilterEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldEngineTest {

    @Test
    fun `blocks built-in EasyPrivacy and AdGuard tracking subresources while allowing main frame`() {
        val engine = OrbitFilterEngine()

        val trackerResult = engine.evaluateRequest(
            requestUrl = "https://www.google-analytics.com/analytics.js",
            documentHost = "example.org",
            category = WebResourceCategory.SCRIPT
        )
        assertTrue(trackerResult.shouldBlock)

        val mainFrameResult = engine.evaluateRequest(
            requestUrl = "https://www.google-analytics.com/",
            documentHost = "google-analytics.com",
            category = WebResourceCategory.MAIN_FRAME
        )
        assertFalse(mainFrameResult.shouldBlock)
    }

    @Test
    fun `exception rules override block rules and third-party modifiers work`() {
        val engine = OrbitFilterEngine()
        engine.reloadRules(
            sources = listOf(
                "EasyPrivacy" to listOf(
                    "||telemetry.example.net^",
                    "||analytics.firstparty.com^\$third-party"
                )
            ),
            customRules = listOf("@@||telemetry.example.net^")
        )

        val excepted = engine.evaluateRequest(
            requestUrl = "https://telemetry.example.net/ping.js",
            documentHost = "news.com",
            category = WebResourceCategory.SCRIPT
        )
        assertFalse(excepted.shouldBlock)
        assertEquals("@@||telemetry.example.net^", excepted.matchedRule)

        val samePartyAllowed = engine.evaluateRequest(
            requestUrl = "https://analytics.firstparty.com/hit",
            documentHost = "www.firstparty.com",
            category = WebResourceCategory.XHR_FETCH
        )
        assertFalse(samePartyAllowed.shouldBlock)

        val thirdPartyBlocked = engine.evaluateRequest(
            requestUrl = "https://analytics.firstparty.com/hit",
            documentHost = "other-site.org",
            category = WebResourceCategory.XHR_FETCH
        )
        assertTrue(thirdPartyBlocked.shouldBlock)
    }

    @Test
    fun `cosmetic rules generate safe scoped CSS and respect domain exclusions`() {
        val engine = OrbitFilterEngine()
        engine.reloadRules(
            sources = listOf(
                "Cosmetic" to listOf(
                    "##.global-ad-slot",
                    "news.example.com##.sponsored-box",
                    "~trusted.example.com##.promo-popup"
                )
            ),
            customRules = listOf("##.custom-banner")
        )

        val newsCss = engine.cosmeticCssForHost("news.example.com")
        assertNotNull(newsCss)
        assertTrue(newsCss!!.contains(".global-ad-slot"))
        assertTrue(newsCss.contains(".sponsored-box"))
        assertTrue(newsCss.contains(".promo-popup"))
        assertTrue(newsCss.contains(".custom-banner"))

        val trustedCss = engine.cosmeticCssForHost("trusted.example.com")
        assertNotNull(trustedCss)
        assertFalse(trustedCss!!.contains(".promo-popup"))
        assertFalse(trustedCss.contains(".sponsored-box"))
        assertTrue(trustedCss.contains(".global-ad-slot"))

        assertNull(engine.cosmeticCssForHost(""))
    }

    @Test
    fun `custom rules override built-in rules on identical domains`() {
        val engine = OrbitFilterEngine()
        engine.reloadRules(
            sources = listOf(
                "EasyPrivacy" to listOf(
                    "||tracker.example.com^\$third-party",
                    "@@||allowed.example.com^\$script",
                    "/built-in-ad-banner/"
                )
            ),
            customRules = listOf(
                "||tracker.example.com^",
                "@@||allowed.example.com^",
                "/built-in-ad-banner/\$third-party"
            )
        )

        // Custom rule ||tracker.example.com^ overrides EasyPrivacy's $third-party restriction
        val firstPartyBlocked = engine.evaluateRequest(
            requestUrl = "https://tracker.example.com/pixel.js",
            documentHost = "tracker.example.com",
            category = WebResourceCategory.SCRIPT
        )
        assertTrue(firstPartyBlocked.shouldBlock)
        assertEquals("Custom Rules", firstPartyBlocked.listSource)
        assertEquals("||tracker.example.com^", firstPartyBlocked.matchedRule)

        // Custom exception overrides built-in $script-only exception
        val xhrAllowed = engine.evaluateRequest(
            requestUrl = "https://allowed.example.com/data.json",
            documentHost = "news.example.org",
            category = WebResourceCategory.XHR_FETCH
        )
        assertFalse(xhrAllowed.shouldBlock)
        assertEquals("Custom Rules", xhrAllowed.listSource)
        assertEquals("@@||allowed.example.com^", xhrAllowed.matchedRule)
    }

    @Test
    fun `baseDomain resolves multi-level public suffixes so third-party rules cannot be bypassed`() {
        assertEquals("bbc.co.uk", OrbitFilterEngine.baseDomain("news.bbc.co.uk"))
        assertEquals("prothomalo.com.bd", OrbitFilterEngine.baseDomain("api.prothomalo.com.bd"))
        assertEquals("myblog.github.io", OrbitFilterEngine.baseDomain("sub.myblog.github.io"))
        assertEquals("9.9.9.9", OrbitFilterEngine.baseDomain("9.9.9.9"))

        val engine = OrbitFilterEngine()
        engine.reloadRules(
            sources = listOf(
                "Regional" to listOf(
                    "||ads.co.uk^\$third-party",
                    "||tracker.com.bd^\$third-party",
                    "||metrics.github.io^\$third-party"
                )
            ),
            customRules = emptyList()
        )

        assertTrue(
            engine.evaluateRequest(
                requestUrl = "https://cdn.ads.co.uk/ad.js",
                documentHost = "news.bbc.co.uk",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
        assertFalse(
            engine.evaluateRequest(
                requestUrl = "https://cdn.ads.co.uk/ad.js",
                documentHost = "shop.ads.co.uk",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
        assertTrue(
            engine.evaluateRequest(
                requestUrl = "https://cdn.tracker.com.bd/pixel.js",
                documentHost = "www.prothomalo.com.bd",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
        assertTrue(
            engine.evaluateRequest(
                requestUrl = "https://metrics.github.io/collect.js",
                documentHost = "myblog.github.io",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
        assertFalse(
            engine.evaluateRequest(
                requestUrl = "https://metrics.github.io/collect.js",
                documentHost = "sub.metrics.github.io",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
    }

    @Test
    fun `parseCosmeticRule strips www consistently for included and excluded domains`() {
        val engine = OrbitFilterEngine()
        engine.reloadRules(
            sources = listOf(
                "Cosmetic" to listOf(
                    "www.shop.example.com##.promo-strip",
                    "~www.trusted.example.org##.cookie-wall"
                )
            ),
            customRules = emptyList()
        )

        val bareShopCss = engine.cosmeticCssForHost("shop.example.com")
        assertNotNull(bareShopCss)
        assertTrue(bareShopCss!!.contains(".promo-strip"))

        val wwwShopCss = engine.cosmeticCssForHost("www.shop.example.com")
        assertNotNull(wwwShopCss)
        assertTrue(wwwShopCss!!.contains(".promo-strip"))

        val bareTrustedCss = engine.cosmeticCssForHost("trusted.example.org").orEmpty()
        assertFalse(bareTrustedCss.contains(".cookie-wall"))

        val wwwTrustedCss = engine.cosmeticCssForHost("www.trusted.example.org").orEmpty()
        assertFalse(wwwTrustedCss.contains(".cookie-wall"))
    }
}
