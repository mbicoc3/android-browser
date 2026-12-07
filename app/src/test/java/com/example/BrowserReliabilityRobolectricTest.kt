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
import androidx.room.Room
import com.example.core.database.OrbitDatabase
import com.example.core.database.entity.DownloadEntity
import com.example.core.database.entity.DownloadStatus
import com.example.feature.downloads.engine.ChunkedDownloadEngine
import com.example.feature.downloads.engine.DownloadFolderHelper
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
@Config(sdk = [33])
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
    fun chunkedDownloadEngine_streamsMultiBufferBase64AndPercentDataUris() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val largeRaw = ByteArray(150_000) { idx -> (idx * 31 + 7).toByte() }
            val encoded = Base64.encodeToString(largeRaw, Base64.NO_WRAP)
            val engine = ChunkedDownloadEngine(OkHttpClient())

            val b64Result = engine.downloadToStaging(
                context = context,
                downloadId = 902L,
                url = "data:application/octet-stream;base64,$encoded",
                fileName = "large.bin",
                requestedChunks = 4,
                existingStagingPath = "",
                isStopped = { false },
                onProgress = {}
            )
            assertEquals(largeRaw.size.toLong(), b64Result.bytesDownloaded)
            assertArrayEquals(largeRaw, b64Result.stagingFile.readBytes())
            b64Result.stagingFile.delete()

            val textResult = engine.downloadToStaging(
                context = context,
                downloadId = 903L,
                url = "data:text/plain,Hello%20Orbit%2B2026%21",
                fileName = "note.txt",
                requestedChunks = 1,
                existingStagingPath = "",
                isStopped = { false },
                onProgress = {}
            )
            assertEquals("Hello Orbit+2026!", textResult.stagingFile.readText())
            textResult.stagingFile.delete()
        }
    }

    @Test
    fun chunkedDownloadEngine_fallsBackCleanlyWhenServerIgnoresRangeWith200Ok() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val payload = ByteArray(640 * 1024) { idx -> (idx % 251).toByte() }
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (req.method.equals("HEAD", ignoreCase = true)) {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Accept-Ranges", "bytes")
                            .header("Content-Length", payload.size.toString())
                            .header("Content-Type", "application/octet-stream")
                            .body(ByteArray(0).toResponseBody())
                            .build()
                    } else {
                        // Server ignores Range header and returns full 200 OK body
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Length", payload.size.toString())
                            .body(payload.toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }
                }
                .build()

            val engine = ChunkedDownloadEngine(client)
            val result = engine.downloadToStaging(
                context = context,
                downloadId = 904L,
                url = "https://cdn.example.test/archive.bin",
                fileName = "archive.bin",
                requestedChunks = 4,
                existingStagingPath = "",
                isStopped = { false },
                onProgress = {}
            )

            assertEquals(payload.size.toLong(), result.bytesDownloaded)
            assertEquals(payload.size.toLong(), result.stagingFile.length())
            assertArrayEquals(payload, result.stagingFile.readBytes())
            DownloadFolderHelper.deleteStagingFiles(result.stagingFile.absolutePath)
        }
    }

    @Test
    fun chunkedDownloadEngine_pauseCheckpointAndResumeCompletesExactFile() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val payload = ByteArray(768 * 1024) { idx -> ((idx * 17) % 253).toByte() }
            val rangeCalls = AtomicInteger(0)
            val stopFlag = AtomicBoolean(false)

            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (req.method.equals("HEAD", ignoreCase = true)) {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Accept-Ranges", "bytes")
                            .header("Content-Length", payload.size.toString())
                            .header("ETag", "\"etag-1\"")
                            .body(ByteArray(0).toResponseBody())
                            .build()
                    } else {
                        val rangeHeader = req.header("Range").orEmpty().removePrefix("bytes=")
                        val start = rangeHeader.substringBefore('-').toInt()
                        val end = rangeHeader.substringAfter('-').toInt()
                        val slice = payload.copyOfRange(start, end + 1)
                        if (rangeCalls.incrementAndGet() >= 2) {
                            stopFlag.set(true)
                        }
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(206)
                            .message("Partial Content")
                            .header("Content-Range", "bytes $start-$end/${payload.size}")
                            .header("Content-Length", slice.size.toString())
                            .body(slice.toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }
                }
                .build()

            val engine = ChunkedDownloadEngine(client)
            val stagingFile = File(File(context.cacheDir, "download_staging"), "orbit_905_resume.bin.part")
            val metaFile = File("${stagingFile.absolutePath}.meta.json")
            DownloadFolderHelper.deleteStagingFiles(stagingFile.absolutePath)

            var pausedExceptionThrown = false
            try {
                engine.downloadToStaging(
                    context = context,
                    downloadId = 905L,
                    url = "https://cdn.example.test/resume.bin",
                    fileName = "resume.bin",
                    requestedChunks = 4,
                    existingStagingPath = stagingFile.absolutePath,
                    isStopped = { stopFlag.get() },
                    onProgress = {}
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                pausedExceptionThrown = true
            }

            assertTrue(pausedExceptionThrown)
            assertTrue(stagingFile.exists())
            assertTrue(metaFile.exists())

            stopFlag.set(false)
            val resumed = engine.downloadToStaging(
                context = context,
                downloadId = 905L,
                url = "https://cdn.example.test/resume.bin",
                fileName = "resume.bin",
                requestedChunks = 4,
                existingStagingPath = stagingFile.absolutePath,
                isStopped = { false },
                onProgress = {}
            )

            assertEquals(payload.size.toLong(), resumed.bytesDownloaded)
            assertArrayEquals(payload, resumed.stagingFile.readBytes())
            DownloadFolderHelper.deleteStagingFiles(resumed.stagingFile.absolutePath)
        }
    }

    @Test
    fun downloadDao_atomicPauseCannotBeOverwrittenByWorkerProgress() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val dao = db.downloadDao()
                val stagingFile = File(context.cacheDir, "orbit_906_test.part").apply { writeText("partial") }
                val metaFile = File("${stagingFile.absolutePath}.meta.json").apply { writeText("{}") }

                val id = dao.insert(
                    DownloadEntity(
                        fileName = "test.bin",
                        url = "https://example.test/test.bin",
                        bytesDownloaded = 100L,
                        totalBytes = 1000L,
                        stagingPath = stagingFile.absolutePath,
                        supportsRanges = true,
                        chunkCount = 4,
                        status = DownloadStatus.DOWNLOADING.name
                    )
                )

                val pausedRows = dao.markPausedIfActive(id)
                assertEquals(1, pausedRows)

                // Late worker progress update must NOT revert PAUSED back to DOWNLOADING
                val updatedRows = dao.updateActiveProgress(
                    id = id,
                    status = DownloadStatus.DOWNLOADING.name,
                    bytesDownloaded = 200L,
                    totalBytes = 1000L,
                    speedBytesPerSec = 50L,
                    chunkCount = 4,
                    supportsRanges = true,
                    localPath = "",
                    stagingPath = stagingFile.absolutePath,
                    mimeType = "application/octet-stream",
                    errorMessage = null
                )
                assertEquals(0, updatedRows)
                assertEquals(DownloadStatus.PAUSED.name, dao.getById(id)?.status)
                assertTrue(stagingFile.exists())
                assertTrue(metaFile.exists())

                // Failed entry staging cleanup check
                val failedId = dao.insert(
                    DownloadEntity(
                        fileName = "failed.bin",
                        url = "https://example.test/failed.bin",
                        stagingPath = stagingFile.absolutePath,
                        status = DownloadStatus.FAILED.name
                    )
                )
                val finished = dao.getFinished()
                assertTrue(finished.any { it.id == failedId })
                finished.forEach { DownloadFolderHelper.deleteStagingFiles(it.stagingPath) }
                dao.clearFinished()
                assertTrue(!stagingFile.exists())
                assertTrue(!metaFile.exists())
                assertEquals(DownloadStatus.PAUSED.name, dao.getById(id)?.status)
            } finally {
                db.close()
            }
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

    @Test
    fun webViewPool_concurrentShouldInterceptRequestAndTabMutationsAreThreadSafe() {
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

        val tab0 = BrowserTabModel(id = "race-tab-0", url = "https://example.com")
        val webView0 = pool.getOrCreate(
            context = activity,
            tab = tab0,
            preferences = BrowserPreferences(blockTrackers = true),
            callbacks = callbacks
        )
        val client = webView0.webViewClient
        val request = object : android.webkit.WebResourceRequest {
            override fun getUrl(): android.net.Uri = android.net.Uri.parse("https://cdn.example.com/script.js")
            override fun isForMainFrame(): Boolean = false
            override fun isRedirect(): Boolean = false
            override fun hasGesture(): Boolean = false
            override fun getMethod(): String = "GET"
            override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf("Referer" to "https://example.com/")
        }

        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val readerThreads = List(3) {
            Thread {
                runCatching {
                    repeat(150) {
                        client.shouldInterceptRequest(webView0, request)
                    }
                }.onFailure { failure.compareAndSet(null, it) }
            }.apply { start() }
        }

        repeat(40) { idx ->
            val extra = BrowserTabModel(id = "race-tab-extra-$idx", url = "https://example.org/$idx")
            pool.getOrCreate(
                context = activity,
                tab = extra,
                preferences = BrowserPreferences(blockTrackers = idx % 2 == 0),
                callbacks = callbacks
            )
            pool.getOrCreate(
                context = activity,
                tab = tab0,
                preferences = BrowserPreferences(blockTrackers = idx % 2 == 0),
                callbacks = callbacks
            )
            pool.destroyTab(extra.id)
        }

        readerThreads.forEach { it.join(5_000) }
        pool.destroyAll()
        assertNull("Expected zero exceptions under concurrent pool access", failure.get())
    }
}
