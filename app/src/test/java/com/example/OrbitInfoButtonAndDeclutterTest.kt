package com.example

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.RamSaverLevel
import com.example.core.datastore.ShieldUpdateInterval
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.webview.PoolMemoryStats
import com.example.feature.settings.ui.MemorySaverSettingsSection
import com.example.feature.shield.model.ShieldEngineStats
import com.example.feature.shield.ui.ShieldAutoUpdateSection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OrbitInfoButtonAndDeclutterTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settingSwitchRow_hidesInfoTextUntilInfoButtonTapped_andDismissesOnOk() {
        val description = "Always upgrade plain HTTP pages to HTTPS automatically."
        composeRule.setContent {
            OrbitBrowserTheme {
                OrbitSettingSwitchRow(
                    title = "HTTPS-First Mode",
                    icon = Icons.Outlined.Lock,
                    checked = true,
                    onCheckedChange = {},
                    testTag = "test_https_switch",
                    infoText = description,
                    infoTestTag = "test_https_info"
                )
            }
        }

        composeRule.onNodeWithText("HTTPS-First Mode").assertIsDisplayed()
        composeRule.onAllNodesWithText(description).assertCountEquals(0)

        composeRule.onNodeWithTag("test_https_info").assertIsDisplayed().performClick()
        composeRule.onNodeWithText(description).assertIsDisplayed()

        composeRule.onNodeWithTag("orbit_info_dialog_ok").assertIsDisplayed().performClick()
        composeRule.onAllNodesWithText(description).assertCountEquals(0)
    }

    @Test
    fun memorySaverSection_movesSummaryBehindInfoButton_whileKeepingLiveTelemetry() {
        val prefs = BrowserPreferences(
            ramSaverEnabled = true,
            ramSaverLevel = RamSaverLevel.BALANCED
        )
        composeRule.setContent {
            OrbitBrowserTheme {
                MemorySaverSettingsSection(
                    preferences = prefs,
                    memoryStats = PoolMemoryStats(liveWebViewCount = 2, savedStateCount = 3),
                    liveTabsCount = 2,
                    sleepingTabsCount = 3,
                    awakeBackgroundTabsCount = 1,
                    onRamSaverEnabledChange = {},
                    onRamSaverLevelChange = {},
                    onSleepBackgroundTabsNow = {}
                )
            }
        }

        composeRule.onNodeWithTag("settings_memory_detail_text").assertIsDisplayed()
        composeRule.onAllNodesWithText(RamSaverLevel.BALANCED.summary).assertCountEquals(0)

        composeRule.onNodeWithTag("info_memory_aggressiveness").assertIsDisplayed().performClick()
        composeRule.onNodeWithText(RamSaverLevel.BALANCED.summary).assertIsDisplayed()
    }

    @Test
    fun shieldAutoUpdateSection_hidesUnbundledBannerSubtitleUntilInfoTapped() {
        val unbundledInfo = "Built with portable Kotlin filter engine. Optional native Rust binary (liborbit_adblock_rust.so) is not bundled in this APK."
        composeRule.setContent {
            OrbitBrowserTheme {
                ShieldAutoUpdateSection(
                    updateInterval = ShieldUpdateInterval.WEEKLY,
                    syncWifiOnly = true,
                    lastSyncedAt = 0L,
                    useNativeRust = false,
                    stats = ShieldEngineStats(
                        backendLabel = "Portable Kotlin Engine",
                        isNativeRustActive = false,
                        nativeBinaryBundled = false,
                        networkBlockRuleCount = 120,
                        exceptionRuleCount = 4,
                        cosmeticRuleCount = 30
                    ),
                    onUpdateIntervalChange = {},
                    onSyncWifiOnlyChange = {},
                    onUseNativeRustChange = {}
                )
            }
        }

        composeRule.onNodeWithTag("shield_native_rust_status_card").assertIsDisplayed()
        composeRule.onNodeWithTag("info_shield_native_rust_status").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("orbit_info_dialog_ok").assertIsDisplayed().performClick()
        composeRule.onAllNodesWithText(unbundledInfo).assertCountEquals(0)
    }
}
