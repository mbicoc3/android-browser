package com.example

import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.AntiDpiSocketStrategy
import com.example.core.network.DohProvider
import com.example.core.network.OrbitLocalUnblockProxy
import com.example.core.network.PrivateDnsMode
import com.example.core.network.PrivateDnsStatus
import com.example.core.network.SiteUnblockStatus
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BlockedSiteHint
import com.example.feature.browser.ui.BlockedSiteRecoveryBanner
import com.example.feature.browser.ui.ToolsMenuSheet
import com.example.feature.browser.webview.WebViewRequestHelper
import com.example.feature.settings.ui.DnsPrivacySection
import com.example.feature.settings.viewmodel.DohTestState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SiteUnblockEngineTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun antiDpiSocketStrategy_parsesSniAndSplitsWithoutAlteringBytes() {
        val host = "blocked-news.example.org"
        val clientHello = buildSyntheticTlsClientHello(host)

        assertTrue(AntiDpiSocketStrategy.isTlsClientHello(clientHello))
        val sniSpan = AntiDpiSocketStrategy.findTlsSniSpan(clientHello)
        assertNotNull(sniSpan)
        val extractedHost = String(
            clientHello.copyOfRange(sniSpan!!.first, sniSpan.last + 1),
            Charsets.US_ASCII
        )
        assertEquals(host, extractedHost)

        val offsets = AntiDpiSocketStrategy.computeClientHelloSplitOffsets(clientHello)
        assertTrue("Expected at least 3 segments, got ${offsets.size}", offsets.size >= 3)
        assertEquals(2, offsets[0])
        assertTrue(
            "Second split must cut strictly inside SNI hostname",
            offsets[1] in (sniSpan.first + 1)..sniSpan.last
        )

        val capturedSegments = mutableListOf<ByteArray>()
        val recordingStream = object : FilterOutputStream(ByteArrayOutputStream()) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                capturedSegments += b.copyOfRange(off, off + len)
                (out as ByteArrayOutputStream).write(b, off, len)
            }
        }

        AntiDpiSocketStrategy.writeClientHelloWithSplit(
            output = recordingStream,
            data = clientHello,
            delayBetweenSegmentsMs = 0L
        )
        assertTrue(capturedSegments.size >= 3)

        val reconstructed = ByteArrayOutputStream().apply {
            capturedSegments.forEach { write(it) }
        }.toByteArray()
        assertArrayEquals(clientHello, reconstructed)
    }

    @Test
    fun loopbackProxy_connectTunnel_splitsClientHelloAndRelaysEndToEnd() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val mockUpstream = ServerSocket(0, 8, loopback)
        val upstreamPort = mockUpstream.localPort
        val receivedAtUpstream = ByteArrayOutputStream()
        val upstreamChunkCount = java.util.concurrent.atomic.AtomicInteger(0)
        val upstreamError = AtomicReference<Throwable?>(null)
        val serverReady = CountDownLatch(1)

        val clientHello = buildSyntheticTlsClientHello("blocked.test")
        val serverThread = Thread {
            try {
                serverReady.countDown()
                mockUpstream.accept().use { conn ->
                    val input = conn.getInputStream()
                    val output = conn.getOutputStream()
                    val buf = ByteArray(4096)
                    val total = ByteArrayOutputStream()
                    // Read until full ClientHello arrives
                    while (total.size() < clientHello.size) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        upstreamChunkCount.incrementAndGet()
                        total.write(buf, 0, n)
                    }
                    receivedAtUpstream.write(total.toByteArray())
                    output.write("SERVER_HELLO_ACK".toByteArray(Charsets.US_ASCII))
                    output.flush()
                }
            } catch (t: Throwable) {
                upstreamError.set(t)
            }
        }.apply {
            isDaemon = true
            start()
        }
        assertTrue(serverReady.await(2, TimeUnit.SECONDS))

        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(loopback) },
            initialMode = SiteUnblockMode.DOH_AND_DPI
        ).apply {
            allowLoopbackUpstreamForTests = true
            segmentDelayMs = 10L
        }
        val proxyPort = proxy.start()

        try {
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 4_000
                val out = client.getOutputStream()
                val input = client.getInputStream()

                out.write(
                    "CONNECT blocked.test:$upstreamPort HTTP/1.1\r\nHost: blocked.test:$upstreamPort\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1)
                )
                out.flush()

                val statusLine = readHeaderUntilBlankLine(input)
                assertTrue("Expected 200 tunnel, got: $statusLine", statusLine.startsWith("HTTP/1.1 200"))

                out.write(clientHello)
                out.flush()

                val ackBuf = ByteArray(64)
                val ackLen = input.read(ackBuf)
                assertTrue(ackLen > 0)
                assertEquals("SERVER_HELLO_ACK", String(ackBuf, 0, ackLen, Charsets.US_ASCII))
                assertArrayEquals(clientHello, receivedAtUpstream.toByteArray())
                assertTrue("Expected ClientHello split across >= 2 reads", upstreamChunkCount.get() >= 2)
                assertEquals(1L, proxy.bypassedRequestsCount)
                assertEquals("blocked.test", proxy.lastBypassedHost)
            }
            serverThread.join(2_000)
            assertEquals(null, upstreamError.get())
        } finally {
            proxy.stop()
            runCatching { mockUpstream.close() }
        }
    }

    @Test
    fun loopbackProxy_plainHttp_rewritesRelativePathStripsProxyHeadersAndRelays() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val mockUpstream = ServerSocket(0, 8, loopback)
        val upstreamPort = mockUpstream.localPort
        val capturedRequest = AtomicReference<String>("")

        val serverThread = Thread {
            mockUpstream.accept().use { conn ->
                val rawReq = readHeaderUntilBlankLine(conn.getInputStream())
                capturedRequest.set(rawReq)
                val body = "UNBLOCKED_OK"
                val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                conn.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                conn.getOutputStream().flush()
            }
        }.apply {
            isDaemon = true
            start()
        }

        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(loopback) },
            initialMode = SiteUnblockMode.DOH_AND_DPI
        ).apply {
            allowLoopbackUpstreamForTests = true
            segmentDelayMs = 2L
        }
        val proxyPort = proxy.start()

        try {
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 4_000
                client.getOutputStream().write(
                    (
                        "GET http://blocked.test:$upstreamPort/article?id=7 HTTP/1.1\r\n" +
                            "Host: blocked.test:$upstreamPort\r\n" +
                            "Proxy-Connection: keep-alive\r\n\r\n"
                        ).toByteArray(Charsets.ISO_8859_1)
                )
                client.getOutputStream().flush()

                val fullResponse = client.getInputStream().readBytes().toString(Charsets.US_ASCII)
                assertTrue(fullResponse.contains("HTTP/1.1 200 OK"))
                assertTrue(fullResponse.endsWith("UNBLOCKED_OK"))
            }
            serverThread.join(2_000)
            val upstreamText = capturedRequest.get()
            assertTrue(upstreamText.startsWith("GET /article?id=7 HTTP/1.1\r\n"))
            assertFalse(upstreamText.contains("Proxy-Connection", ignoreCase = true))
            assertTrue(upstreamText.contains("Connection: close", ignoreCase = true))
            assertTrue(upstreamText.contains("Host: blocked.test:$upstreamPort"))
        } finally {
            proxy.stop()
            runCatching { mockUpstream.close() }
        }
    }

    @Test
    fun httpRewriteAndSinkholeFilter_handleUnencodedQueriesAndNonPublicRanges() {
        val rawReq = "GET http://blocked.test/search?filter={a|b} HTTP/1.1\r\n" +
            "Host: blocked.test\r\n" +
            "Proxy-Connection: keep-alive\r\n\r\n"
        val rewritten = AntiDpiSocketStrategy.rewriteProxyHttpRequest(rawReq)
        assertNotNull(rewritten)
        assertEquals("blocked.test", rewritten!!.host)
        assertEquals(80, rewritten.port)
        val headerStr = String(rewritten.headerBytes, Charsets.ISO_8859_1)
        assertTrue(headerStr.startsWith("GET /search?filter={a|b} HTTP/1.1\r\n"))
        assertTrue(headerStr.contains("Connection: close"))
        assertFalse(headerStr.contains("Proxy-Connection"))

        assertFalse(com.example.core.network.OrbitDohDns.isPublicRoutableAddress(InetAddress.getByName("0.0.0.1")))
        assertFalse(com.example.core.network.OrbitDohDns.isPublicRoutableAddress(InetAddress.getByName("100.64.10.2")))
        assertFalse(com.example.core.network.OrbitDohDns.isPublicRoutableAddress(InetAddress.getByName("fd00::1")))
        assertTrue(com.example.core.network.OrbitDohDns.isPublicRoutableAddress(InetAddress.getByName("1.1.1.1")))
    }

    @Test
    fun loopbackProxy_blocksLocalhostAndPrivateTargetsWith403() {
        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(InetAddress.getByName("192.168.1.50")) },
            initialMode = SiteUnblockMode.DOH_AND_DPI
        )
        val port = proxy.start()
        try {
            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 3_000
                client.getOutputStream().write(
                    "CONNECT 127.0.0.1:8080 HTTP/1.1\r\nHost: 127.0.0.1:8080\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1)
                )
                client.getOutputStream().flush()
                val header = readHeaderUntilBlankLine(client.getInputStream())
                assertTrue(header.startsWith("HTTP/1.1 403"))
            }
            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 3_000
                client.getOutputStream().write(
                    "CONNECT router.lan:80 HTTP/1.1\r\nHost: router.lan:80\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1)
                )
                client.getOutputStream().flush()
                val header = readHeaderUntilBlankLine(client.getInputStream())
                assertTrue(header.startsWith("HTTP/1.1 403"))
            }
        } finally {
            proxy.stop()
        }
    }

    @Test
    fun preferencesAndRegistry_exposeSiteUnblockByDefault() {
        val defaults = BrowserPreferences()
        assertEquals(SiteUnblockMode.DOH_AND_DPI, defaults.siteUnblockMode)
        assertEquals(SiteUnblockMode.DOH_ONLY, SiteUnblockMode.fromId("doh_only"))
        assertEquals(SiteUnblockMode.DOH_AND_DPI, SiteUnblockMode.fromId("unknown"))

        val module = BrowserToolRegistry.getAllModules().firstOrNull { it.id == "site_unblock" }
        assertNotNull(module)
        assertTrue(WebViewRequestHelper.isLikelyBlockedNetworkError(WebViewClient.ERROR_HOST_LOOKUP))
        assertTrue(WebViewRequestHelper.isLikelyBlockedNetworkError(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE))
        assertFalse(WebViewRequestHelper.isLikelyBlockedNetworkError(WebViewClient.ERROR_FILE_NOT_FOUND))
    }

    @Test
    fun dnsPrivacySection_selectsUnblockModeAndTriggersTest() {
        var selectedMode: SiteUnblockMode? = null
        var testedEngine = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    DnsPrivacySection(
                        selectedDohProvider = DohProvider.CLOUDFLARE,
                        dohTestState = DohTestState(),
                        privateDnsStatus = PrivateDnsStatus(isSupported = true, mode = PrivateDnsMode.AUTOMATIC),
                        onSelectDohProvider = {},
                        onTestDoh = {},
                        onOpenPrivateDnsSettings = {},
                        onNotify = {},
                        selectedUnblockMode = SiteUnblockMode.DOH_AND_DPI,
                        siteUnblockStatus = SiteUnblockStatus(
                            mode = SiteUnblockMode.DOH_AND_DPI,
                            isWebViewProxySupported = true,
                            isTunnelActive = true,
                            bypassedRequestsCount = 12,
                            lastBypassedHost = "blocked.test"
                        ),
                        unblockTestState = DohTestState(),
                        onSelectUnblockMode = { selectedMode = it },
                        onTestUnblockEngine = { testedEngine = true }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("settings_unblock_status_text").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_unblock_doh_only").performScrollTo().performClick()
        assertEquals(SiteUnblockMode.DOH_ONLY, selectedMode)
        composeRule.onNodeWithTag("settings_test_unblock_button").performScrollTo().performClick()
        assertTrue(testedEngine)
    }

    @Test
    fun blockedSiteRecoveryBanner_triggersUnblockRetryAndDismiss() {
        var retriedBlockedSite = false
        var dismissedBanner = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BlockedSiteRecoveryBanner(
                    hint = BlockedSiteHint(
                        tabId = "tab-1",
                        url = "https://blocked.example.com/feed",
                        errorCode = WebViewClient.ERROR_HOST_LOOKUP,
                        description = "ERR_NAME_NOT_RESOLVED"
                    ),
                    isFullUnblockActive = false,
                    onRetryWithUnblock = { retriedBlockedSite = true },
                    onDismiss = { dismissedBanner = true }
                )
            }
        }

        composeRule.onNodeWithTag("blocked_site_unblock_retry_button").assertIsDisplayed().performClick()
        assertTrue(retriedBlockedSite)
        composeRule.onNodeWithTag("blocked_site_dismiss_button").assertIsDisplayed().performClick()
        assertTrue(dismissedBanner)
    }

    @Test
    fun toolsMenuSheet_siteUnblockQuickSwitch_invokesToggleCallback() {
        var toggledValue: Boolean? = null
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ToolsMenuSheet(
                    isDesktopMode = false,
                    isPageActive = true,
                    blockTrackers = true,
                    cosmeticFilteringEnabled = true,
                    blockedTrackersCount = 0,
                    onToggleBlockTrackers = {},
                    onToggleCosmeticFiltering = {},
                    onReloadActivePage = {},
                    onDismiss = {},
                    onModuleClick = {},
                    siteUnblockMode = SiteUnblockMode.DOH_AND_DPI,
                    onToggleSiteUnblock = { toggledValue = it }
                )
            }
        }

        composeRule.onNodeWithTag("menu_toggle_site_unblock").assertIsDisplayed().performClick()
        assertEquals(false, toggledValue)
    }

    private fun readHeaderUntilBlankLine(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream(256)
        var state = 0
        while (out.size() < 8192) {
            val b = input.read()
            if (b == -1) break
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) break else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        return String(out.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun buildSyntheticTlsClientHello(hostname: String): ByteArray {
        val hostBytes = hostname.toByteArray(Charsets.US_ASCII)
        // Server Name extension body: listLen(2) + nameType(1) + nameLen(2) + hostBytes
        val sniListLen = 1 + 2 + hostBytes.size
        val sniExtData = ByteArrayOutputStream().apply {
            write((sniListLen ushr 8) and 0xFF); write(sniListLen and 0xFF)
            write(0x00) // host_name
            write((hostBytes.size ushr 8) and 0xFF); write(hostBytes.size and 0xFF)
            write(hostBytes)
        }.toByteArray()

        val extensionsBlock = ByteArrayOutputStream().apply {
            // 0x0000 = server_name
            write(0x00); write(0x00)
            write((sniExtData.size ushr 8) and 0xFF); write(sniExtData.size and 0xFF)
            write(sniExtData)
        }.toByteArray()

        val clientHelloBody = ByteArrayOutputStream().apply {
            write(0x03); write(0x03) // TLS 1.2 legacy version
            write(ByteArray(32) { 0x42 }) // Random
            write(0x00) // Session ID len = 0
            write(0x00); write(0x02); write(0x13); write(0x01) // Cipher suite TLS_AES_128_GCM_SHA256
            write(0x01); write(0x00) // Compression null
            write((extensionsBlock.size ushr 8) and 0xFF); write(extensionsBlock.size and 0xFF)
            write(extensionsBlock)
        }.toByteArray()

        val handshakeLen = clientHelloBody.size
        val handshake = ByteArrayOutputStream().apply {
            write(0x01) // ClientHello
            write((handshakeLen ushr 16) and 0xFF)
            write((handshakeLen ushr 8) and 0xFF)
            write(handshakeLen and 0xFF)
            write(clientHelloBody)
        }.toByteArray()

        val recordLen = handshake.size
        return ByteArrayOutputStream().apply {
            write(0x16) // Handshake
            write(0x03); write(0x01)
            write((recordLen ushr 8) and 0xFF); write(recordLen and 0xFF)
            write(handshake)
        }.toByteArray()
    }
}
