package com.example.core.network

import com.example.core.datastore.SiteUnblockMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * In-process 127.0.0.1 HTTP/CONNECT proxy that gives Mozilla GeckoView & OkHttp:
 * 1. Encrypted DNS-over-HTTPS ([OrbitDohDns.resolveForUnblock]) to bypass ISP DNS poisoning.
 * 2. Anti-DPI TLS ClientHello SNI & HTTP Host header segmentation ([AntiDpiSocketStrategy])
 *    when [mode] == [SiteUnblockMode.DOH_AND_DPI].
 *
 * Uses zero `VpnService`, zero external/paid proxies, and preserves full end-to-end TLS
 * between GeckoView/OkHttp and the destination server.
 */
class OrbitLocalUnblockProxy(
    private val hostResolver: (String) -> List<InetAddress>,
    initialMode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI
) {
    constructor(
        dohDns: OrbitDohDns,
        initialMode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI
    ) : this(
        hostResolver = { hostname -> dohDns.resolveForUnblock(hostname) },
        initialMode = initialMode
    )

    @Volatile
    var mode: SiteUnblockMode = initialMode

    @Volatile
    var lastBypassedHost: String? = null
        private set

    internal var allowLoopbackUpstreamForTests: Boolean = false
    internal var segmentDelayMs: Long = 4L
    internal var firstByteTimeoutMs: Int = DEFAULT_FIRST_BYTE_TIMEOUT_MS
    @Volatile
    internal var onBypassRecorded: (() -> Unit)? = null

    private val running = AtomicBoolean(false)
    private val bypassedRequests = AtomicLong(0L)
    private val activeConnections = AtomicInteger(0)
    private val threadSeq = AtomicInteger(1)
    private val plainFallbackHosts = ConcurrentHashMap<String, Long>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var executor: ThreadPoolExecutor? = null

    @Volatile
    private var acceptThread: Thread? = null

    val localPort: Int
        get() = serverSocket?.takeIf { !it.isClosed }?.localPort ?: -1

    val isRunning: Boolean
        get() = running.get() && serverSocket?.isClosed == false

    val bypassedRequestsCount: Long
        get() = bypassedRequests.get()

    @Synchronized
    fun start(): Int {
        if (isRunning) return localPort

        val loopback = InetAddress.getByName("127.0.0.1")
        val bound = ServerSocket(0, 64, loopback)
        val pool = createWorkerPool()
        serverSocket = bound
        executor = pool
        running.set(true)

        val thread = Thread(
            { acceptLoop(bound, pool) },
            "orbit-unblock-accept-${bound.localPort}"
        ).apply {
            isDaemon = true
            start()
        }
        acceptThread = thread
        return bound.localPort
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
        executor?.shutdownNow()
        executor = null
        activeConnections.set(0)
    }

    private fun createWorkerPool(): ThreadPoolExecutor {
        val factory = ThreadFactory { runnable ->
            Thread(runnable, "orbit-unblock-worker-${threadSeq.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
        return ThreadPoolExecutor(
            16,
            1024,
            30L,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            factory,
            ThreadPoolExecutor.AbortPolicy()
        )
    }

    private fun acceptLoop(server: ServerSocket, pool: ThreadPoolExecutor) {
        while (running.get() && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                break
            }
            val submitted = runCatching {
                pool.execute { handleClient(client) }
                true
            }.getOrDefault(false)
            if (!submitted) {
                runCatching {
                    client.getOutputStream().write(RESPONSE_503)
                    client.getOutputStream().flush()
                }
                closeQuietly(client)
            }
        }
    }

    private fun handleClient(clientSocket: Socket) {
        activeConnections.incrementAndGet()
        var upstreamSocket: Socket? = null
        try {
            clientSocket.tcpNoDelay = true
            clientSocket.soTimeout = HEADER_READ_TIMEOUT_MS

            val clientIn = clientSocket.getInputStream()
            val clientOut = clientSocket.getOutputStream()

            val headerText = readHttpHeaderBlock(clientIn) ?: return
            val firstLine = headerText.substringBefore("\r\n").trim()
            val parts = firstLine.split(' ', limit = 3)
            if (parts.size < 3) {
                writeErrorResponse(clientOut, RESPONSE_400)
                return
            }

            val method = parts[0].uppercase()
            if (method == "CONNECT") {
                val parsedTarget = AntiDpiSocketStrategy.parseHostAndPort(parts[1], defaultPort = 443)
                if (parsedTarget == null || !isPortPermitted(parsedTarget.second) || isBlockedHostname(parsedTarget.first)) {
                    writeErrorResponse(clientOut, RESPONSE_403)
                    return
                }
                val (host, port) = parsedTarget
                val connected = when (val dialResult = dialTarget(host, port)) {
                    is DialResult.Connected -> dialResult.socket
                    DialResult.BlockedByPolicy -> {
                        writeErrorResponse(clientOut, RESPONSE_403)
                        return
                    }
                    DialResult.Failed -> {
                        writeErrorResponse(clientOut, RESPONSE_502)
                        return
                    }
                }
                upstreamSocket = connected
                connected.soTimeout = firstByteTimeoutMs

                clientOut.write(RESPONSE_200_TUNNEL)
                clientOut.flush()

                recordBypass(host)
                upstreamSocket = relayConnectTunnel(
                    clientSocket = clientSocket,
                    clientIn = clientIn,
                    clientOut = clientOut,
                    initialUpstream = connected,
                    host = host,
                    port = port
                )
            } else {
                val rewritten = AntiDpiSocketStrategy.rewriteProxyHttpRequest(headerText)
                if (rewritten == null) {
                    writeErrorResponse(clientOut, RESPONSE_400)
                    return
                }
                if (!isPortPermitted(rewritten.port) || isBlockedHostname(rewritten.host)) {
                    writeErrorResponse(clientOut, RESPONSE_403)
                    return
                }
                val connected = when (val dialResult = dialTarget(rewritten.host, rewritten.port)) {
                    is DialResult.Connected -> dialResult.socket
                    DialResult.BlockedByPolicy -> {
                        writeErrorResponse(clientOut, RESPONSE_403)
                        return
                    }
                    DialResult.Failed -> {
                        writeErrorResponse(clientOut, RESPONSE_502)
                        return
                    }
                }
                upstreamSocket = connected
                clientSocket.soTimeout = 0
                connected.soTimeout = firstByteTimeoutMs

                recordBypass(rewritten.host)
                val upstreamOut = connected.getOutputStream()
                AntiDpiSocketStrategy.writeHttpHeaderWithSplit(
                    output = upstreamOut,
                    headerBytes = rewritten.headerBytes,
                    splitHostHeader = mode == SiteUnblockMode.DOH_AND_DPI,
                    delayBetweenSegmentsMs = segmentDelayMs
                )
                relayBidirectional(
                    clientSocket = clientSocket,
                    clientIn = clientIn,
                    clientOut = clientOut,
                    upstreamSocket = connected
                )
            }
        } catch (_: HeaderTooLargeException) {
            runCatching { writeErrorResponse(clientSocket.getOutputStream(), RESPONSE_400) }
        } catch (_: IOException) {
            // Normal socket closure / aborted page navigation
        } finally {
            closeQuietly(upstreamSocket)
            closeQuietly(clientSocket)
            activeConnections.decrementAndGet()
        }
    }

    private sealed interface DialResult {
        data class Connected(val socket: Socket) : DialResult
        data object BlockedByPolicy : DialResult
        data object Failed : DialResult
    }

    private fun dialTarget(host: String, port: Int): DialResult {
        val candidates = runCatching { hostResolver(host) }.getOrNull().orEmpty()
        if (candidates.isEmpty()) return DialResult.Failed

        val allowed = candidates.filter { addr ->
            allowLoopbackUpstreamForTests || OrbitDohDns.isPublicRoutableAddress(addr)
        }
        if (allowed.isEmpty()) return DialResult.BlockedByPolicy

        for (address in allowed.take(MAX_DIAL_CANDIDATES)) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
                return DialResult.Connected(socket)
            } catch (_: IOException) {
                closeQuietly(socket)
            }
        }
        return DialResult.Failed
    }

    private fun relayConnectTunnel(
        clientSocket: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        initialUpstream: Socket,
        host: String,
        port: Int
    ): Socket {
        var activeUpstream = initialUpstream
        val firstChunk = ByteArray(RELAY_BUFFER_BYTES)
        val firstLen = clientIn.read(firstChunk)
        if (firstLen <= 0) {
            runCatching { activeUpstream.shutdownOutput() }
            return activeUpstream
        }
        clientSocket.soTimeout = 0

        val canFragmentTls = mode == SiteUnblockMode.DOH_AND_DPI &&
            !isPlainFallbackCached(host) &&
            AntiDpiSocketStrategy.fragmentTlsClientHelloRecord(firstChunk, firstLen) != null

        if (canFragmentTls) {
            val probeOutcome = runCatching {
                val upstreamOut = activeUpstream.getOutputStream()
                AntiDpiSocketStrategy.writeClientHelloWithDpiBypass(
                    output = upstreamOut,
                    data = firstChunk,
                    length = firstLen,
                    delayBetweenSegmentsMs = segmentDelayMs
                )
                activeUpstream.soTimeout = minOf(firstByteTimeoutMs, TLS_FRAGMENT_PROBE_TIMEOUT_MS)
                val probeBuf = ByteArray(RELAY_BUFFER_BYTES)
                val probeRead = activeUpstream.getInputStream().read(probeBuf)
                if (probeRead <= 0 || isFatalTlsAlert(probeBuf, probeRead)) {
                    throw IOException("Fragmented ClientHello rejected by upstream")
                }
                clientOut.write(probeBuf, 0, probeRead)
                clientOut.flush()
                activeUpstream.soTimeout = 0
            }

            if (probeOutcome.isFailure) {
                val err = probeOutcome.exceptionOrNull()
                if (err !is SocketTimeoutException) {
                    recordPlainFallbackHost(host)
                }
                closeQuietly(activeUpstream)
                val retryDial = dialTarget(host, port)
                if (retryDial !is DialResult.Connected) {
                    return activeUpstream
                }
                activeUpstream = retryDial.socket
                activeUpstream.soTimeout = firstByteTimeoutMs
                val retryOut = activeUpstream.getOutputStream()
                retryOut.write(firstChunk, 0, firstLen)
                retryOut.flush()
            }
        } else {
            val upstreamOut = activeUpstream.getOutputStream()
            upstreamOut.write(firstChunk, 0, firstLen)
            upstreamOut.flush()
        }

        relayBidirectional(
            clientSocket = clientSocket,
            clientIn = clientIn,
            clientOut = clientOut,
            upstreamSocket = activeUpstream
        )
        return activeUpstream
    }

    private fun isFatalTlsAlert(buf: ByteArray, length: Int): Boolean {
        return length >= 7 &&
            buf[0] == 0x15.toByte() &&
            buf[1] == 0x03.toByte() &&
            buf[5] == 0x02.toByte()
    }

    private fun isPlainFallbackCached(host: String): Boolean {
        val key = host.trim().lowercase()
        val expiresAt = plainFallbackHosts[key] ?: return false
        if (expiresAt > System.currentTimeMillis()) return true
        plainFallbackHosts.remove(key, expiresAt)
        return false
    }

    private fun recordPlainFallbackHost(host: String) {
        if (plainFallbackHosts.size >= MAX_FALLBACK_CACHE) {
            val now = System.currentTimeMillis()
            plainFallbackHosts.entries.removeIf { it.value <= now }
            if (plainFallbackHosts.size >= MAX_FALLBACK_CACHE) {
                plainFallbackHosts.clear()
            }
        }
        plainFallbackHosts[host.trim().lowercase()] = System.currentTimeMillis() + PLAIN_FALLBACK_TTL_MS
    }

    private fun relayBidirectional(
        clientSocket: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        upstreamSocket: Socket
    ) {
        val upstreamIn = upstreamSocket.getInputStream()
        val upstreamOut = upstreamSocket.getOutputStream()
        val downstreamDone = CountDownLatch(1)

        val downTask = Runnable {
            try {
                pumpStream(
                    input = upstreamIn,
                    output = clientOut,
                    socketToClearTimeoutOnFirstByte = upstreamSocket
                )
                runCatching { clientSocket.shutdownOutput() }
            } catch (_: IOException) {
                closeQuietly(clientSocket)
                closeQuietly(upstreamSocket)
            } finally {
                downstreamDone.countDown()
            }
        }

        val submitted = runCatching {
            executor?.execute(downTask) ?: throw IOException("Proxy executor stopped")
            true
        }.getOrDefault(false)

        if (!submitted) {
            downstreamDone.countDown()
            closeQuietly(upstreamSocket)
            closeQuietly(clientSocket)
            return
        }

        try {
            pumpStream(input = clientIn, output = upstreamOut)
            runCatching { upstreamSocket.shutdownOutput() }
        } catch (_: IOException) {
            closeQuietly(upstreamSocket)
            closeQuietly(clientSocket)
        }
        runCatching { downstreamDone.await(60, TimeUnit.SECONDS) }
    }

    private fun pumpStream(
        input: InputStream,
        output: OutputStream,
        socketToClearTimeoutOnFirstByte: Socket? = null
    ) {
        val buffer = ByteArray(RELAY_BUFFER_BYTES)
        var clearedTimeout = socketToClearTimeoutOnFirstByte == null
        while (running.get()) {
            val read = input.read(buffer)
            if (read == -1) break
            if (read > 0) {
                if (!clearedTimeout) {
                    clearedTimeout = true
                    runCatching { socketToClearTimeoutOnFirstByte?.soTimeout = 0 }
                }
                output.write(buffer, 0, read)
                output.flush()
            }
        }
    }

    private fun recordBypass(host: String) {
        lastBypassedHost = host
        bypassedRequests.incrementAndGet()
        onBypassRecorded?.invoke()
    }

    private fun isBlockedHostname(host: String): Boolean {
        if (allowLoopbackUpstreamForTests) return false
        val lower = host.trim().lowercase()
        return lower == "localhost" ||
            lower.endsWith(".localhost") ||
            lower == "0.0.0.0" ||
            lower == "::" ||
            lower == "::1" ||
            lower.startsWith("127.")
    }

    private fun isPortPermitted(port: Int): Boolean {
        if (port !in 1..65535) return false
        if (allowLoopbackUpstreamForTests) return true
        if (port < 80) return false
        return port !in RESTRICTED_NON_WEB_PORTS
    }

    /**
     * Reads strictly until `\r\n\r\n` one byte at a time so zero subsequent TLS/POST
     * payload bytes are buffered out of [input].
     */
    private fun readHttpHeaderBlock(input: InputStream): String? {
        val out = ByteArrayOutputStream(512)
        var state = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) {
                    return String(out.toByteArray(), Charsets.ISO_8859_1)
                } else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        throw HeaderTooLargeException()
    }

    private fun writeErrorResponse(output: OutputStream, bytes: ByteArray) {
        runCatching {
            output.write(bytes)
            output.flush()
        }
    }

    private fun closeQuietly(socket: Socket?) {
        if (socket != null && !socket.isClosed) {
            runCatching { socket.close() }
        }
    }

    private class HeaderTooLargeException : IOException()

    companion object {
        private const val HEADER_READ_TIMEOUT_MS = 10_000
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val DEFAULT_FIRST_BYTE_TIMEOUT_MS = 25_000
        private const val TLS_FRAGMENT_PROBE_TIMEOUT_MS = 6_000
        private const val PLAIN_FALLBACK_TTL_MS = 10 * 60 * 1_000L
        private const val MAX_FALLBACK_CACHE = 512
        private const val MAX_DIAL_CANDIDATES = 4
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val RELAY_BUFFER_BYTES = 16 * 1024

        private val RESTRICTED_NON_WEB_PORTS = setOf(25, 110, 119, 143, 465, 587, 993, 995)

        private val RESPONSE_200_TUNNEL =
            "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        private val RESPONSE_400 =
            "HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        private val RESPONSE_403 =
            "HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        private val RESPONSE_502 =
            "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        private val RESPONSE_503 =
            "HTTP/1.1 503 Service Unavailable\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
    }
}
