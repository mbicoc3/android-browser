package com.example

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.example.app.OrbitNavHost
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.di.AppContainer
import com.example.core.navigation.BrowserRoutes
import com.example.core.network.DohProvider
import com.example.core.network.OrbitDohDns
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.GeckoSessionDelegates
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.WebEngineBackend
import com.example.core.webengine.WebEngineSession
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.extensions.engine.GeckoExtensionManager
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebRequestError
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExtensionsAmoNavigationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun extensionsBrowseAmo_navigatesToBrowser_resumesSession_andLoadsAmoUrlOnce() {
        val container = AppContainer(composeRule.activity)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        val loadCalls = CopyOnWriteArrayList<String>()
        val resumeCalls = AtomicInteger(0)

        val sessionPool = OrbitSessionPool(
            contentBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(
                    requestUrl: String,
                    documentHost: String?,
                    category: WebResourceCategory
                ): BlockDecision = BlockDecision(shouldBlock = false)

                override fun cosmeticCssForHost(host: String?): String? = null
            },
            sessionFactory = { _, _, _, _, _, _, _, _, _, _ ->
                object : WebEngineSession {
                    override val backend = WebEngineBackend.MOZILLA_GECKOVIEW
                    @Volatile private var _dispatched: String? = null
                    override val currentUrl: String? = null
                    override val currentTitle: String? = null
                    override val lastDispatchedUrl: String? get() = _dispatched

                    override fun loadUrl(url: String) {
                        _dispatched = url
                        loadCalls.add(url)
                    }

                    override fun reload() = Unit
                    override fun stopLoading() = Unit
                    override fun goBack() = Unit
                    override fun goForward() = Unit
                    override fun findAllAsync(query: String) = Unit
                    override fun findNext(forward: Boolean) = Unit
                    override fun clearMatches() = Unit
                    override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) {
                        onResult?.invoke(null)
                    }
                    override fun clearHttpCache() = Unit
                    override fun pauseSession() = Unit
                    override fun resumeSession() {
                        resumeCalls.incrementAndGet()
                    }
                    override fun saveSessionState(outState: Bundle): Boolean = false
                    override fun restoreSessionState(inState: Bundle): Boolean = false
                    override fun destroySession() = Unit
                }
            }
        )

        lateinit var navController: androidx.navigation.NavHostController
        composeRule.setContent {
            navController = rememberNavController()
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                OrbitNavHost(
                    navController = navController,
                    container = container,
                    browserViewModel = viewModel,
                    tabsStateProvider = { viewModel.uiState.value.let { it.tabs to it.activeTabId } },
                    sessionPool = sessionPool
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            viewModel.uiState.value.activeTab != null &&
                composeRule.onAllNodesWithTag("start_page_search_input").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.runOnUiThread {
            navController.navigate(BrowserRoutes.EXTENSIONS)
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("extensions_browse_amo_button").fetchSemanticsNodes().isNotEmpty()
        }

        // Simulate tapping Browse Add-ons (AMO) twice rapidly
        composeRule.onNodeWithTag("extensions_browse_amo_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Navigated back to BrowserScreen (not stuck on Extensions or Start Page)
        assertEquals(BrowserRoutes.BROWSER, navController.currentBackStackEntry?.destination?.route)
        val activeTab = requireNotNull(viewModel.uiState.value.activeTab)
        assertEquals(GeckoExtensionManager.AMO_ANDROID_HOME_URL, activeTab.url)
        assertFalse(UrlUtils.isStartPage(activeTab.url))
        assertEquals(GeckoExtensionManager.AMO_ANDROID_HOME_URL, viewModel.uiState.value.omniboxText)

        // BrowserWebViewport attached, resumed session, and dispatched AMO URL exactly once
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            loadCalls.isNotEmpty()
        }
        // Trigger a progress recomposition to verify loadUrl is NOT aborted/re-dispatched
        composeRule.runOnUiThread {
            viewModel.onProgressChanged(activeTab.id, 35)
        }
        composeRule.waitForIdle()

        assertEquals(listOf(GeckoExtensionManager.AMO_ANDROID_HOME_URL), loadCalls.toList())
        assertTrue("Expected active WebEngineSession to be resumed", resumeCalls.get() >= 1)

        sessionPool.destroyAll()
        viewModel.closeAllTabs()
    }

    @Test
    fun webCallbackHandler_ignoresInitialAboutBlankAndEmptyFinish_keepingAmoTabLive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        try {
            viewModel.openUrlInNewTab(GeckoExtensionManager.AMO_ANDROID_HOME_URL, isIncognito = false)
            val tabId = requireNotNull(viewModel.uiState.value.activeTab?.id)

            // Engine emits initial about:blank start/stop before AMO bytes arrive
            viewModel.onPageStarted(tabId, "about:blank")
            viewModel.onUrlHistoryUpdated(tabId, "about:blank", false, false, false, null)
            viewModel.onPageFinished(tabId, "", "", false, false)

            val tab = requireNotNull(viewModel.uiState.value.activeTab)
            assertEquals(GeckoExtensionManager.AMO_ANDROID_HOME_URL, tab.url)
            assertFalse(UrlUtils.isStartPage(tab.url))
            assertEquals(GeckoExtensionManager.AMO_ANDROID_HOME_URL, viewModel.uiState.value.omniboxText)
        } finally {
            viewModel.closeAllTabs()
        }
    }

    @Test
    fun geckoSessionDelegates_guardsSpuriousBlankAndBuildsStyledErrorDataUri() {
        assertTrue(
            GeckoSessionDelegates.shouldIgnoreSpuriousBlankNavigation(
                incomingUrl = "about:blank",
                currentOrPendingUrl = GeckoExtensionManager.AMO_ANDROID_HOME_URL
            )
        )
        assertTrue(
            GeckoSessionDelegates.shouldIgnoreSpuriousBlankNavigation(
                incomingUrl = "",
                currentOrPendingUrl = GeckoExtensionManager.AMO_ANDROID_HOME_URL
            )
        )
        assertFalse(
            GeckoSessionDelegates.shouldIgnoreSpuriousBlankNavigation(
                incomingUrl = GeckoExtensionManager.AMO_ANDROID_HOME_URL,
                currentOrPendingUrl = GeckoExtensionManager.AMO_ANDROID_HOME_URL
            )
        )

        val err = WebRequestError(
            WebRequestError.ERROR_UNKNOWN_HOST,
            WebRequestError.ERROR_CATEGORY_NETWORK
        )
        val dataUri = GeckoSessionDelegates.buildLoadErrorHtmlDataUri(
            "https://addons.mozilla.org/android/?q=<test>&ok=1#top",
            err
        )
        assertTrue(dataUri.startsWith("data:text/html;charset=utf-8,"))
        val decoded = android.net.Uri.decode(dataUri.removePrefix("data:text/html;charset=utf-8,"))
        assertTrue(decoded.contains("orbit-load-error-page"))
        assertTrue(decoded.contains("Try Again"))
        assertTrue(decoded.contains("&lt;test&gt;"))
        assertTrue(decoded.contains("ERR_NAME_NOT_RESOLVED"))
        assertTrue(decoded.contains("addons.mozilla.org"))
    }

    @Test
    fun errorPageBuilder_respectsDarkIncognitoThemes_andMapsSecurityAndUnknownCodes() {
        val unknownErr = WebRequestError(
            WebRequestError.ERROR_UNKNOWN,
            WebRequestError.ERROR_CATEGORY_UNKNOWN
        )
        val darkHtml = android.net.Uri.decode(
            GeckoSessionDelegates.buildLoadErrorHtmlDataUri(
                uri = "https://example.org/path",
                error = unknownErr,
                isDarkTheme = true,
                isIncognito = true
            ).removePrefix("data:text/html;charset=utf-8,")
        )
        assertTrue(darkHtml.contains("data-theme=\"dark\""))
        assertTrue(darkHtml.contains("data-incognito=\"true\""))
        assertTrue(darkHtml.contains("This site can&#39;t be reached"))
        assertTrue(darkHtml.contains("ERR_LOAD_FAILED · 17"))
        assertTrue(darkHtml.contains("--bg:#181622"))
        assertTrue(darkHtml.contains("--fg:#F4F5F7"))

        val certErr = WebRequestError(
            WebRequestError.ERROR_SECURITY_BAD_CERT,
            WebRequestError.ERROR_CATEGORY_SECURITY
        )
        val lightSecurityHtml = android.net.Uri.decode(
            GeckoSessionDelegates.buildLoadErrorHtmlDataUri(
                uri = "about:blank",
                error = certErr,
                isDarkTheme = false,
                isIncognito = false
            ).removePrefix("data:text/html;charset=utf-8,")
        )
        assertTrue(lightSecurityHtml.contains("data-theme=\"light\""))
        assertTrue(lightSecurityHtml.contains("data-tone=\"danger\""))
        assertTrue(lightSecurityHtml.contains("Connection isn&#39;t private"))
        assertTrue(lightSecurityHtml.contains("ERR_CERT_AUTHORITY_INVALID"))
        assertTrue(!lightSecurityHtml.contains("class=\"btn-primary\""))
    }

    @Test
    fun orbitDohDns_resolveForUnblock_failsOverFastOnDeadPrimaryAndCachesCooldown() {
        val requests = CopyOnWriteArrayList<String>()
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requests.add(url)
                if (url.contains("cloudflare-dns.com")) {
                    throw IOException("Simulated ISP DoH block")
                }
                val packet = buildDnsAResponse(byteArrayOf(104, 18, 20, 226.toByte()))
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(packet.toResponseBody("application/dns-message".toMediaType()))
                    .build()
            }
            .build()

        val dohDns = OrbitDohDns(
            initialProvider = DohProvider.CLOUDFLARE,
            systemFallback = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = emptyList()
            },
            customDohHttpClient = mockClient
        )

        val resolved = dohDns.resolveForUnblock("addons.mozilla.org")
        assertEquals(listOf("104.18.20.226"), resolved.mapNotNull { it.hostAddress })
        // Cloudflare failed once (did NOT waste an extra AAAA call) and immediately failed over to Google
        assertEquals(1, requests.count { it.contains("cloudflare-dns.com") })
        assertEquals(1, requests.count { it.contains("dns.google") })

        // Second lookup for a different host skips blocked Cloudflare during cooldown
        requests.clear()
        val resolvedSecond = dohDns.resolveForUnblock("mozilla.org")
        assertNotNull(resolvedSecond)
        assertEquals(0, requests.count { it.contains("cloudflare-dns.com") })
        assertEquals(1, requests.count { it.contains("dns.google") })
    }

    private fun buildDnsAResponse(ipv4Bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(32)
        // Header: txId=1, flags=0x8180 (response, noerror), qd=0, an=1, ns=0, ar=0
        out.write(0x00); out.write(0x01)
        out.write(0x81); out.write(0x80)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        // Answer RR: root name (0x00), TYPE_A (1), CLASS_IN (1), TTL (120), RDLEN (4), IP
        out.write(0x00)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x00); out.write(0x00); out.write(0x78)
        out.write(0x00); out.write(0x04)
        out.write(ipv4Bytes)
        return out.toByteArray()
    }
}
