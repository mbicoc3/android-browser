package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.extensions.model.ExtensionPermissionPromptUi
import com.example.feature.extensions.ui.ExtensionPermissionDialog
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
class ExtensionPromptPrivateTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun installPrompt_showsPrivateToggle_andReportsToggledValueOnAllow() {
        var allowResult: Boolean? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionPermissionDialog(
                    prompt = ExtensionPermissionPromptUi(
                        requestId = "req-install-1",
                        extensionId = "adguard@adguard.com",
                        name = "AdGuard AdBlocker",
                        version = "5.6.2.9",
                        permissions = listOf("tabs", "webRequest"),
                        origins = listOf("<all_urls>"),
                        isInstallPrompt = true
                    ),
                    onAllow = {},
                    onDeny = {},
                    onAllowWithPrivateOption = { allowResult = it }
                )
            }
        }

        composeRule.onNodeWithTag("extension_prompt_private_switch")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("extension_prompt_allow").performClick()
        composeRule.waitForIdle()

        assertTrue(allowResult == true)
    }

    @Test
    fun installPrompt_defaultsPrivateAccessToFalse() {
        var allowResult: Boolean? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionPermissionDialog(
                    prompt = ExtensionPermissionPromptUi(
                        requestId = "req-install-2",
                        extensionId = "1vpn@1vpn.org",
                        name = "1VPN",
                        version = "4.2.5",
                        permissions = listOf("proxy"),
                        origins = listOf("<all_urls>"),
                        isInstallPrompt = true
                    ),
                    onAllow = {},
                    onDeny = {},
                    onAllowWithPrivateOption = { allowResult = it }
                )
            }
        }

        composeRule.onNodeWithTag("extension_prompt_allow").performClick()
        composeRule.waitForIdle()

        assertFalse(allowResult == true)
        assertEquals(false, allowResult)
    }

    @Test
    fun nonInstallPrompt_hidesPrivateToggle() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionPermissionDialog(
                    prompt = ExtensionPermissionPromptUi(
                        requestId = "req-perm-1",
                        extensionId = "adguard@adguard.com",
                        name = "AdGuard AdBlocker",
                        version = "5.6.2.9",
                        permissions = listOf("clipboardWrite"),
                        origins = emptyList(),
                        isInstallPrompt = false
                    ),
                    onAllow = {},
                    onDeny = {},
                    onAllowWithPrivateOption = {}
                )
            }
        }

        assertEquals(
            0,
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("extension_prompt_private_switch")
            ).fetchSemanticsNodes().size
        )
    }
}
