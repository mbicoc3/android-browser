package com.example

import android.content.Context
import android.util.Base64
import android.webkit.WebView
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.network.NetworkClientFactory
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.WebResourceCategory
import com.example.core.worker.FileDownloadWorker
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.webview.OrbitWebViewFactory
import com.example.feature.browser.webview.WebDownloadBridge
import com.example.feature.browser.webview.WebDownloadRequest
import com.example.feature.browser.webview.WebViewCallbacks
import com.example.feature.downloads.engine.ChunkedDownloadEngine
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.ui.DownloadConfirmSheet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PageDownloadHandlingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun safeGuessFileName_andDisplayFormat_handleLargeDataAndStagedUrisSafely() {
        val largeBase64 = "A".repeat(256 * 1024)
        val hugeDataUri = "data:application/pdf;base64,$largeBase64"

        val startNs = System.nanoTime()
        val guessedPdf = DownloadUriHelper.safeGuessFileName(hugeDataUri, null, null)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertTrue(guessedPdf.endsWith(".pdf"))
        assertTrue("Expected fast guess without regex/full scan, took ${elapsedMs}ms", elapsedMs < 250L)

        val fromDisposition = DownloadUriHelper.safeGuessFileName(
            url = "https://cdn.example.com/get?id=42",
            contentDisposition = "attachment; filename*=UTF-8''Monthly%20Report.pdf",
            mimeType = "application/pdf"
        )
        assertEquals("Monthly Report.pdf", fromDisposition)

        assertEquals("Inline file (application/pdf)", DownloadUriHelper.formatDisplayUrlForSheet(hugeDataUri))
        assertEquals("Page blob (example.com)", DownloadUriHelper.formatDisplayUrlForSheet("blob:https://example.com/abc-123"))
        assertEquals("Captured page download (Ready)", DownloadUriHelper.formatDisplayUrlForSheet("${DownloadUriHelper.STAGED_BLOB_URI_PREFIX}b_1"))
        assertTrue(DownloadUriHelper.shouldPreStageDataUri(hugeDataUri))
    }

    @Test
    fun writeDataUriToTempStagingFile_decodesBase64AndPercentPayloadsAccurately() {
        val originalBytes = "Orbit PDF Header \u0000\u0001\u0002 End".toByteArray(StandardCharsets.ISO_8859_1)
        val b64 = Base64.encodeToString(originalBytes, Base64.NO_WRAP)
        val dataUri = "data:application/octet-stream;base64,$b64"

        val (b64File, b64Mime) = DownloadUriHelper.writeDataUriToTempStagingFile(
            context = context,
            dataUrl = dataUri,
            suggestedFileName = "payload.bin"
        )
        assertEquals("application/octet-stream", b64Mime)
        assertArrayEquals(originalBytes, b64File.readBytes())
        b64File.delete()

        val csvUri = "data:text/csv,col1%2Ccol2%0Ahello%2Cworld"
        val (csvFile, csvMime) = DownloadUriHelper.writeDataUriToTempStagingFile(
            context = context,
            dataUrl = csvUri,
            suggestedFileName = "export.csv"
        )
        assertEquals("text/csv", csvMime)
        assertEquals("col1,col2\nhello,world", csvFile.readText(StandardCharsets.UTF_8))
        csvFile.delete()
    }

    @Test
    fun chunkedDownloadEngine_finalizesPreStagedFile_andForwardsSessionHeaders() {
        runBlocking {
        val stagingSource = File(context.cacheDir, "test_blob_source_${System.nanoTime()}.part").apply {
            writeText("captured-blob-payload-content")
        }
        val engine = ChunkedDownloadEngine(NetworkClientFactory.sharedProbeOkHttpClient)

        val preStagedResult = engine.downloadToStaging(
            context = context,
            downloadId = 9001L,
            url = "${DownloadUriHelper.STAGED_BLOB_URI_PREFIX}test1",
            fileName = "captured.txt",
            requestedChunks = 4,
            existingStagingPath = "",
            preStagedFilePath = stagingSource.absolutePath,
            requestHeaders = mapOf("X-Orbit-Mime" to "text/plain"),
            isStopped = { false },
            onProgress = {}
        )
        assertEquals("text/plain", preStagedResult.mimeType)
        assertEquals("captured-blob-payload-content", preStagedResult.stagingFile.readText())
        preStagedResult.stagingFile.delete()

        val seenHeaders = AtomicReference("")
        val payload = "authenticated-server-file-bytes"
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            repeat(2) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        val headerLines = StringBuilder()
                        var line = reader.readLine()
                        while (!line.isNullOrEmpty()) {
                            headerLines.appendLine(line)
                            line = reader.readLine()
                        }
                        seenHeaders.set(headerLines.toString())
                        val out = socket.getOutputStream()
                        val bodyBytes = payload.toByteArray(StandardCharsets.UTF_8)
                        val respHeader = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/plain\r\n" +
                            "Content-Length: ${bodyBytes.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(respHeader.toByteArray(StandardCharsets.US_ASCII))
                        out.write(bodyBytes)
                        out.flush()
                    }
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        try {
            val httpResult = engine.downloadToStaging(
                context = context,
                downloadId = 9002L,
                url = "http://127.0.0.1:${server.localPort}/protected.txt",
                fileName = "protected.txt",
                requestedChunks = 1,
                existingStagingPath = "",
                requestHeaders = mapOf(
                    "Cookie" to "session_id=orbit_secret_123",
                    "Referer" to "https://portal.example.org/files",
                    "User-Agent" to "OrbitUnitAgent/1.0"
                ),
                isStopped = { false },
                onProgress = {}
            )
            assertEquals(payload, httpResult.stagingFile.readText())
            val captured = seenHeaders.get()
            assertTrue(captured.contains("session_id=orbit_secret_123"))
            assertTrue(captured.contains("https://portal.example.org/files"))
            assertTrue(captured.contains("OrbitUnitAgent/1.0"))
            httpResult.stagingFile.delete()
        } finally {
            runCatching { server.close() }
        }
        }
    }

    @Test
    fun webDownloadBridge_assemblesChunkedBlob_andDeduplicatesAnchorDownloads() {
        val received = mutableListOf<WebDownloadRequest>()
        val latch = CountDownLatch(2)
        val bridge = WebDownloadBridge(
            appContext = context,
            isIncognito = false,
            sandboxProfileName = null,
            onDownloadRequest = { req ->
                received.add(req)
                latch.countDown()
            }
        )

        try {
            val fullPayload = "Hello from an in-page WebView Blob download!".toByteArray(StandardCharsets.UTF_8)
            val splitAt = fullPayload.size / 2
            val chunk0 = Base64.encodeToString(fullPayload.copyOfRange(0, splitAt), Base64.NO_WRAP)
            val chunk1 = Base64.encodeToString(fullPayload.copyOfRange(splitAt, fullPayload.size), Base64.NO_WRAP)

            bridge.onBlobDownloadChunk("blob_42", "export.csv", "text/csv", 0, chunk0, false)
            bridge.onBlobDownloadChunk("blob_42", "export.csv", "text/csv", 1, chunk1, true)

            val dataUrl = "data:text/plain;base64,${Base64.encodeToString("abc".toByteArray(), Base64.NO_WRAP)}"
            bridge.onAnchorDownload(dataUrl, "note.txt", "text/plain", "https://example.org", "UA")
            bridge.onAnchorDownload(dataUrl, "note.txt", "text/plain", "https://example.org", "UA")

            val deadline = System.currentTimeMillis() + 3_000L
            while (latch.count > 0 && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(context.mainLooper).idle()
                Thread.sleep(20)
            }
            Shadows.shadowOf(context.mainLooper).idle()

            assertEquals(2, received.size)
            val blobReq = received.first { it.stagedFilePath != null }
            val blobStagedPath = blobReq.stagedFilePath!!
            assertEquals("export.csv", blobReq.suggestedFileName)
            assertEquals("text/csv", blobReq.mimeType)
            assertArrayEquals(fullPayload, File(blobStagedPath).readBytes())
            File(blobStagedPath).delete()

            val anchorReq = received.first { it.url == dataUrl }
            assertEquals("note.txt", anchorReq.suggestedFileName)
            assertTrue(DownloadUriHelper.STAGED_BLOB_URI_PREFIX.startsWith("orbit-staged://"))

            val script = WebDownloadBridge.buildAnchorDownloadHelperScript()
            assertTrue(script.contains("URL.createObjectURL"))
            assertTrue(script.contains("URL.revokeObjectURL"))
            assertTrue(script.contains("HTMLAnchorElement.prototype.click"))
            assertTrue(script.contains("__orbitFetchBlob"))
        } finally {
            bridge.release()
        }
    }

    @Test
    fun fileDownloadWorker_buildInputData_safelyBoundsHugeDataAndCookieFields() {
        val data = FileDownloadWorker.buildInputData(
            downloadId = 77L,
            url = "data:text/plain;base64," + "X".repeat(20_000),
            fileName = "big.txt",
            chunkCount = 4,
            targetFolderUri = "",
            stagedFilePath = "/data/user/0/cache/staged.part",
            userAgent = "Orbit/1.0",
            refererUrl = "https://example.org",
            cookieHeader = "k=" + "v".repeat(5_000)
        )
        assertEquals(77L, data.getLong(FileDownloadWorker.KEY_DOWNLOAD_ID, -1L))
        assertEquals("/data/user/0/cache/staged.part", data.getString(FileDownloadWorker.KEY_STAGED_FILE_PATH))
        assertEquals("Orbit/1.0", data.getString(FileDownloadWorker.KEY_USER_AGENT))
        assertEquals("https://example.org", data.getString(FileDownloadWorker.KEY_REFERER_URL))
        assertFalse(data.keyValueMap.containsKey(FileDownloadWorker.KEY_COOKIE_HEADER))
    }

    @Test
    fun downloadConfirmSheet_enablesStartButton_forCapturedBlobAndDataDownloads() {
        var confirmedName = ""
        val hugeDataUrl = "data:application/pdf;base64," + "A".repeat(32_000)

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                DownloadConfirmSheet(
                    initialUrl = "${DownloadUriHelper.STAGED_BLOB_URI_PREFIX}b_ready",
                    initialFileName = "invoice.pdf",
                    initialMimeType = "application/pdf",
                    preferences = BrowserPreferences(),
                    stagedFilePath = "/tmp/fake_invoice.part",
                    knownSizeBytes = 2048L,
                    onFolderPicked = {},
                    onConfirmBeforeDownloadChanged = {},
                    onConfirmStart = { _, fileName, _, _, _, _, _ ->
                        confirmedName = fileName
                    },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("Captured page download (Ready)").assertExists()
        composeRule.onNodeWithTag("download_confirm_start_button").assertIsEnabled()
        composeRule.onNodeWithTag("download_confirm_start_button").performScrollTo().performClick()
        assertEquals("invoice.pdf", confirmedName)
        assertTrue(DownloadUriHelper.isSupportedDownloadUrl(hugeDataUrl))
    }

    @Test
    fun orbitWebViewFactory_enablesMultiWindowPopupSupport_andAttachesDownloadBridge() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val blocker = object : ContentBlockerEngine {
            override fun evaluateRequest(
                requestUrl: String,
                documentHost: String?,
                category: WebResourceCategory
            ): BlockDecision = BlockDecision(shouldBlock = false)

            override fun cosmeticCssForHost(host: String?): String? = null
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

        val webView: WebView = OrbitWebViewFactory.createWebView(
            context = activity,
            tabId = "tab-dl-test",
            isIncognito = false,
            isDesktopMode = false,
            preferencesProvider = { BrowserPreferences() },
            contentBlocker = blocker,
            callbacks = callbacks
        )
        try {
            assertTrue(webView.settings.javaScriptCanOpenWindowsAutomatically)
            assertTrue(webView.settings.supportMultipleWindows())
            assertNotNull(webView.webChromeClient)
        } finally {
            OrbitWebViewFactory.releaseDownloadBridge(webView)
            webView.destroy()
        }
    }
}
