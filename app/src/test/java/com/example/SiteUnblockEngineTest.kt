package com.example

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
import com.example.core.webengine.GeckoRuntimeManager
import com.example.feature.browser.model.BlockedSiteHint
import com.example.feature.browser.ui.BlockedSiteRecoveryBanner
import com.example.feature.browser.ui.ToolsMenuSheet
import com.example.feature.settings.ui.DnsPrivacySection
import com.example.feature.settings.viewmodel.DohTestState
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebRequestError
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
    fun antiDpiSocketStrategy_fragmentsTlsRecordInsideSniAndReassemblesHandshakePayload() {
        val host = "blocked-news.example.org"
        val clientHello = buildSyntheticTlsClientHello(host)
        val fragmented = AntiDpiSocketStrategy.fragmentTlsClientHelloRecord(clientHello)
        assertNotNull(fragmented)
        val (rec1, rec2) = fragmented!!

        assertEquals(0x16, rec1[0].toInt() and 0xFF)
        assertEquals(0x16, rec2[0].toInt() and 0xFF)
        val len1 = ((rec1[3].toInt() and 0xFF) shl 8) or (rec1[4].toInt() and 0xFF)
        val len2 = ((rec2[3].toInt() and 0xFF) shl 8) or (rec2[4].toInt() and 0xFF)
        assertEquals(rec1.size - 5, len1)
        assertEquals(rec2.size - 5, len2)

        val reassembledHandshake = ByteArrayOutputStream().apply {
            write(rec1, 5, len1)
            write(rec2, 5, len2)
        }.toByteArray()
        assertArrayEquals(clientHello.copyOfRange(5, clientHello.size), reassembledHandshake)

        // Ensure neither record alone contains the full SNI hostname ASCII bytes
        val rec1Str = String(rec1, 5, len1, Charsets.ISO_8859_1)
        val rec2Str = String(rec2, 5, len2, Charsets.ISO_8859_1)
        assertFalse(rec1Str.contains(host))
        assertFalse(rec2Str.contains(host))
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
        val expectedHandshakeSize = clientHello.size - 5
        val reassembledHandshake = ByteArrayOutputStream()
        val serverThread = Thread {
            try {
                serverReady.countDown()
                mockUpstream.accept().use { conn ->
                    val input = conn.getInputStream()
                    val output = conn.getOutputStream()
                    val wireBytes = ByteArrayOutputStream()
                    // Fragmented into 2 TLS 0x16 records -> adds 5 bytes for the 2nd record header
                    val expectedWireSize = clientHello.size + 5
                    val buf = ByteArray(4096)
                    while (wireBytes.size() < expectedWireSize) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        upstreamChunkCount.incrementAndGet()
                        wireBytes.write(buf, 0, n)
                    }
                    val raw = wireBytes.toByteArray()
                    receivedAtUpstream.write(raw)

                    var pos = 0
                    var recordCount = 0
                    while (pos + 5 <= raw.size) {
                        assertEquals(0x16, raw[pos].toInt() and 0xFF)
                        val rLen = ((raw[pos + 3].toInt() and 0xFF) shl 8) or (raw[pos + 4].toInt() and 0xFF)
                        assertTrue(pos + 5 + rLen <= raw.size)
                        reassembledHandshake.write(raw, pos + 5, rLen)
                        pos += 5 + rLen
                        recordCount++
                    }
                    assertEquals(2, recordCount)
                    assertEquals(expectedHandshakeSize, reassembledHandshake.size())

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
            segmentDelayMs = 8L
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
                assertArrayEquals(
                    clientHello.copyOfRange(5, clientHello.size),
                    reassembledHandshake.toByteArray()
                )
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
    fun loopbackProxy_concurrentTunnels_doNotDeadlockExecutor() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val mockUpstream = ServerSocket(0, 32, loopback)
        val upstreamPort = mockUpstream.localPort

        val serverThread = Thread {
            while (!mockUpstream.isClosed) {
                val conn = runCatching { mockUpstream.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        conn.use { s ->
                            val req = readHeaderUntilBlankLine(s.getInputStream())
                            if (req.isNotEmpty()) {
                                val resp = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK"
                                s.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                                s.getOutputStream().flush()
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; start() }

        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(loopback) },
            initialMode = SiteUnblockMode.DOH_AND_DPI
        ).apply {
            allowLoopbackUpstreamForTests = true
            segmentDelayMs = 1L
        }
        val proxyPort = proxy.start()

        try {
            val totalClients = 12
            val doneLatch = CountDownLatch(totalClients)
            val successes = java.util.concurrent.atomic.AtomicInteger(0)
            repeat(totalClients) { idx ->
                Thread {
                    try {
                        Socket("127.0.0.1", proxyPort).use { client ->
                            client.soTimeout = 4_000
                            client.getOutputStream().write(
                                "GET http://blocked.test:$upstreamPort/p$idx HTTP/1.1\r\nHost: blocked.test:$upstreamPort\r\n\r\n"
                                    .toByteArray(Charsets.ISO_8859_1)
                            )
                            client.getOutputStream().flush()
                            val body = client.getInputStream().readBytes().toString(Charsets.US_ASCII)
                            if (body.endsWith("OK")) {
                                successes.incrementAndGet()
                            }
                        }
                    } finally {
                        doneLatch.countDown()
                    }
                }.apply { isDaemon = true; start() }
            }
            assertTrue("Concurrent tunnels timed out (deadlock)", doneLatch.await(8, TimeUnit.SECONDS))
            assertEquals(totalClients, successes.get())
        } finally {
            proxy.stop()
            runCatching { mockUpstream.close() }
            serverThread.interrupt()
        }
    }

    @Test
    fun loopbackProxy_blackholedUpstream_timesOutInsteadOfHangingForever() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val mockUpstream = ServerSocket(0, 8, loopback)
        val upstreamPort = mockUpstream.localPort
        val acceptedSocket = AtomicReference<Socket?>(null)

        val serverThread = Thread {
            runCatching {
                val conn = mockUpstream.accept()
                acceptedSocket.set(conn)
                // Read ClientHello but intentionally never respond (simulates ISP DPI blackhole)
                val buf = ByteArray(1024)
                conn.getInputStream().read(buf)
                Thread.sleep(5_000)
            }
        }.apply { isDaemon = true; start() }

        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(loopback) },
            initialMode = SiteUnblockMode.DOH_AND_DPI
        ).apply {
            allowLoopbackUpstreamForTests = true
            segmentDelayMs = 0L
            firstByteTimeoutMs = 250
        }
        val proxyPort = proxy.start()

        try {
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 3_000
                val out = client.getOutputStream()
                val input = client.getInputStream()
                out.write(
                    "CONNECT blackholed.test:$upstreamPort HTTP/1.1\r\nHost: blackholed.test:$upstreamPort\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1)
                )
                out.flush()
                val statusLine = readHeaderUntilBlankLine(input)
                assertTrue(statusLine.startsWith("HTTP/1.1 200"))

                val startedAt = System.currentTimeMillis()
                out.write(buildSyntheticTlsClientHello("blackholed.test"))
                out.flush()

                val next = runCatching { input.read() }.getOrDefault(-1)
                val elapsed = System.currentTimeMillis() - startedAt
                assertEquals(-1, next)
                assertTrue("Expected fast blackhole timeout (< 2000ms), took ${elapsed}ms", elapsed < 2_000)
            }
        } finally {
            proxy.stop()
            runCatching { acceptedSocket.get()?.close() }
            runCatching { mockUpstream.close() }
            serverThread.interrupt()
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
    fun loopbackProxy_keepsLongHalfClosedStreamAlivePastIdleWindow() {
        val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            serverSocket.accept().use { upstream ->
                val inStream = upstream.getInputStream()
                val buf = ByteArray(1024)
                inStream.read(buf)
                // Stream 6 chunks spaced 90ms apart (> 500ms total > 250ms idle timeout)
                val out = upstream.getOutputStream()
                repeat(6) { idx ->
                    Thread.sleep(90L)
                    out.write("CHUNK_$idx;".toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(InetAddress.getByName("127.0.0.1")) },
            initialMode = SiteUnblockMode.DOH_ONLY
        ).apply {
            allowLoopbackUpstreamForTests = true
            downstreamIdleTimeoutMs = 250L
            segmentDelayMs = 0L
        }
        val port = proxy.start()
        try {
            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 4_000
                client.getOutputStream().write(
                    "CONNECT stream.test:${serverSocket.localPort} HTTP/1.1\r\nHost: stream.test:${serverSocket.localPort}\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1)
                )
                client.getOutputStream().flush()
                val header = readHeaderUntilBlankLine(client.getInputStream())
                assertTrue("Expected 200 tunnel header, got: $header", header.startsWith("HTTP/1.1 200"))

                client.getOutputStream().write("REQ".toByteArray(Charsets.ISO_8859_1))
                client.getOutputStream().flush()
                client.shutdownOutput()

                val received = String(client.getInputStream().readBytes(), Charsets.ISO_8859_1)
                assertEquals("CHUNK_0;CHUNK_1;CHUNK_2;CHUNK_3;CHUNK_4;CHUNK_5;", received)
            }
        } finally {
            proxy.stop()
            runCatching { serverSocket.close() }
            serverThread.join(2_000L)
        }
    }

    @Test
    fun loopbackProxy_reapsSilentHalfClosedUpstreamAfterIdleTimeout() {
        val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val releaseServer = java.util.concurrent.CountDownLatch(1)
        val serverThread = Thread {
            runCatching {
                serverSocket.accept().use { upstream ->
                    upstream.getInputStream().read(ByteArray(1024))
                    val out = upstream.getOutputStream()
                    out.write("START".toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                    // Hold socket silent without closing to simulate a dead upstream server
                    releaseServer.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(InetAddress.getByName("127.0.0.1")) },
            initialMode = SiteUnblockMode.DOH_ONLY
        ).apply {
            allowLoopbackUpstreamForTests = true
            downstreamIdleTimeoutMs = 200L
            segmentDelayMs = 0L
        }
        val port = proxy.start()
        try {
            val startMs = System.currentTimeMillis()
            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 3_000
                client.getOutputStream().write(
                    "CONNECT stall.test:${serverSocket.localPort} HTTP/1.1\r\nHost: stall.test:${serverSocket.localPort}\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1)
                )
                client.getOutputStream().flush()
                val header = readHeaderUntilBlankLine(client.getInputStream())
                assertTrue(header.startsWith("HTTP/1.1 200"))

                client.getOutputStream().write("REQ".toByteArray(Charsets.ISO_8859_1))
                client.getOutputStream().flush()
                client.shutdownOutput()

                val body = String(client.getInputStream().readBytes(), Charsets.ISO_8859_1)
                val elapsedMs = System.currentTimeMillis() - startMs
                assertEquals("START", body)
                assertTrue("Expected idle reaper to close silent tunnel promptly (elapsed=${elapsedMs}ms)", elapsedMs < 2_000L)
            }
        } finally {
            releaseServer.countDown()
            proxy.stop()
            runCatching { serverSocket.close() }
            serverThread.join(2_000L)
        }
    }

    @Test
    fun loopbackProxy_capsWorkerThreadsAndReturns503WhenFull() {
        assertEquals(64, OrbitLocalUnblockProxy.DEFAULT_MAX_WORKERS_PER_POOL)
        val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val tunnelEstablished = java.util.concurrent.CountDownLatch(1)
        val releaseFirst = java.util.concurrent.CountDownLatch(1)
        val serverThread = Thread {
            runCatching {
                serverSocket.accept().use { firstUpstream ->
                    tunnelEstablished.countDown()
                    releaseFirst.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    firstUpstream.getOutputStream().write("DONE".toByteArray(Charsets.ISO_8859_1))
                    firstUpstream.getOutputStream().flush()
                }
                serverSocket.accept().use { secondUpstream ->
                    secondUpstream.getOutputStream().write("OK_AFTER".toByteArray(Charsets.ISO_8859_1))
                    secondUpstream.getOutputStream().flush()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val proxy = OrbitLocalUnblockProxy(
            hostResolver = { listOf(InetAddress.getByName("127.0.0.1")) },
            initialMode = SiteUnblockMode.DOH_ONLY
        ).apply {
            allowLoopbackUpstreamForTests = true
            maxWorkersPerPool = 1
            segmentDelayMs = 0L
        }
        val port = proxy.start()
        try {
            Socket("127.0.0.1", port).use { firstClient ->
                firstClient.soTimeout = 4_000
                firstClient.getOutputStream().write(
                    "CONNECT cap.test:${serverSocket.localPort} HTTP/1.1\r\nHost: cap.test:${serverSocket.localPort}\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1)
                )
                firstClient.getOutputStream().flush()
                val firstHeader = readHeaderUntilBlankLine(firstClient.getInputStream())
                assertTrue(firstHeader.startsWith("HTTP/1.1 200"))
                assertTrue(tunnelEstablished.await(3, java.util.concurrent.TimeUnit.SECONDS))

                // While the sole client worker is occupied, a 2nd connection must get 503 immediately.
                Socket("127.0.0.1", port).use { overflowClient ->
                    overflowClient.soTimeout = 3_000
                    overflowClient.getOutputStream().write(
                        "CONNECT overflow.test:${serverSocket.localPort} HTTP/1.1\r\nHost: overflow.test:${serverSocket.localPort}\r\n\r\n"
                            .toByteArray(Charsets.ISO_8859_1)
                    )
                    overflowClient.getOutputStream().flush()
                    val overflowHeader = readHeaderUntilBlankLine(overflowClient.getInputStream())
                    assertTrue("Expected 503 when pool is full, got: $overflowHeader", overflowHeader.startsWith("HTTP/1.1 503"))
                }

                releaseFirst.countDown()
                firstClient.getOutputStream().write("REQ".toByteArray(Charsets.ISO_8859_1))
                firstClient.getOutputStream().flush()
                firstClient.shutdownOutput()
                assertEquals("DONE", String(firstClient.getInputStream().readBytes(), Charsets.ISO_8859_1))
            }

            // Wait briefly for the first worker to return to the pool, then verify clean recovery.
            var recovered = false
            repeat(20) {
                if (recovered) return@repeat
                runCatching {
                    Socket("127.0.0.1", port).use { retryClient ->
                        retryClient.soTimeout = 3_000
                        retryClient.getOutputStream().write(
                            "CONNECT cap.test:${serverSocket.localPort} HTTP/1.1\r\nHost: cap.test:${serverSocket.localPort}\r\n\r\n"
                                .toByteArray(Charsets.ISO_8859_1)
                        )
                        retryClient.getOutputStream().flush()
                        val header = readHeaderUntilBlankLine(retryClient.getInputStream())
                        if (header.startsWith("HTTP/1.1 200")) {
                            retryClient.getOutputStream().write("REQ".toByteArray(Charsets.ISO_8859_1))
                            retryClient.getOutputStream().flush()
                            retryClient.shutdownOutput()
                            assertEquals("OK_AFTER", String(retryClient.getInputStream().readBytes(), Charsets.ISO_8859_1))
                            recovered = true
                        }
                    }
                }
                if (!recovered) Thread.sleep(25L)
            }
            assertTrue("Expected proxy to recover cleanly once worker freed", recovered)
        } finally {
            releaseFirst.countDown()
            proxy.stop()
            runCatching { serverSocket.close() }
            serverThread.join(2_000L)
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
        val (trrModeOn, trrUriOn) = GeckoRuntimeManager.resolveTrrConfig(
            BrowserPreferences(siteUnblockMode = SiteUnblockMode.DOH_AND_DPI, dohProvider = DohProvider.CLOUDFLARE)
        )
        assertEquals(GeckoRuntimeSettings.TRR_MODE_FIRST, trrModeOn)
        assertTrue(trrUriOn.startsWith("https://"))

        val (trrModeOff, trrUriOff) = GeckoRuntimeManager.resolveTrrConfig(
            BrowserPreferences(siteUnblockMode = SiteUnblockMode.OFF, dohProvider = DohProvider.CLOUDFLARE)
        )
        assertEquals(GeckoRuntimeSettings.TRR_MODE_OFF, trrModeOff)
        assertEquals("", trrUriOff)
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
                        errorCode = WebRequestError.ERROR_UNKNOWN_HOST,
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

    @Test
    fun loopbackProxy_bufferedHeaderReader_preservesPayloadAcrossChunksAndMinimizesSyscalls() {
        val proxy = OrbitLocalUnblockProxy(hostResolver = { emptyList() })

        // 1. Single-chunk header + trailing POST body uses minimal underlying read() calls
        val simpleHeader = "POST /upload HTTP/1.1\r\nHost: example.com\r\nContent-Length: 13\r\n\r\n"
        val simpleBody = "BODY_DATA_123".toByteArray(Charsets.ISO_8859_1)
        val combinedSimple = simpleHeader.toByteArray(Charsets.ISO_8859_1) + simpleBody
        val underlyingReadCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val countingInput = object : java.io.ByteArrayInputStream(combinedSimple) {
            override fun read(): Int {
                underlyingReadCalls.incrementAndGet()
                return super.read()
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                underlyingReadCalls.incrementAndGet()
                return super.read(b, off, len)
            }
        }
        val bufferedSimple = java.io.BufferedInputStream(countingInput, 8 * 1024)
        assertEquals(simpleHeader, proxy.readHttpHeaderBlock(bufferedSimple))
        assertTrue(
            "Expected buffered header read to avoid 1-byte-per-call overhead, got ${underlyingReadCalls.get()} calls",
            underlyingReadCalls.get() <= 2
        )
        assertArrayEquals(simpleBody, bufferedSimple.readBytes())

        // 2. Multi-chunk header (> 4 KB) with trailing binary bytes preserves exact boundary
        val paddingHeader = "X-Pad: " + "a".repeat(4_500) + "\r\n"
        val largeHeader = "POST /big HTTP/1.1\r\nHost: example.com\r\n$paddingHeader\r\n"
        val binaryTail = byteArrayOf(0x16, 0x03, 0x01, 0x00, 0x05, 0x42, 0x7F, -1)
        val bufferedLarge = java.io.BufferedInputStream(
            java.io.ByteArrayInputStream(largeHeader.toByteArray(Charsets.ISO_8859_1) + binaryTail),
            8 * 1024
        )
        assertEquals(largeHeader, proxy.readHttpHeaderBlock(bufferedLarge))
        assertArrayEquals(binaryTail, bufferedLarge.readBytes())

        // 3. Truncated stream returns null
        val truncated = java.io.BufferedInputStream(
            java.io.ByteArrayInputStream("GET / HTTP/1.1\r\nHost: example.com\r\n".toByteArray(Charsets.ISO_8859_1)),
            8 * 1024
        )
        assertEquals(null, proxy.readHttpHeaderBlock(truncated))

        // 4. Oversized header exceeding 32 KB throws IOException
        val oversized = java.io.BufferedInputStream(
            java.io.ByteArrayInputStream(("X-Big: " + "b".repeat(40 * 1024)).toByteArray(Charsets.ISO_8859_1)),
            8 * 1024
        )
        var rejectedOversized = false
        try {
            proxy.readHttpHeaderBlock(oversized)
        } catch (_: java.io.IOException) {
            rejectedOversized = true
        }
        assertTrue(rejectedOversized)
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
