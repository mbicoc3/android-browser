package com.example

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.OrbitDohDns
import com.example.core.network.OrbitLocalUnblockProxy
import com.example.core.webengine.GeckoFilePromptStaging
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.ui.normalizeAcceptTypesToMimeFilters
import com.example.feature.shield.engine.OrbitFilterEngine
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ImageLoadingAndPreviewFixTest {

    @Test
    fun `shield engine never blocks avatars or images via action modifiers or non-image rules`() {
        val engine = OrbitFilterEngine()
        engine.reloadRules(
            sources = listOf(
                "AdGuard" to listOf(
                    "||lh3.googleusercontent.com^\$removeparam=sz",
                    "||lh3.googleusercontent.com^\$badfilter",
                    "||ogs.google.com^\$domain=evil-ad.example",
                    "||gstatic.com^\$script,xhr",
                    "||cdn.arena.ai^\$~image",
                    "/https:/"
                )
            ),
            customRules = emptyList()
        )

        val avatarDecision = engine.evaluateRequest(
            requestUrl = "https://lh3.googleusercontent.com/a/ACg8ocK123=s96-c",
            documentHost = "arena.ai",
            category = WebResourceCategory.IMAGE
        )
        assertFalse(avatarDecision.shouldBlock)

        val scopedHostImage = engine.evaluateRequest(
            requestUrl = "https://ogs.google.com/u/0/widget",
            documentHost = "mail.google.com",
            category = WebResourceCategory.IMAGE
        )
        assertFalse(scopedHostImage.shouldBlock)

        val gstaticImage = engine.evaluateRequest(
            requestUrl = "https://www.gstatic.com/images/branding/product/2x/avatar_96dp.png",
            documentHost = "accounts.google.com",
            category = WebResourceCategory.IMAGE
        )
        assertFalse(gstaticImage.shouldBlock)

        val arenaPreviewImage = engine.evaluateRequest(
            requestUrl = "https://cdn.arena.ai/uploads/preview.webp",
            documentHost = "arena.ai",
            category = WebResourceCategory.IMAGE
        )
        assertFalse(arenaPreviewImage.shouldBlock)

        val exported = engine.exportCompanionShieldConfig(enabled = true)
        assertFalse("lh3.googleusercontent.com" in exported.blockDomains)
        assertFalse("ogs.google.com" in exported.blockDomains)
        assertFalse("gstatic.com" in exported.blockDomains)
        assertFalse("cdn.arena.ai" in exported.blockDomains)
        assertTrue("cdn.arena.ai" in exported.nonImageBlockDomains)
    }

    @Test
    fun `file prompt staging copies content uri to seekable file uri with image extension`() {
        val authority = "com.example.test.uploadprovider"
        Robolectric.buildContentProvider(FakeGalleryProvider::class.java).create(authority)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val contentUri = Uri.parse("content://$authority/photo/42")

        val resolvedName = GeckoFilePromptStaging.resolveSafeFileName(
            resolver = context.contentResolver,
            uri = contentUri,
            rawDisplayName = "arena upload"
        )
        assertEquals("arena_upload.png", resolvedName)

        val stagedUri = GeckoFilePromptStaging.stageSingleUri(context, contentUri)
        assertEquals("file", stagedUri.scheme)
        val stagedFile = File(stagedUri.path!!)
        assertTrue(stagedFile.exists())
        assertTrue(stagedFile.name.endsWith(".png"))
        assertArrayEquals(FakeGalleryProvider.SAMPLE_BYTES, stagedFile.readBytes())
        stagedFile.parentFile?.deleteRecursively()
    }

    @Test
    fun `normalizeAcceptTypesToMimeFilters parses extensions and comma lists`() {
        val normalized = normalizeAcceptTypesToMimeFilters(
            listOf("image/png, image/jpeg", ".webp, .avif, */*")
        )
        assertEquals(
            listOf("image/png", "image/jpeg", "image/webp", "image/avif"),
            normalized
        )
    }

    @Test
    fun `loopback proxy retries unmodified ClientHello when upstream rejects tls fragmentation and caches fallback`() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val mockUpstream = ServerSocket(0, 16, loopback)
        val upstreamPort = mockUpstream.localPort
        val connectionAttempts = AtomicInteger(0)

        val serverThread = Thread {
            while (!mockUpstream.isClosed) {
                val conn = runCatching { mockUpstream.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        conn.use { s ->
                            val input = s.getInputStream()
                            val buf = ByteArray(4096)
                            val firstRead = input.read(buf)
                            if (firstRead <= 0) return@use
                            val headerPayloadLen = ((buf[3].toInt() and 0xFF) shl 8) or (buf[4].toInt() and 0xFF)
                            val wasFragmented = 5 + headerPayloadLen < expectedClientHelloSize()
                            if (wasFragmented) {
                                // Strict TLS terminator resets connection on fragmented ClientHello
                                return@use
                            }
                            connectionAttempts.incrementAndGet()
                            s.getOutputStream().write("PLAIN_OK".toByteArray(Charsets.US_ASCII))
                            s.getOutputStream().flush()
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
            segmentDelayMs = 0L
        }
        val proxyPort = proxy.start()

        try {
            val clientHello = buildSampleTlsClientHello("strict-cdn.example")
            repeat(2) {
                Socket("127.0.0.1", proxyPort).use { client ->
                    client.soTimeout = 4_000
                    val out = client.getOutputStream()
                    val input = client.getInputStream()
                    out.write(
                        "CONNECT strict-cdn.example:$upstreamPort HTTP/1.1\r\nHost: strict-cdn.example:$upstreamPort\r\n\r\n"
                            .toByteArray(Charsets.ISO_8859_1)
                    )
                    out.flush()
                    val status = readHttpStatus(input)
                    assertTrue("Expected 200 tunnel, got $status", status.startsWith("HTTP/1.1 200"))

                    out.write(clientHello)
                    out.flush()

                    val ack = input.readBytes().toString(Charsets.US_ASCII)
                    assertEquals("PLAIN_OK", ack)
                }
            }
            assertEquals(2, connectionAttempts.get())
        } finally {
            proxy.stop()
            runCatching { mockUpstream.close() }
            serverThread.interrupt()
        }
    }

    @Test
    fun `orbitDohDns deduplicates concurrent unblock lookups and falls back from A failure to AAAA`() {
        val networkCalls = AtomicInteger(0)
        val startGate = CountDownLatch(1)

        val mockDohClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body!!.writeTo(buf)
                val query = buf.readByteArray()
                val qType = extractQType(query)
                networkCalls.incrementAndGet()

                if (qType == OrbitDohDns.TYPE_A) {
                    // Simulate IPv6-only host: valid HTTP 200 TYPE_A response with 0 answer RRs -> resolver tries TYPE_AAAA
                    val txId = ((query[0].toInt() and 0xFF) shl 8) or (query[1].toInt() and 0xFF)
                    val emptyAResponse = byteArrayOf(
                        ((txId ushr 8) and 0xFF).toByte(), (txId and 0xFF).toByte(),
                        0x81.toByte(), 0x80.toByte(),
                        0, 0, 0, 0, 0, 0, 0, 0
                    )
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_2)
                        .code(200)
                        .message("OK")
                        .body(emptyAResponse.toResponseBody("application/dns-message".toMediaType()))
                        .build()
                } else {
                    Thread.sleep(60L)
                    val respBytes = buildSyntheticAaaaResponse(
                        txId = ((query[0].toInt() and 0xFF) shl 8) or (query[1].toInt() and 0xFF),
                        ipBytes = InetAddress.getByName("2607:f8b0:4005:80b::200e").address
                    )
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_2)
                        .code(200)
                        .message("OK")
                        .body(respBytes.toResponseBody("application/dns-message".toMediaType()))
                        .build()
                }
            })
            .build()

        val dohDns = OrbitDohDns(customDohHttpClient = mockDohClient)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..4).map {
                pool.submit(Callable {
                    startGate.await(2, TimeUnit.SECONDS)
                    dohDns.resolveForUnblock("lh3.googleusercontent.com")
                })
            }
            startGate.countDown()
            val results = tasks.map { it.get(5, TimeUnit.SECONDS) }
            results.forEach { addrs ->
                assertEquals(listOf(InetAddress.getByName("2607:f8b0:4005:80b::200e")), addrs)
            }
            // Singleflight ensures 4 concurrent callers trigger only 1 A + 1 AAAA call (<= 2 total)
            assertTrue("Expected <= 2 DoH calls via singleflight, got ${networkCalls.get()}", networkCalls.get() <= 2)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun readHttpStatus(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream(128)
        var state = 0
        while (out.size() < 4096) {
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

    private fun expectedClientHelloSize(): Int = buildSampleTlsClientHello("strict-cdn.example").size

    private fun buildSampleTlsClientHello(hostname: String): ByteArray {
        val hostBytes = hostname.toByteArray(Charsets.US_ASCII)
        val sniListLen = 1 + 2 + hostBytes.size
        val sniExtData = ByteArrayOutputStream().apply {
            write((sniListLen ushr 8) and 0xFF); write(sniListLen and 0xFF)
            write(0x00)
            write((hostBytes.size ushr 8) and 0xFF); write(hostBytes.size and 0xFF)
            write(hostBytes)
        }.toByteArray()

        val extensionsBlock = ByteArrayOutputStream().apply {
            write(0x00); write(0x00)
            write((sniExtData.size ushr 8) and 0xFF); write(sniExtData.size and 0xFF)
            write(sniExtData)
        }.toByteArray()

        val clientHelloBody = ByteArrayOutputStream().apply {
            write(0x03); write(0x03)
            write(ByteArray(32) { 0x42 })
            write(0x00)
            write(0x00); write(0x02); write(0x13); write(0x01)
            write(0x01); write(0x00)
            write((extensionsBlock.size ushr 8) and 0xFF); write(extensionsBlock.size and 0xFF)
            write(extensionsBlock)
        }.toByteArray()

        val handshakeLen = clientHelloBody.size
        val handshake = ByteArrayOutputStream().apply {
            write(0x01)
            write((handshakeLen ushr 16) and 0xFF)
            write((handshakeLen ushr 8) and 0xFF)
            write(handshakeLen and 0xFF)
            write(clientHelloBody)
        }.toByteArray()

        val recordLen = handshake.size
        return ByteArrayOutputStream().apply {
            write(0x16); write(0x03); write(0x01)
            write((recordLen ushr 8) and 0xFF); write(recordLen and 0xFF)
            write(handshake)
        }.toByteArray()
    }

    private fun extractQType(query: ByteArray): Int {
        if (query.size < 4) return 0
        val idx = query.size - 4
        return ((query[idx].toInt() and 0xFF) shl 8) or (query[idx + 1].toInt() and 0xFF)
    }

    private fun buildSyntheticAaaaResponse(txId: Int, ipBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((txId ushr 8) and 0xFF); out.write(txId and 0xFF)
        out.write(0x81); out.write(0x80) // standard response, rcode=0
        out.write(0x00); out.write(0x00) // QDCOUNT = 0
        out.write(0x00); out.write(0x01) // ANCOUNT = 1
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        out.write(0x00) // root name
        out.write(0x00); out.write(OrbitDohDns.TYPE_AAAA)
        out.write(0x00); out.write(0x01) // IN
        out.write(0x00); out.write(0x00); out.write(0x01); out.write(0x2C) // TTL 300s
        out.write(0x00); out.write(16) // RDLEN 16
        out.write(ipBytes)
        return out.toByteArray()
    }

    class FakeGalleryProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any>("arena upload", SAMPLE_BYTES.size.toLong()))
            }
        }

        override fun getType(uri: Uri): String = "image/png"

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val tmp = File.createTempFile("fake_gallery_", ".bin", context!!.cacheDir)
            tmp.writeBytes(SAMPLE_BYTES)
            return ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        companion object {
            val SAMPLE_BYTES = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x42, 0x43)
        }
    }
}
