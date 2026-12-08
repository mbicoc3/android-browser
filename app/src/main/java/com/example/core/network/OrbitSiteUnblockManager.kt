package com.example.core.network

import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.core.datastore.SiteUnblockMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executor
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class SiteUnblockStatus(
    val mode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI,
    val isWebViewProxySupported: Boolean = false,
    val isTunnelActive: Boolean = false,
    val localPort: Int = -1,
    val bypassedRequestsCount: Long = 0L,
    val lastBypassedHost: String? = null,
    val dohProvider: DohProvider = DohProvider.CLOUDFLARE
)

data class UnblockDiagnosticReport(
    val dnsIps: List<String>,
    val tlsProtocol: String,
    val elapsedMs: Long,
    val viaLoopbackProxy: Boolean,
    val mode: SiteUnblockMode
)

/**
 * Coordinates [OrbitLocalUnblockProxy] with Chromium WebView via
 * `androidx.webkit.ProxyController` (`WebViewFeature.PROXY_OVERRIDE`).
 */
class OrbitSiteUnblockManager(
    private val dohDns: OrbitDohDns
) {
    private val proxy = OrbitLocalUnblockProxy(dohDns).apply {
        onBypassRecorded = { publishCurrentStatus() }
    }
    private val lock = Any()
    private val directExecutor = Executor { runnable -> runnable.run() }
    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let(::Handler) }.getOrNull()
    }

    private val _status = MutableStateFlow(
        SiteUnblockStatus(
            mode = SiteUnblockMode.DOH_AND_DPI,
            dohProvider = dohDns.currentProvider
        )
    )
    val status: StateFlow<SiteUnblockStatus> = _status.asStateFlow()

    @Volatile
    private var currentMode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI

    @Volatile
    private var cachedProxySupported: Boolean? = null

    @Volatile
    private var proxyOverrideFailed: Boolean = false

    private var applyGeneration: Long = 0L

    fun applyMode(mode: SiteUnblockMode) {
        val gen: Long
        val supported: Boolean
        var activePort = -1
        synchronized(lock) {
            gen = ++applyGeneration
            currentMode = mode
            proxy.mode = mode
            supported = runCatching {
                WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
            }.getOrDefault(false)
            cachedProxySupported = supported

            if (mode.isEnabled && supported) {
                activePort = proxy.start()
                proxyOverrideFailed = false
            } else {
                proxy.stop()
                proxyOverrideFailed = false
            }
            publishStatus(mode, supported)
        }

        if (!supported) return

        if (mode.isEnabled && activePort > 0) {
            val fullConfig = buildProxyConfig(activePort)
            val minimalConfig = buildMinimalProxyConfig(activePort)
            dispatchToMainIfNeeded {
                val stillCurrent = synchronized(lock) { applyGeneration == gen }
                if (!stillCurrent) return@dispatchToMainIfNeeded
                applyProxyOverrideWithFallback(
                    fullConfig = fullConfig,
                    minimalConfig = minimalConfig,
                    gen = gen,
                    mode = mode,
                    supported = supported
                )
            }
        } else {
            dispatchToMainIfNeeded {
                val stillCurrent = synchronized(lock) { applyGeneration == gen }
                if (!stillCurrent) return@dispatchToMainIfNeeded
                runCatching {
                    ProxyController.getInstance().clearProxyOverride(directExecutor) {
                        publishStatus(mode, supported)
                    }
                }
            }
        }
    }

    fun refreshStats() {
        val supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        }.getOrDefault(false)
        cachedProxySupported = supported
        publishStatus(currentMode, supported)
    }

    private fun publishCurrentStatus() {
        val supported = cachedProxySupported ?: runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        }.getOrDefault(false).also { cachedProxySupported = it }
        publishStatus(currentMode, supported)
    }

    fun shutdown() {
        val supported: Boolean
        synchronized(lock) {
            applyGeneration++
            supported = runCatching {
                WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
            }.getOrDefault(false)
            cachedProxySupported = supported
            proxy.stop()
            proxyOverrideFailed = false
            publishStatus(currentMode, supported)
        }
        if (supported) {
            dispatchToMainIfNeeded {
                runCatching {
                    ProxyController.getInstance().clearProxyOverride(directExecutor) {}
                }
            }
        }
    }

    private fun applyProxyOverrideWithFallback(
        fullConfig: ProxyConfig,
        minimalConfig: ProxyConfig,
        gen: Long,
        mode: SiteUnblockMode,
        supported: Boolean
    ) {
        val fullApplied = runCatching {
            ProxyController.getInstance().setProxyOverride(fullConfig, directExecutor) {
                if (synchronized(lock) { applyGeneration == gen }) {
                    proxyOverrideFailed = false
                    publishStatus(mode, supported)
                }
            }
            true
        }.getOrDefault(false)
        if (fullApplied) return

        val minimalApplied = runCatching {
            ProxyController.getInstance().setProxyOverride(minimalConfig, directExecutor) {
                if (synchronized(lock) { applyGeneration == gen }) {
                    proxyOverrideFailed = false
                    publishStatus(mode, supported)
                }
            }
            true
        }.getOrDefault(false)

        if (!minimalApplied && synchronized(lock) { applyGeneration == gen }) {
            proxyOverrideFailed = true
            publishStatus(mode, supported)
        }
    }

    private fun dispatchToMainIfNeeded(block: () -> Unit) {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        val onMain = mainLooper != null && runCatching { mainLooper.isCurrentThread }.getOrDefault(true)
        if (mainLooper == null || onMain) {
            block()
        } else {
            val posted = mainHandler?.post(block) ?: false
            if (!posted) block()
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

    private fun publishStatus(mode: SiteUnblockMode, proxySupported: Boolean) {
        _status.value = SiteUnblockStatus(
            mode = mode,
            isWebViewProxySupported = proxySupported,
            isTunnelActive = proxy.isRunning && mode.isEnabled && proxySupported && !proxyOverrideFailed,
            localPort = proxy.localPort,
            bypassedRequestsCount = proxy.bypassedRequestsCount,
            lastBypassedHost = proxy.lastBypassedHost,
            dohProvider = dohDns.currentProvider
        )
    }

    companion object {
        internal fun buildProxyConfig(port: Int): ProxyConfig {
            return ProxyConfig.Builder()
                .addProxyRule("127.0.0.1:$port")
                .bypassSimpleHostnames()
                .addBypassRule("localhost")
                .addBypassRule("127.0.0.1")
                .addBypassRule("[::1]")
                .addBypassRule("10.0.0.0/8")
                .addBypassRule("172.16.0.0/12")
                .addBypassRule("192.168.0.0/16")
                .addBypassRule("169.254.0.0/16")
                .addBypassRule("fc00::/7")
                .addBypassRule("fe80::/10")
                .addBypassRule("*.local")
                .build()
        }

        internal fun buildMinimalProxyConfig(port: Int): ProxyConfig {
            return ProxyConfig.Builder()
                .addProxyRule("127.0.0.1:$port")
                .bypassSimpleHostnames()
                .addBypassRule("localhost")
                .addBypassRule("127.0.0.1")
                .addBypassRule("[::1]")
                .build()
        }
    }
}
