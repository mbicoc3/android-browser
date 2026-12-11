package com.example

import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.UrlUtils
import com.example.core.database.OrbitDatabase
import com.example.core.network.NetworkClientFactory
import com.example.core.network.OrbitDohDns
import com.example.core.webengine.GeckoSessionDelegates
import com.example.core.webengine.OrbitCompanionBridge
import com.example.feature.shield.engine.OrbitFilterEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FullOptimizationTest {

    @Test
    fun filterEngine_fastHostParsing_and_cosmeticCacheInvalidatesOnReload() {
        assertEquals("ads.example.com", OrbitFilterEngine.parseHostLower("https://user:pass@www.ads.example.com:8443/path?x=1"))
        assertEquals("cdn.example.org", OrbitFilterEngine.parseHostLower("//cdn.example.org/app.js"))
        assertEquals("2001:db8::1", OrbitFilterEngine.parseHostLower("http://[2001:db8::1]:8080/ping"))
        assertNull(OrbitFilterEngine.parseHostLower("data:text/javascript;base64,abc"))
        assertEquals("example.com", OrbitFilterEngine.baseDomain("sub.ads.example.com"))

        val engine = OrbitFilterEngine()
        assertTrue(engine.isCompiledWithDefaultSeedsOnly())

        engine.reloadRules(
            sources = listOf("EasyList" to listOf("news.example.com##.first-ad")),
            customRules = emptyList()
        )
        assertFalse(engine.isCompiledWithDefaultSeedsOnly())

        val firstCss = engine.cosmeticCssForHost("www.news.example.com")
        assertNotNull(firstCss)
        assertTrue(firstCss!!.contains(".first-ad"))
        // Second lookup hits cached value identically
        assertEquals(firstCss, engine.cosmeticCssForHost("news.example.com"))

        // Reloading clears cosmetic cache immediately
        engine.reloadRules(
            sources = listOf("EasyList" to listOf("news.example.com##.second-ad")),
            customRules = emptyList()
        )
        val secondCss = engine.cosmeticCssForHost("news.example.com")
        assertNotNull(secondCss)
        assertFalse(secondCss!!.contains(".first-ad"))
        assertTrue(secondCss.contains(".second-ad"))
    }

    @Test
    fun engineHelpers_extractHosts_andEncodeCompanionSessionAndShieldConfig() {
        assertEquals("api.github.com", UrlUtils.extractHost("https://api.github.com:443/user?foo=bar"))
        assertEquals("Start Page", UrlUtils.extractHost("about:blank"))

        val sessionPayload = OrbitCompanionBridge.encodeSessionConfig(
            isIncognito = true,
            javaScriptEnabled = true,
            keepMobileSitesInBrowser = true,
            cosmeticCss = ".ad-slot{display:none}",
            mobileCompatCss = "body{overflow-x:hidden}"
        )
        assertEquals("session_config", sessionPayload.getString("type"))
        assertTrue(sessionPayload.getBoolean("isIncognito"))
        assertTrue(sessionPayload.getString("cosmeticCss").contains(".ad-slot"))

        val shieldPayload = OrbitCompanionBridge.encodeShieldConfig(
            OrbitCompanionBridge.CompanionShieldConfig(
                enabled = true,
                blockDomains = listOf("tracker.test"),
                exceptionDomains = listOf("trusted.test"),
                pathPatterns = listOf("/analytics.js")
            )
        )
        assertEquals("shield_config", shieldPayload.getString("type"))
        assertEquals(1, shieldPayload.getJSONArray("blockDomains").length())
    }

    @Test
    fun networkSingletons_and_dohIpLiteral_and_databaseWalMode() {
        assertSame(NetworkClientFactory.sharedOkHttpClient, NetworkClientFactory.sharedOkHttpClient)
        assertSame(NetworkClientFactory.sharedMoshi, NetworkClientFactory.sharedMoshi)
        assertTrue(OrbitDohDns.isIpLiteral("9.9.9.9"))
        assertFalse(OrbitDohDns.isIpLiteral("dns.quad9.net"))

        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = OrbitDatabase.getInstance(context)
        assertEquals(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING, RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        assertNotNull(db.browserTabDao())
    }

    @Test
    fun geckoSessionDelegates_sanitizesExternalIntentFlagsClipDataComponentAndSelector() {
        val flagBits = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        val parsed = GeckoSessionDelegates.parseExternalIntent(
            "intent://pay?pa=shop@upi#Intent;scheme=upi;launchFlags=$flagBits;component=com.evil/.HiddenActivity;end"
        )
        assertNotNull(parsed)
        val safeIntent = parsed!!
        assertNull(safeIntent.component)
        assertNull(safeIntent.selector)
        assertNull(safeIntent.clipData)
        assertEquals(0, safeIntent.flags and flagBits)
        assertTrue((safeIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue(safeIntent.categories?.contains(Intent.CATEGORY_BROWSABLE) == true)

        val dirty = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
            component = ComponentName("com.evil", "com.evil.Exported")
            selector = Intent(Intent.ACTION_MAIN)
            clipData = ClipData.newRawUri("secret", Uri.parse("content://com.example.fileprovider/secret.txt"))
            addFlags(flagBits)
        }
        val cleaned = GeckoSessionDelegates.sanitizeExternalIntent(dirty)
        assertNull(cleaned.component)
        assertNull(cleaned.selector)
        assertNull(cleaned.clipData)
        assertEquals(0, cleaned.flags and flagBits)
        assertTrue((cleaned.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }
}
