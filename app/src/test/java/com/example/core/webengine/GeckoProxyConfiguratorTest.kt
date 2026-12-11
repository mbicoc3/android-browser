package com.example.core.webengine

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.DohProvider
import com.example.core.network.OrbitDohDns
import com.example.core.network.OrbitSiteUnblockManager
import com.example.core.network.PrivateDnsMode
import com.example.core.network.PrivateDnsStatus
import com.example.core.network.SiteUnblockStatus
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.settings.ui.DnsPrivacySection
import com.example.feature.settings.viewmodel.DohTestState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GeckoProxyConfiguratorTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveConfig_enablesManualLoopbackProxyOnlyForActiveDohAndDpi() {
        val active = GeckoProxyConfigurator.resolveConfig(
            mode = SiteUnblockMode.DOH_AND_DPI,
            isTunnelActive = true,
            localPort = 41234
        )
        assertTrue(active.enabled)
        assertEquals(GeckoProxyConfigurator.PROXY_CONFIG_MANUAL, active.proxyType)
        assertEquals("127.0.0.1", active.host)
        assertEquals(41234, active.port)
        assertFalse(active.shareProxySettings)
        listOf("localhost", "127.0.0.1", "::1", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", ".local")
            .forEach { bypassToken ->
                assertTrue(
                    "Expected no_proxies_on to exclude $bypassToken",
                    active.noProxiesOn.contains(bypassToken)
                )
            }

        val dohOnly = GeckoProxyConfigurator.resolveConfig(
            mode = SiteUnblockMode.DOH_ONLY,
            isTunnelActive = true,
            localPort = 41234
        )
        assertFalse(dohOnly.enabled)
        assertEquals(GeckoProxyConfigurator.PROXY_CONFIG_SYSTEM, dohOnly.proxyType)
        assertEquals("", dohOnly.host)
        assertEquals(0, dohOnly.port)

        val off = GeckoProxyConfigurator.resolveConfig(
            mode = SiteUnblockMode.OFF,
            isTunnelActive = false,
            localPort = -1
        )
        assertFalse(off.enabled)
        assertEquals(GeckoProxyConfigurator.PROXY_CONFIG_SYSTEM, off.proxyType)

        val invalidPort = GeckoProxyConfigurator.resolveConfig(
            mode = SiteUnblockMode.DOH_AND_DPI,
            isTunnelActive = true,
            localPort = 0
        )
        assertFalse(invalidPort.enabled)
        assertEquals(GeckoProxyConfigurator.PROXY_CONFIG_SYSTEM, invalidPort.proxyType)
    }

    @Test
    fun shouldApplyConfig_deduplicatesIdenticalConfigsAndDetectsPortOrModeChange() {
        val first = GeckoProxyConfigurator.resolveConfig(SiteUnblockMode.DOH_AND_DPI, true, 50001)
        val same = GeckoProxyConfigurator.resolveConfig(SiteUnblockMode.DOH_AND_DPI, true, 50001)
        val newPort = GeckoProxyConfigurator.resolveConfig(SiteUnblockMode.DOH_AND_DPI, true, 50002)
        val disabled = GeckoProxyConfigurator.resolveConfig(SiteUnblockMode.OFF, false, -1)

        assertTrue(GeckoProxyConfigurator.shouldApplyConfig(null, first))
        assertFalse(GeckoProxyConfigurator.shouldApplyConfig(first, same))
        assertTrue(GeckoProxyConfigurator.shouldApplyConfig(first, newPort))
        assertTrue(GeckoProxyConfigurator.shouldApplyConfig(first, disabled))
    }

    @Test
    fun siteUnblockManager_notifiesProxyListenersAndRespectsApplyModeIfUnset() {
        val manager = OrbitSiteUnblockManager(OrbitDohDns(DohProvider.CLOUDFLARE))
        val observedConfigs = mutableListOf<GeckoProxyConfigurator.GeckoProxyConfig>()
        val removeListener = manager.addProxyStateListener { status ->
            observedConfigs += GeckoProxyConfigurator.resolveConfig(status)
        }

        try {
            // Explicit OFF first; applyModeIfUnset must NOT override it during startup race.
            manager.applyMode(SiteUnblockMode.OFF)
            manager.applyModeIfUnset(SiteUnblockMode.DOH_AND_DPI)
            assertEquals(SiteUnblockMode.OFF, manager.status.value.mode)
            assertFalse(manager.status.value.isTunnelActive)
            assertFalse(manager.status.value.isGeckoProxyActive)

            // Enable full DoH + Anti-DPI: local proxy starts and resolves enabled Gecko proxy config.
            manager.applyMode(SiteUnblockMode.DOH_AND_DPI)
            val fullStatus = manager.status.value
            assertTrue(fullStatus.isTunnelActive)
            assertTrue(fullStatus.isGeckoProxyActive)
            assertTrue(fullStatus.localPort in 1..65535)
            val enabledConfig = GeckoProxyConfigurator.resolveConfig(fullStatus)
            assertTrue(enabledConfig.enabled)
            assertEquals(fullStatus.localPort, enabledConfig.port)
            assertTrue(observedConfigs.any { it.enabled && it.port == fullStatus.localPort })

            // Switch to DoH Only: GeckoView falls back to native TRR without local proxy hop.
            manager.applyMode(SiteUnblockMode.DOH_ONLY)
            assertTrue(manager.status.value.isTunnelActive)
            assertFalse(manager.status.value.isGeckoProxyActive)
            assertFalse(GeckoProxyConfigurator.resolveConfig(manager.status.value).enabled)

            // Shutdown stops tunnel cleanly and clears GeckoView proxy.
            manager.shutdown()
            assertFalse(manager.status.value.isTunnelActive)
            assertFalse(manager.status.value.isGeckoProxyActive)
            assertEquals(-1, manager.status.value.localPort)
            assertFalse(GeckoProxyConfigurator.resolveConfig(manager.status.value).enabled)
        } finally {
            removeListener()
            manager.shutdown()
        }
    }

    @Test
    fun dnsPrivacySection_displaysLiveGeckoProxyEndpointWhenActive() {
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
                            localPort = 43210,
                            bypassedRequestsCount = 5L,
                            lastBypassedHost = "blocked.test",
                            isGeckoProxyActive = true
                        )
                    )
                }
            }
        }

        composeRule.onNodeWithText("GeckoView 127.0.0.1:43210 · 5 tunneled · blocked.test")
            .assertIsDisplayed()
    }
}
