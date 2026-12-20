package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.webengine.HttpsFirstPolicy
import com.example.core.webengine.HttpsFirstSessionTracker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HttpsFirstSecurityTest {

    private lateinit var tracker: HttpsFirstSessionTracker

    @Before
    fun setUp() {
        tracker = HttpsFirstSessionTracker(maxTrackedHosts = 4, maxTrackedUpgrades = 4)
        HttpsFirstPolicy.defaultTracker.clear()
    }

    @After
    fun tearDown() {
        tracker.clear()
        HttpsFirstPolicy.defaultTracker.clear()
    }

    @Test
    fun androidManifest_disablesGlobalCleartextAndSetsNetworkSecurityConfig() {
        val manifestFile = resolveProjectFile("src/main/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val appEl = doc.getElementsByTagName("application").item(0) as Element

        assertEquals(
            "Manifest must not globally enable usesCleartextTraffic",
            "",
            appEl.getAttribute("android:usesCleartextTraffic")
        )
        assertEquals(
            "@xml/network_security_config",
            appEl.getAttribute("android:networkSecurityConfig")
        )
    }

    @Test
    fun networkSecurityConfig_deniesCleartextByDefaultAndAllowsOnlyLoopback() {
        val configFile = resolveProjectFile("src/main/res/xml/network_security_config.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(configFile)

        val baseConfigs = doc.getElementsByTagName("base-config")
        assertEquals(1, baseConfigs.length)
        val baseEl = baseConfigs.item(0) as Element
        assertEquals("false", baseEl.getAttribute("cleartextTrafficPermitted"))

        val domainConfigs = doc.getElementsByTagName("domain-config")
        assertEquals(1, domainConfigs.length)
        val domainConfigEl = domainConfigs.item(0) as Element
        assertEquals("true", domainConfigEl.getAttribute("cleartextTrafficPermitted"))

        val domains = mutableSetOf<String>()
        val domainNodes = domainConfigEl.getElementsByTagName("domain")
        for (i in 0 until domainNodes.length) {
            val d = domainNodes.item(i) as Element
            assertEquals("false", d.getAttribute("includeSubdomains"))
            domains += d.textContent.trim()
        }
        assertEquals(setOf("127.0.0.1", "localhost"), domains)
    }

    @Test
    fun httpsFirstPolicy_upgradesPublicHttpAndPreservesUrlComponents() {
        assertTrue(HttpsFirstPolicy.shouldUpgradeToHttps("http://example.com", true))
        assertFalse(HttpsFirstPolicy.shouldUpgradeToHttps("http://example.com", false))
        assertFalse(HttpsFirstPolicy.shouldUpgradeToHttps("https://example.com", true))

        assertEquals(
            "https://example.com/path/page?a=1&b=2#top",
            HttpsFirstPolicy.upgradeHttpToHttps("http://example.com/path/page?a=1&b=2#top")
        )
        assertEquals(
            "https://example.com/login",
            HttpsFirstPolicy.upgradeHttpToHttps("http://example.com:80/login")
        )
        assertEquals(
            "https://example.com:8080/api",
            HttpsFirstPolicy.upgradeHttpToHttps("http://example.com:8080/api")
        )
    }

    @Test
    fun httpsFirstPolicy_exemptsLoopbackLanAndLocalDomains() {
        val localUrls = listOf(
            "http://localhost:3000/app",
            "http://127.0.0.1:8080/",
            "http://[::1]:5173/",
            "http://10.0.0.1/admin",
            "http://192.168.1.1/",
            "http://172.16.5.4/status",
            "http://172.31.255.1/",
            "http://router.local/",
            "http://nas.home.arpa/"
        )
        localUrls.forEach { url ->
            assertFalse("Expected local/LAN URL to skip upgrade: $url", HttpsFirstPolicy.shouldUpgradeToHttps(url, true))
            assertFalse("Expected local/LAN URL not flagged as public insecure: $url", HttpsFirstPolicy.isInsecureHttpPage(url))
        }

        // 172.15.x.x and 172.32.x.x are public IPv4 ranges and must still upgrade.
        assertTrue(HttpsFirstPolicy.shouldUpgradeToHttps("http://172.15.0.1/", true))
        assertTrue(HttpsFirstPolicy.shouldUpgradeToHttps("http://172.32.0.1/", true))
        assertTrue(HttpsFirstPolicy.isInsecureHttpPage("http://example.com/login"))
    }

    @Test
    fun httpsFirstTracker_preventsRedirectLoopAndHonorsSessionAllowlist() {
        val tabId = "tab-1"
        val httpUrl = "http://legacy.example/info"
        val upgraded = HttpsFirstPolicy.resolveNavigationUpgrade(
            tabId = tabId,
            rawUrl = httpUrl,
            httpsFirstEnabled = true,
            isRedirect = false,
            tracker = tracker
        )
        assertEquals("https://legacy.example/info", upgraded)

        // Server redirects back to HTTP during active upgrade -> do not loop; emit fallback offer.
        val redirectDecision = HttpsFirstPolicy.resolveNavigationUpgrade(
            tabId = tabId,
            rawUrl = httpUrl,
            httpsFirstEnabled = true,
            isRedirect = true,
            tracker = tracker
        )
        assertNull(redirectDecision)
        val offer = tracker.failedUpgradeOffers.value[tabId]
        assertNotNull(offer)
        assertEquals(httpUrl, offer?.httpFallbackUrl)

        // User approves HTTP for this host -> subsequent navigation stays on HTTP cleanly.
        tracker.allowHttpHost(httpUrl)
        tracker.clearFailedUpgradeOffer(tabId)
        assertNull(
            HttpsFirstPolicy.resolveNavigationUpgrade(
                tabId = tabId,
                rawUrl = httpUrl,
                httpsFirstEnabled = true,
                isRedirect = false,
                tracker = tracker
            )
        )
        assertTrue(HttpsFirstPolicy.isInsecureHttpPage(httpUrl))

        // Host allowlist stays scoped to the exact host.
        assertTrue(HttpsFirstPolicy.shouldUpgradeToHttps("http://other.example/", true, tracker.allowedHttpHostsSnapshot()))

        // Re-enforcing HTTPS clears the exception and warning dismissal.
        tracker.dismissWarningForHost(httpUrl)
        assertTrue(tracker.isWarningDismissedForHost(httpUrl))
        tracker.disallowHttpHost(httpUrl)
        assertFalse(tracker.isHttpHostAllowed(httpUrl))
        assertFalse(tracker.isWarningDismissedForHost(httpUrl))
    }

    @Test
    fun httpsFirstTracker_consumeUpgradeFallbackOnceOnError() {
        val tabId = "tab-2"
        tracker.recordUpgradeAttempt(tabId, "https://broken.example/", "http://broken.example/")
        assertEquals(
            "http://broken.example/",
            tracker.consumeUpgradeFallback(tabId, "https://broken.example/")
        )
        assertNull(tracker.consumeUpgradeFallback(tabId, "https://broken.example/"))
    }

    @Test
    fun browserPreferences_httpsFirstDefaultsTrueAndPersists() = runBlocking {
        assertTrue(BrowserPreferences().httpsFirstMode)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = BrowserPreferencesDataStore(context)
        assertTrue(store.preferencesFlow.first().httpsFirstMode)

        store.setHttpsFirstMode(false)
        assertFalse(store.preferencesFlow.first().httpsFirstMode)

        store.setHttpsFirstMode(true)
        assertTrue(store.preferencesFlow.first().httpsFirstMode)
    }

    private fun resolveProjectFile(relativeFromApp: String): File {
        val direct = File(relativeFromApp)
        if (direct.exists()) return direct
        val fromRoot = File("app/$relativeFromApp")
        assertTrue("Missing file: $relativeFromApp", fromRoot.exists())
        return fromRoot
    }
}
