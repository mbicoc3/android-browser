package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.datastore.ShieldUpdateInterval
import com.example.core.network.NetworkClientFactory
import com.example.core.ui.theme.OrbitBrowserTheme
import android.net.Uri
import android.webkit.WebResourceRequest
import androidx.activity.ComponentActivity
import com.example.core.datastore.BrowserPreferences
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.webview.OrbitWebViewFactory
import com.example.feature.browser.webview.WebViewCallbacks
import com.example.feature.shield.engine.NativeAdblockBackend
import com.example.feature.shield.engine.OrbitFilterEngine
import com.example.feature.shield.model.ShieldEngineStats
import com.example.feature.shield.repository.ShieldRepository
import com.example.feature.shield.ui.ShieldAutoUpdateSection
import com.example.feature.shield.ui.ShieldScreen
import com.example.feature.shield.viewmodel.ShieldViewModel
import com.example.feature.shield.worker.FilterListSyncWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ShieldSyncAndNativeEngineTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: OrbitDatabase
    private lateinit var dataStore: BrowserPreferencesDataStore
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dataStore = BrowserPreferencesDataStore(context)
        runBlocking {
            dataStore.setShieldUpdateInterval(ShieldUpdateInterval.WEEKLY)
            dataStore.setShieldSyncWifiOnly(true)
            dataStore.setShieldUseNativeRust(true)
        }
        workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(FilterListSyncWorker.UNIQUE_PERIODIC_SYNC)
    }

    @After
    fun tearDown() {
        workManager.cancelUniqueWork(FilterListSyncWorker.UNIQUE_PERIODIC_SYNC)
        runBlocking {
            dataStore.setShieldUpdateInterval(ShieldUpdateInterval.WEEKLY)
            dataStore.setShieldSyncWifiOnly(true)
            dataStore.setShieldUseNativeRust(true)
        }
        shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    @Test
    fun preferences_shieldUpdateAndNativeDefaults_persistAcrossChanges() {
        runBlocking {
            val initial = dataStore.preferencesFlow.first()
            assertEquals(ShieldUpdateInterval.WEEKLY, initial.shieldUpdateInterval)
            assertTrue(initial.shieldSyncWifiOnly)
            assertTrue(initial.shieldUseNativeRust)

            dataStore.setShieldUpdateInterval(ShieldUpdateInterval.EVERY_3_DAYS)
            dataStore.setShieldSyncWifiOnly(false)
            dataStore.setShieldUseNativeRust(false)

            val updated = dataStore.preferencesFlow.first()
            assertEquals(ShieldUpdateInterval.EVERY_3_DAYS, updated.shieldUpdateInterval)
            assertFalse(updated.shieldSyncWifiOnly)
            assertFalse(updated.shieldUseNativeRust)

            assertEquals(ShieldUpdateInterval.DAILY, ShieldUpdateInterval.fromDays(1))
            assertEquals(ShieldUpdateInterval.MANUAL_ONLY, ShieldUpdateInterval.fromDays(0))
        }
    }

    @Test
    fun orbitFilterEngine_delegatesToNativeBackendWhenPreferred_andReleasesWhenDisabled() {
        val fakeBackend = object : NativeAdblockBackend {
            var releaseCalls = 0
            var rebuildCalls = 0
            var active = false

            override fun isAvailable(): Boolean = true

            override fun rebuildEngine(serializedRules: String): Boolean {
                rebuildCalls++
                active = serializedRules.contains("custom-tracker.test")
                return active
            }

            override fun checkNetworkUrl(url: String, sourceUrl: String, requestType: String): Boolean? {
                return if (active && url.contains("native-only-hit.test")) true else null
            }

            override fun cosmeticCssForUrl(url: String): String? {
                return if (active && url.contains("example.com")) ".native-ad { display: none !important; }" else null
            }

            override fun releaseEngine() {
                releaseCalls++
                active = false
            }
        }

        val engine = OrbitFilterEngine(nativeBackend = fakeBackend)
        engine.reloadRules(
            sources = listOf("Custom" to listOf("||custom-tracker.test^", "example.com##.kotlin-ad")),
            customRules = emptyList(),
            preferNativeEngine = true
        )

        val nativeStats = engine.getStats()
        assertTrue(nativeStats.nativeBinaryBundled)
        assertTrue(nativeStats.isNativeRustActive)
        assertEquals(1, fakeBackend.rebuildCalls)
        assertTrue(
            engine.evaluateRequest(
                requestUrl = "https://native-only-hit.test/tracker.js",
                documentHost = "example.com",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
        assertTrue(engine.cosmeticCssForHost("example.com").orEmpty().contains(".native-ad"))

        // Switching native preference off releases native engine and restores Kotlin ABP + Cosmetic
        engine.reloadRules(
            sources = listOf("Custom" to listOf("||custom-tracker.test^", "example.com##.kotlin-ad")),
            customRules = emptyList(),
            preferNativeEngine = false
        )
        val kotlinStats = engine.getStats()
        assertTrue(kotlinStats.nativeBinaryBundled)
        assertFalse(kotlinStats.isNativeRustActive)
        assertEquals(1, fakeBackend.releaseCalls)
        assertFalse(
            engine.evaluateRequest(
                requestUrl = "https://native-only-hit.test/tracker.js",
                documentHost = "example.com",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
        assertTrue(
            engine.evaluateRequest(
                requestUrl = "https://custom-tracker.test/pixel.js",
                documentHost = "example.com",
                category = WebResourceCategory.SCRIPT
            ).shouldBlock
        )
        assertTrue(engine.cosmeticCssForHost("example.com").orEmpty().contains(".kotlin-ad"))
    }

    @Test
    fun shieldRepository_reschedulesAndCancelsWorkManagerPeriodicSync() {
        runBlocking {
            val api = NetworkClientFactory.createFilterListApi(NetworkClientFactory.sharedOkHttpClient)
            val repo = ShieldRepository(
                appContext = context,
                filterListDao = db.filterListDao(),
                filterRuleDao = db.filterRuleDao(),
                filterListApi = api,
                filterEngine = OrbitFilterEngine(),
                preferencesDataStore = dataStore,
                workManager = workManager
            )

            repo.setShieldUpdateInterval(ShieldUpdateInterval.DAILY)
            repo.setShieldSyncWifiOnly(false)
            val dailyInfo = workManager
                .getWorkInfosForUniqueWork(FilterListSyncWorker.UNIQUE_PERIODIC_SYNC)
                .get()
                .firstOrNull()
            assertNotNull(dailyInfo)
            assertEquals(WorkInfo.State.ENQUEUED, dailyInfo!!.state)

            repo.setShieldUpdateInterval(ShieldUpdateInterval.MANUAL_ONLY)
            val cancelledInfo = workManager
                .getWorkInfosForUniqueWork(FilterListSyncWorker.UNIQUE_PERIODIC_SYNC)
                .get()
                .firstOrNull()
            assertTrue(cancelledInfo == null || cancelledInfo.state == WorkInfo.State.CANCELLED)
        }
    }

    @Test
    fun shieldScreen_rendersAutoUpdateControls_andNativeEngineStates() {
        val api = NetworkClientFactory.createFilterListApi(NetworkClientFactory.sharedOkHttpClient)
        val repo = ShieldRepository(
            appContext = context,
            filterListDao = db.filterListDao(),
            filterRuleDao = db.filterRuleDao(),
            filterListApi = api,
            filterEngine = OrbitFilterEngine(),
            preferencesDataStore = dataStore,
            workManager = workManager
        )
        val vm = ShieldViewModel(repo)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ShieldScreen(viewModel = vm, onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shield_list")
            .performScrollToNode(hasTestTag("shield_interval_daily"))
        composeRule.onNodeWithTag("shield_interval_daily").assertIsDisplayed()

        composeRule.onNodeWithTag("shield_list")
            .performScrollToNode(hasTestTag("shield_wifi_only_switch"))
        composeRule.onNodeWithTag("shield_wifi_only_switch").assertIsDisplayed()
        composeRule.onNodeWithTag("shield_wifi_only_switch").assertIsEnabled()

        composeRule.onNodeWithTag("shield_list")
            .performScrollToNode(hasTestTag("shield_native_rust_status_card"))
        composeRule.onNodeWithTag("shield_native_rust_status_card").assertIsDisplayed()

        // Selecting Manual-Only disables Wi-Fi-only switch since background auto-sync is off
        composeRule.onNodeWithTag("shield_list")
            .performScrollToNode(hasTestTag("shield_interval_manual_only"))
        composeRule.onNodeWithTag("shield_interval_manual_only").performClick()
        composeRule.onNodeWithTag("shield_list")
            .performScrollToNode(hasTestTag("shield_wifi_only_switch"))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            runCatching {
                SemanticsProperties.Disabled in
                    composeRule.onNodeWithTag("shield_wifi_only_switch").fetchSemanticsNode().config
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("shield_wifi_only_switch").assertIsNotEnabled()

        // Re-selecting Daily re-enables Wi-Fi-only switch
        composeRule.onNodeWithTag("shield_list")
            .performScrollToNode(hasTestTag("shield_interval_daily"))
        composeRule.onNodeWithTag("shield_interval_daily").performClick()
        composeRule.onNodeWithTag("shield_list")
            .performScrollToNode(hasTestTag("shield_wifi_only_switch"))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            runCatching {
                SemanticsProperties.Disabled !in
                    composeRule.onNodeWithTag("shield_wifi_only_switch").fetchSemanticsNode().config
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("shield_wifi_only_switch").assertIsEnabled()
    }

    @Test
    fun shieldAutoUpdateSection_showsInteractiveNativeSwitchWhenLibraryBundled() {
        var latestNativePref = true
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ShieldAutoUpdateSection(
                    updateInterval = ShieldUpdateInterval.WEEKLY,
                    syncWifiOnly = true,
                    lastSyncedAt = 1_700_000_000_000L,
                    useNativeRust = true,
                    stats = ShieldEngineStats(
                        backendLabel = "Brave adblock-rust (JNI)",
                        isNativeRustActive = true,
                        nativeBinaryBundled = true,
                        networkBlockRuleCount = 42,
                        exceptionRuleCount = 3,
                        cosmeticRuleCount = 12
                    ),
                    onUpdateIntervalChange = {},
                    onSyncWifiOnlyChange = {},
                    onUseNativeRustChange = { latestNativePref = it }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shield_native_rust_switch").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse(latestNativePref)
    }

    @Test
    fun orbitFilterEngine_passes20kRulesToNativeAndReportsNativeRuleStats() {
        var rebuiltLineCount = 0
        val fakeBackend = object : NativeAdblockBackend {
            var active = false
            override fun isAvailable(): Boolean = true
            override fun rebuildEngine(serializedRules: String): Boolean {
                rebuiltLineCount = serializedRules.lineSequence().count { it.isNotBlank() }
                active = true
                return true
            }
            override fun checkNetworkUrl(url: String, sourceUrl: String, requestType: String): Boolean? = null
            override fun cosmeticCssForUrl(url: String): String? = null
            override fun releaseEngine() {
                active = false
            }
        }

        val engine = OrbitFilterEngine(nativeBackend = fakeBackend)
        val syncedRules = buildList {
            repeat(19_500) { idx -> add("||ad-$idx.example.net^") }
            add("/regex-[0-9]+/")
            repeat(499) { idx -> add("site.example##.cosmetic-$idx") }
            add("site.example#@#.unhide-banner")
        }
        engine.reloadRules(
            sources = listOf("EasyList" to syncedRules),
            customRules = listOf("@@||trusted.example.net/path*"),
            preferNativeEngine = true
        )

        // All 20,001 synced rules + 1 custom rule must reach native Rust (not capped at 15,000)
        assertEquals(20_002, rebuiltLineCount)
        val stats = engine.getStats()
        assertTrue(stats.isNativeRustActive)
        // Native stats reflect all submitted rules (including regex block, non-domain exception, and #@# cosmetic)
        assertEquals(19_501, stats.networkBlockRuleCount)
        assertEquals(1, stats.exceptionRuleCount)
        assertEquals(500, stats.cosmeticRuleCount)
    }

    @Test
    fun webViewFactory_tracksMainFrameHostWithShieldOff_andReinjectsCosmeticOnSpaNavigation() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        var prefs = BrowserPreferences(
            blockTrackers = false,
            cosmeticFilteringEnabled = true,
            javaScriptEnabled = true
        )
        val evaluatedDocHosts = mutableListOf<String?>()
        val cosmeticHosts = mutableListOf<String?>()
        val blocker = object : ContentBlockerEngine {
            override fun evaluateRequest(
                requestUrl: String,
                documentHost: String?,
                category: WebResourceCategory
            ): BlockDecision {
                evaluatedDocHosts.add(documentHost)
                return BlockDecision(shouldBlock = false)
            }

            override fun cosmeticCssForHost(host: String?): String? {
                cosmeticHosts.add(host)
                return ".ad-slot { display: none !important; }"
            }
        }
        val callbacks = object : WebViewCallbacks {
            override fun onPageStarted(tabId: String, url: String) {}
            override fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean) {}
            override fun onProgressChanged(tabId: String, progress: Int) {}
            override fun onTitleReceived(tabId: String, title: String) {}
            override fun onTrackerBlocked(tabId: String) {}
            override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) {}
            override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) {}
            override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) {}
        }
        val webView = OrbitWebViewFactory.createWebView(
            context = activity,
            tabId = "shield-host-tab",
            isIncognito = false,
            isDesktopMode = false,
            preferencesProvider = { prefs },
            contentBlocker = blocker,
            callbacks = callbacks
        )
        val client = webView.webViewClient

        try {
            // 1. Main frame request arrives while blockTrackers == false -> host MUST still be recorded
            client.shouldInterceptRequest(
                webView,
                fakeRequest("https://portal.example.org/home", isMainFrame = true)
            )
            // Turn Shield on mid-session and fire subresource request without Referer header
            prefs = prefs.copy(blockTrackers = true)
            client.shouldInterceptRequest(
                webView,
                fakeRequest("https://cdn.tracker.net/tag.js", isMainFrame = false)
            )
            assertEquals("portal.example.org", evaluatedDocHosts.last())

            // 2. SPA navigation updates host & re-injects cosmetic CSS for new route host
            client.doUpdateVisitedHistory(webView, "https://app.portal.example.org/feed", false)
            assertTrue(cosmeticHosts.contains("app.portal.example.org"))

            client.shouldInterceptRequest(
                webView,
                fakeRequest("https://cdn.tracker.net/next.js", isMainFrame = false)
            )
            assertEquals("app.portal.example.org", evaluatedDocHosts.last())
        } finally {
            webView.destroy()
        }
    }

    private fun fakeRequest(url: String, isMainFrame: Boolean): WebResourceRequest =
        object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse(url)
            override fun isForMainFrame(): Boolean = isMainFrame
            override fun isRedirect(): Boolean = false
            override fun hasGesture(): Boolean = false
            override fun getMethod(): String = "GET"
            override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
        }
}
