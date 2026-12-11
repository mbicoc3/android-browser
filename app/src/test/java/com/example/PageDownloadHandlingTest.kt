package com.example

import android.content.Context
import android.os.Bundle
import android.util.Base64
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
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.EngineSessionCallbacks
import com.example.core.webengine.GeckoBlobStagingHelper
import com.example.core.webengine.GeckoSessionDelegates
import com.example.core.webengine.OrbitCompanionBridge
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.WebEngineBackend
import com.example.core.webengine.WebEngineSession
import com.example.core.webengine.WebResourceCategory
import com.example.core.worker.FileDownloadWorker
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.downloads.engine.ChunkedDownloadEngine
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.ui.DownloadConfirmSheet
import org.json.JSONObject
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
    fun geckoBlobStagingHelper_assemblesChunkedBlob_andCompanionParsesAnchorDownloads() {
        val received = mutableListOf<EngineDownloadRequest>()
        val latch = CountDownLatch(1)
        val errors = mutableListOf<String>()
        val stagingHelper = GeckoBlobStagingHelper(
            appContext = context,
            onDownloadStaged = { req ->
                received.add(req)
                latch.countDown()
            },
            onError = { errors.add(it) }
        )

        try {
            val fullPayload = "Hello from a GeckoView Companion Blob download!".toByteArray(StandardCharsets.UTF_8)
            val splitAt = fullPayload.size / 2
            val chunk0 = Base64.encodeToString(fullPayload.copyOfRange(0, splitAt), Base64.NO_WRAP)
            val chunk1 = Base64.encodeToString(fullPayload.copyOfRange(splitAt, fullPayload.size), Base64.NO_WRAP)

            val parsed0 = OrbitCompanionBridge.parseBlobChunk(
                JSONObject().apply {
                    put("transferId", "blob_42")
                    put("fileName", "export.csv")
                    put("mimeType", "text/csv")
                    put("chunkIndex", 0)
                    put("base64Chunk", chunk0)
                    put("isLastChunk", false)
                }
            )!!
            val parsed1 = OrbitCompanionBridge.parseBlobChunk(
                JSONObject().apply {
                    put("transferId", "blob_42")
                    put("fileName", "export.csv")
                    put("mimeType", "text/csv")
                    put("chunkIndex", 1)
                    put("base64Chunk", chunk1)
                    put("isLastChunk", true)
                }
            )!!
            stagingHelper.handleChunk(parsed0)
            stagingHelper.handleChunk(parsed1)

            val deadline = System.currentTimeMillis() + 3_000L
            while (latch.count > 0 && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(context.mainLooper).idle()
                Thread.sleep(20)
            }
            Shadows.shadowOf(context.mainLooper).idle()

            assertTrue("Expected zero staging errors: $errors", errors.isEmpty())
            assertEquals(1, received.size)
            val blobReq = received.first()
            val blobStagedPath = blobReq.stagedFilePath!!
            assertEquals("export.csv", blobReq.suggestedFileName)
            assertEquals("text/csv", blobReq.mimeType)
            assertArrayEquals(fullPayload, File(blobStagedPath).readBytes())
            File(blobStagedPath).delete()

            val dataUrl = "data:text/plain;base64,${Base64.encodeToString("abc".toByteArray(), Base64.NO_WRAP)}"
            val anchorReq = OrbitCompanionBridge.parseAnchorDownload(
                JSONObject().apply {
                    put("url", dataUrl)
                    put("suggestedName", "note.txt")
                    put("mimeType", "text/plain")
                    put("refererUrl", "https://example.org")
                    put("userAgent", "OrbitGecko")
                }
            )
            assertNotNull(anchorReq)
            assertEquals("note.txt", anchorReq?.suggestedName)
            assertTrue(DownloadUriHelper.STAGED_BLOB_URI_PREFIX.startsWith("orbit-staged://"))
        } finally {
            stagingHelper.release()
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
    fun sessionPool_forwardsExtensionAndPopupHandlers_andDetectsXpiResponses() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        var capturedHandlers: EngineChromeUiHandlers? = null
        val blocker = object : ContentBlockerEngine {
            override fun evaluateRequest(
                requestUrl: String,
                documentHost: String?,
                category: WebResourceCategory
            ): BlockDecision = BlockDecision(shouldBlock = false)

            override fun cosmeticCssForHost(host: String?): String? = null
        }
        val callbacks = object : EngineSessionCallbacks {
            override fun onPageStarted(tabId: String, url: String) {}
            override fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean) {}
            override fun onProgressChanged(tabId: String, progress: Int) {}
            override fun onTitleReceived(tabId: String, title: String) {}
            override fun onTrackerBlocked(tabId: String) {}
            override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) {}
            override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) {}
            override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) {}
        }
        val pool = OrbitSessionPool(
            contentBlocker = blocker,
            sessionFactory = { _, tab, _, _, _, _, _, chromeHandlersProvider, _, _ ->
                capturedHandlers = chromeHandlersProvider()
                object : WebEngineSession {
                    override val backend = WebEngineBackend.MOZILLA_GECKOVIEW
                    override val currentUrl = tab.url
                    override val currentTitle = tab.title
                    override fun loadUrl(url: String) = Unit
                    override fun reload() = Unit
                    override fun stopLoading() = Unit
                    override fun goBack() = Unit
                    override fun goForward() = Unit
                    override fun findAllAsync(query: String) = Unit
                    override fun findNext(forward: Boolean) = Unit
                    override fun clearMatches() = Unit
                    override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) = Unit
                    override fun clearHttpCache() = Unit
                    override fun pauseSession() = Unit
                    override fun resumeSession() = Unit
                    override fun saveSessionState(outState: Bundle): Boolean = false
                    override fun restoreSessionState(inState: Bundle): Boolean = false
                    override fun destroySession() = Unit
                }
            }
        )
        var installedUrl = ""
        try {
            val session = pool.getOrCreate(
                context = activity,
                tab = BrowserTabModel(id = "tab-dl-test", url = "https://addons.mozilla.org"),
                preferences = BrowserPreferences(),
                callbacks = callbacks,
                chromeUiHandlers = EngineChromeUiHandlers(
                    onInstallExtensionFromUrl = { installedUrl = it }
                )
            )
            assertEquals(WebEngineBackend.MOZILLA_GECKOVIEW, session.backend)
            capturedHandlers?.onInstallExtensionFromUrl?.invoke("https://addons.mozilla.org/ublock.xpi")
            assertEquals("https://addons.mozilla.org/ublock.xpi", installedUrl)
            assertTrue(GeckoSessionDelegates.isXpiExtensionResponse("https://addons.mozilla.org/ublock.xpi?src=dp", null))
            assertTrue(GeckoSessionDelegates.isXpiExtensionResponse("https://cdn.example.org/file", "application/x-xpinstall"))
            assertFalse(GeckoSessionDelegates.isXpiExtensionResponse("https://cdn.example.org/archive.zip", "application/zip"))
        } finally {
            pool.destroyAll()
        }
    }
}
