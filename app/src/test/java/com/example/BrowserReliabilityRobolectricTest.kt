package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Base64
import android.view.View
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.BrowserPreferences
import com.example.core.di.AppContainer
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitWebViewPool
import com.example.feature.browser.webview.WebHitTestHelper
import com.example.feature.browser.webview.WebViewCallbacks
import com.example.feature.downloads.engine.ChunkedDownloadEngine
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserReliabilityRobolectricTest {

    @Test
    fun chunkedDownloadEngine_savesBase64DataUriToStagingFile() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val rawBytes = "orbit-inline-image-payload".toByteArray(Charsets.UTF_8)
            val encoded = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
            val dataUri = "data:image/png;base64,$encoded"

            val engine = ChunkedDownloadEngine(OkHttpClient())
            val result = engine.downloadToStaging(
                context = context,
                downloadId = 901L,
                url = dataUri,
                fileName = "inline.png",
                requestedChunks = 4,
                existingStagingPath = "",
                isStopped = { false },
                onProgress = {}
            )

            assertTrue(result.stagingFile.exists())
            assertEquals("image/png", result.mimeType)
            assertEquals(rawBytes.size.toLong(), result.bytesDownloaded)
            assertArrayEquals(rawBytes, result.stagingFile.readBytes())
            result.stagingFile.delete()
        }
    }

    @Test
    fun webHitTestHelper_resolveCssScaleUsesZoomedScaleOrDensityFallback() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val zoomedWebView = object : WebView(activity) {
            @Deprecated("Deprecated in Java")
            override fun getScale(): Float = 2.5f
        }
        assertEquals(2.5f, WebHitTestHelper.resolveCssScale(zoomedWebView), 0.001f)

        val unscaledWebView = object : WebView(activity) {
            @Deprecated("Deprecated in Java")
            override fun getScale(): Float = 0f
        }
        assertTrue(WebHitTestHelper.resolveCssScale(unscaledWebView) > 0f)
    }

    @Test
    fun browserViewModel_pendingLoadsAndColdStartIntentPreserveNewTab() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        // Simulate ACTION_VIEW cold-start arriving before restoreInitialTabs finishes
        viewModel.openUrlInNewTab("https://orbit.example/intent-launch")
        val earlyTab = requireNotNull(viewModel.uiState.value.activeTab)
        assertEquals("https://orbit.example/intent-launch", earlyTab.url)
        assertEquals("https://orbit.example/intent-launch", viewModel.consumePendingLoad(earlyTab.id))
        assertNull(viewModel.consumePendingLoad(earlyTab.id))

        // Calling restoreInitialTabs() coroutine settles asynchronously; intent tab stays active
        Thread.sleep(250)
        assertEquals("https://orbit.example/intent-launch", viewModel.uiState.value.activeTab?.url)
        viewModel.closeAllTabs()
    }

    @Test
    fun webViewPool_onUrlHistoryUpdatedInvalidatesPreviousUrlPreview() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val pool = OrbitWebViewPool(
            contentBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(
                    requestUrl: String,
                    documentHost: String?,
                    category: WebResourceCategory
                ): BlockDecision = BlockDecision(shouldBlock = false)

                override fun cosmeticCssForHost(host: String?): String? = null
            }
        )
        val forwardingCallbacks = object : WebViewCallbacks {
            override fun onPageStarted(tabId: String, url: String) {}
            override fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean) {}
            override fun onProgressChanged(tabId: String, progress: Int) {}
            override fun onTitleReceived(tabId: String, title: String) {}
            override fun onTrackerBlocked(tabId: String) {}
            override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) {}
            override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) {}
            override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) {}
        }
        val tab = BrowserTabModel(id = "pool-tab-1", url = "https://example.com/one")
        val webView = pool.getOrCreate(
            context = activity,
            tab = tab,
            preferences = BrowserPreferences(tabPreviewEnabled = true),
            callbacks = forwardingCallbacks
        )
        webView.visibility = View.VISIBLE
        activity.setContentView(webView)
        webView.measure(
            View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        )
        webView.layout(0, 0, 480, 800)
        webView.left = 0
        webView.top = 0
        webView.right = 480
        webView.bottom = 800

        // Store a preview at page-one
        val bmp = Bitmap.createBitmap(120, 200, Bitmap.Config.RGB_565).apply {
            Canvas(this).drawColor(Color.RED)
        }
        pool.previewStore.captureFromWebView(
            tabId = tab.id,
            webView = object : WebView(activity) {
                override fun isAttachedToWindow(): Boolean = true
                override fun getUrl(): String = "https://example.com/one"
                override fun draw(canvas: Canvas) {
                    canvas.drawBitmap(bmp, 0f, 0f, null)
                }
            }.apply {
                visibility = View.VISIBLE
                layout(0, 0, 120, 200)
                left = 0
                top = 0
                right = 120
                bottom = 200
            },
            force = true
        )
        assertNotNull(pool.getPreviewBitmap(tab.id, "https://example.com/one"))

        // Navigating to /two invalidates /one preview immediately
        pool.previewStore.invalidateIfUrlChanged(tab.id, "https://example.com/two")
        assertNull(pool.getPreviewBitmap(tab.id, "https://example.com/one"))
        assertNull(pool.getPreviewBitmap(tab.id, "https://example.com/two"))
        pool.destroyAll()
    }

    @Test
    fun browserViewModel_liveWebsiteTabNavigatesToNewTypedUrlAndKeepsItAcrossBlur() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        viewModel.openUrlInNewTab("https://old-site.example/page")
        val tabId = requireNotNull(viewModel.uiState.value.activeTab).id
        assertEquals("https://old-site.example/page", viewModel.consumePendingLoad(tabId))

        // User taps the URL bar on an active website tab, types a new URL, and submits before clearFocus
        viewModel.onOmniboxFocusChanged(true)
        viewModel.onOmniboxTextChanged("new-destination.org")
        viewModel.submitOmnibox("new-destination.org")
        // Duplicate focus-loss callback fires after submit (isOmniboxFocused is already false)
        viewModel.onOmniboxFocusChanged(false)

        val updatedTab = viewModel.uiState.value.activeTab
        assertEquals("https://new-destination.org", updatedTab?.url)
        assertEquals("https://new-destination.org", viewModel.uiState.value.omniboxText)
        assertEquals("https://new-destination.org", viewModel.consumePendingLoad(tabId))
        viewModel.closeAllTabs()
    }
}
