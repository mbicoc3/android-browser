package com.example.core.network

import com.example.core.datastore.SiteUnblockMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class SiteUnblockStatus(
    val mode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI,
    val isWebViewProxySupported: Boolean = true,
    val isTunnelActive: Boolean = false,
    val localPort: Int = -1,
    val bypassedRequestsCount: Long = 0L,
    val lastBypassedHost: String? = null,
    val dohProvider: DohProvider = DohProvider.CLOUDFLARE,
    val isGeckoProxyActive: Boolean = false
)

data class UnblockDiagnosticReport(
    val dnsIps: List<String>,
    val tlsProtocol: String,
    val elapsedMs: Long,
    val viaLoopbackProxy: Boolean,
    val mode: SiteUnblockMode
)

/**
 * Coordinates [OrbitDohDns] + [OrbitLocalUnblockProxy] telemetry & anti-DPI diagnostics.
 * Under Mozilla GeckoView:
 * - DoH (TRR) is enforced by [com.example.core.webengine.GeckoRuntimeManager]
 * - In [SiteUnblockMode.DOH_AND_DPI], GeckoView HTTP/HTTPS traffic also routes through
 *   [OrbitLocalUnblockProxy] (`127.0.0.1:<port>`) via [com.example.core.webengine.GeckoProxyConfigurator]
 * - OkHttp network calls (Favicons, Downloads, Diagnostics) use [OrbitDohDns] and [OrbitLocalUnblockProxy].
 */
