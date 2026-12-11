package com.example.core.webengine

import android.os.Build
import android.os.Handler
import android.os.Looper
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.SiteUnblockStatus
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * Resolves and applies Mozilla GeckoView's Necko HTTP/HTTPS proxy preferences (`PREF_BRANCH_DEFAULT`)
 * so GeckoView page, subresource, and WebExtension requests route through Orbit's local Anti-DPI
 * proxy (`127.0.0.1:<port>`) whenever [SiteUnblockMode.DOH_AND_DPI] is active.
 */
object GeckoProxyConfigurator {

    internal const val PROXY_CONFIG_DIRECT = 0
    internal const val PROXY_CONFIG_MANUAL = 1
    internal const val PROXY_CONFIG_SYSTEM = 5
    internal const val LOOPBACK_PROXY_HOST = "127.0.0.1"
    internal const val DEFAULT_NO_PROXIES_ON =
        "localhost, 127.0.0.1, ::1, 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, 169.254.0.0/16, .local"

    internal const val PREF_PROXY_TYPE = "network.proxy.type"
    internal const val PREF_PROXY_HTTP = "network.proxy.http"
    internal const val PREF_PROXY_HTTP_PORT = "network.proxy.http_port"
    internal const val PREF_PROXY_SSL = "network.proxy.ssl"
    internal const val PREF_PROXY_SSL_PORT = "network.proxy.ssl_port"
    internal const val PREF_PROXY_SHARE = "network.proxy.share_proxy_settings"
    internal const val PREF_PROXY_NO_PROXIES_ON = "network.proxy.no_proxies_on"

    data class GeckoProxyConfig(
        val enabled: Boolean,
        val proxyType: Int,
        val host: String,
        val port: Int,
        val shareProxySettings: Boolean,
        val noProxiesOn: String
    )

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val stateLock = Any()

    @Volatile
    private var desiredConfig: GeckoProxyConfig? = null

    @Volatile
    private var lastAppliedConfig: GeckoProxyConfig? = null

    @Volatile
    private var pendingMainDispatch: Boolean = false

    internal fun resolveConfig(
        mode: SiteUnblockMode,
        isTunnelActive: Boolean,
        localPort: Int
    ): GeckoProxyConfig {
        val shouldRouteProxy = mode == SiteUnblockMode.DOH_AND_DPI &&
            isTunnelActive &&
            localPort in 1..65535
        return if (shouldRouteProxy) {
            GeckoProxyConfig(
                enabled = true,
                proxyType = PROXY_CONFIG_MANUAL,
                host = LOOPBACK_PROXY_HOST,
                port = localPort,
                shareProxySettings = false,
                noProxiesOn = DEFAULT_NO_PROXIES_ON
            )
        } else {
            GeckoProxyConfig(
                enabled = false,
                proxyType = PROXY_CONFIG_SYSTEM,
                host = "",
                port = 0,
                shareProxySettings = false,
                noProxiesOn = ""
            )
        }
    }

    internal fun resolveConfig(status: SiteUnblockStatus): GeckoProxyConfig =
        resolveConfig(
            mode = status.mode,
            isTunnelActive = status.isTunnelActive,
            localPort = status.localPort
        )

    internal fun shouldApplyConfig(previous: GeckoProxyConfig?, next: GeckoProxyConfig): Boolean =
        previous != next

    fun syncFromStatus(status: SiteUnblockStatus, force: Boolean = false) {
        val nextConfig = resolveConfig(status)
        if (!GeckoRuntimeManager.isInitialized() || isRobolectricEnvironment()) {
            return
        }
        val shouldSchedule = synchronized(stateLock) {
            desiredConfig = nextConfig
            if (!force && !shouldApplyConfig(lastAppliedConfig, nextConfig)) {
                return
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                false
            } else {
                val alreadyScheduled = pendingMainDispatch
                pendingMainDispatch = true
                !alreadyScheduled
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyDesiredOnMainThread(force = force)
        } else if (shouldSchedule) {
            mainHandler.post { applyDesiredOnMainThread(force = false) }
        }
    }

    internal fun resetCachedStateForTests() {
        synchronized(stateLock) {
            desiredConfig = null
            lastAppliedConfig = null
            pendingMainDispatch = false
        }
    }

    @androidx.annotation.OptIn(ExperimentalGeckoViewApi::class)
    private fun applyDesiredOnMainThread(force: Boolean) {
        val targetConfig: GeckoProxyConfig = synchronized(stateLock) {
            pendingMainDispatch = false
            val target = desiredConfig ?: return
            if (!GeckoRuntimeManager.isInitialized() || isRobolectricEnvironment()) {
                return
            }
            if (!force && !shouldApplyConfig(lastAppliedConfig, target)) {
                return
            }
            lastAppliedConfig = target
            target
        }

        runCatching {
            val prefs = buildSetPreferences(targetConfig)
            GeckoPreferenceController.setGeckoPrefs(prefs).accept(
                { _ -> },
                { _ -> invalidateLastAppliedIfMatching(targetConfig) }
            )
        }.onFailure {
            invalidateLastAppliedIfMatching(targetConfig)
        }
    }

    private fun invalidateLastAppliedIfMatching(failedConfig: GeckoProxyConfig) {
        synchronized(stateLock) {
            if (lastAppliedConfig == failedConfig) {
                lastAppliedConfig = null
            }
        }
    }

    @androidx.annotation.OptIn(ExperimentalGeckoViewApi::class)
    internal fun buildSetPreferences(
        config: GeckoProxyConfig
    ): List<GeckoPreferenceController.SetGeckoPreference<*>> {
        val branch = GeckoPreferenceController.PREF_BRANCH_DEFAULT
        return listOf(
            GeckoPreferenceController.SetGeckoPreference.setIntPref(
                PREF_PROXY_TYPE,
                config.proxyType,
                branch
            ),
            GeckoPreferenceController.SetGeckoPreference.setStringPref(
                PREF_PROXY_HTTP,
                config.host,
                branch
            ),
            GeckoPreferenceController.SetGeckoPreference.setIntPref(
                PREF_PROXY_HTTP_PORT,
                config.port,
                branch
            ),
            GeckoPreferenceController.SetGeckoPreference.setStringPref(
                PREF_PROXY_SSL,
                config.host,
                branch
            ),
            GeckoPreferenceController.SetGeckoPreference.setIntPref(
                PREF_PROXY_SSL_PORT,
                config.port,
                branch
            ),
            GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                PREF_PROXY_SHARE,
                config.shareProxySettings,
                branch
            ),
            GeckoPreferenceController.SetGeckoPreference.setStringPref(
                PREF_PROXY_NO_PROXIES_ON,
                config.noProxiesOn,
                branch
            )
        )
    }

    private fun isRobolectricEnvironment(): Boolean =
        Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
}