class OrbitSiteUnblockManager(
    private val dohDns: OrbitDohDns
) {
    private val proxy = OrbitLocalUnblockProxy(dohDns).apply {
        onBypassRecorded = { publishStatus(currentMode) }
    }
    private val lock = Any()
    private val proxyStateListeners = CopyOnWriteArrayList<(SiteUnblockStatus) -> Unit>()

    private val _status = MutableStateFlow(
        SiteUnblockStatus(
            mode = SiteUnblockMode.DOH_AND_DPI,
            isWebViewProxySupported = true,
            dohProvider = dohDns.currentProvider
        )
    )
    val status: StateFlow<SiteUnblockStatus> = _status.asStateFlow()

    @Volatile
    private var currentMode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI

    @Volatile
    private var hasExplicitModeApplied: Boolean = false

    fun addProxyStateListener(
        notifyImmediately: Boolean = true,
        listener: (SiteUnblockStatus) -> Unit
    ): () -> Unit {
        proxyStateListeners.add(listener)
        if (notifyImmediately) {
            listener(_status.value)
        }
        return { proxyStateListeners.remove(listener) }
    }

    fun applyModeIfUnset(mode: SiteUnblockMode) {
        val snapshot = synchronized(lock) {
            if (hasExplicitModeApplied) null
            else applyModeLocked(mode)
        }
        snapshot?.let(::notifyProxyStateListeners)
    }

    fun applyMode(mode: SiteUnblockMode) {
        val snapshot = synchronized(lock) {
            applyModeLocked(mode)
        }
        notifyProxyStateListeners(snapshot)
    }

    fun refreshStats() {
        publishStatus(currentMode)
    }

    fun shutdown() {
        val snapshot = synchronized(lock) {
            proxy.stop()
            publishStatus(currentMode)
        }
        notifyProxyStateListeners(snapshot)
    }

    private fun applyModeLocked(mode: SiteUnblockMode): SiteUnblockStatus {
        hasExplicitModeApplied = true
        currentMode = mode
        proxy.mode = mode
        if (mode.isEnabled) {
            proxy.start()
        } else {
            proxy.stop()
        }
        return publishStatus(mode)
    }

    private fun notifyProxyStateListeners(snapshot: SiteUnblockStatus) {
        proxyStateListeners.forEach { listener ->
            runCatching { listener(snapshot) }
        }
    }

    /**
     * Runs an end-to-end live check (DoH lookup + Anti-DPI TLS handshake) on a background thread.
     */
    fun testUnblockEngine(testHost: String = "example.com"): Result<UnblockDiagnosticReport> {
        return runCatching {
            val startedAt = System.currentTimeMillis()
            val resolved = dohDns.resolveForUnblock(testHost)
            require(resolved.isNotEmpty()) { "DoH returned no public IPs for $testHost" }

            val activePort = proxy.localPort.takeIf { proxy.isRunning && currentMode.isEnabled }
            val protocol = if (activePort != null) {
                runTunnelTlsHandshake(activePort, testHost)
            } else {
                runDirectTlsHandshake(resolved.first(), testHost)
            }

            refreshStats()
            UnblockDiagnosticReport(
                dnsIps = resolved.mapNotNull { it.hostAddress },
                tlsProtocol = protocol,
                elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
                viaLoopbackProxy = activePort != null,
                mode = currentMode
            )
        }
    }

    private fun runTunnelTlsHandshake(proxyPort: Int, host: String): String {
        val rawSocket = Socket()
        try {
            rawSocket.soTimeout = 7_000
            rawSocket.tcpNoDelay = true
            rawSocket.connect(InetSocketAddress("127.0.0.1", proxyPort), 5_000)

            val connectReq = "CONNECT $host:443 HTTP/1.1\r\nHost: $host:443\r\n\r\n"
                .toByteArray(Charsets.ISO_8859_1)
            rawSocket.getOutputStream().write(connectReq)
            rawSocket.getOutputStream().flush()

            val responseHeader = readConnectStatusHeader(rawSocket)
            require(responseHeader.startsWith("HTTP/1.1 200") || responseHeader.startsWith("HTTP/1.0 200")) {
                "Tunnel rejected: ${responseHeader.lineSequence().firstOrNull().orEmpty()}"
            }

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val tlsSocket = factory.createSocket(rawSocket, host, 443, true) as SSLSocket
            configureSni(tlsSocket, host)
            tlsSocket.startHandshake()
            val protocol = tlsSocket.session.protocol
            runCatching { tlsSocket.close() }
            return protocol
        } finally {
            runCatching { rawSocket.close() }
        }
    }

    private fun runDirectTlsHandshake(address: java.net.InetAddress, host: String): String {
        val rawSocket = Socket()
        try {
            rawSocket.soTimeout = 7_000
            rawSocket.connect(InetSocketAddress(address, 443), 5_000)
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val tlsSocket = factory.createSocket(rawSocket, host, 443, true) as SSLSocket
            configureSni(tlsSocket, host)
            tlsSocket.startHandshake()
            val protocol = tlsSocket.session.protocol
            runCatching { tlsSocket.close() }
            return protocol
        } finally {
            runCatching { rawSocket.close() }
        }
    }

    private fun configureSni(sslSocket: SSLSocket, host: String) {
        runCatching {
            val params: SSLParameters = sslSocket.sslParameters
            params.serverNames = listOf(SNIHostName(host))
            sslSocket.sslParameters = params
        }
    }

    private fun readConnectStatusHeader(socket: Socket): String {
        val input = socket.getInputStream()
        val buf = ByteArrayOutputStream(128)
        var state = 0
        while (buf.size() < 4096) {
            val b = input.read()
            if (b == -1) break
            buf.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) break else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        return String(buf.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun publishStatus(mode: SiteUnblockMode): SiteUnblockStatus {
        val tunnelActive = proxy.isRunning && mode.isEnabled
        val activePort = proxy.localPort
        val geckoProxyActive = mode == SiteUnblockMode.DOH_AND_DPI &&
            tunnelActive &&
            activePort in 1..65535
        val next = SiteUnblockStatus(
            mode = mode,
            isWebViewProxySupported = true,
            isTunnelActive = tunnelActive,
            localPort = activePort,
            bypassedRequestsCount = proxy.bypassedRequestsCount,
            lastBypassedHost = proxy.lastBypassedHost,
            dohProvider = dohDns.currentProvider,
            isGeckoProxyActive = geckoProxyActive
        )
        _status.value = next
        return next
    }
}
