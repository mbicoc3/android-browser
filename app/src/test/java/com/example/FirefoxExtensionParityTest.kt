package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.extensions.engine.ExtensionPermissionCatalog
import com.example.feature.extensions.model.ExtensionPermissionPromptUi
import com.example.feature.extensions.model.ExtensionsUiState
import com.example.feature.extensions.model.InstalledExtensionUi
import com.example.feature.extensions.ui.ExtensionPermissionDialog
import com.example.feature.extensions.ui.ExtensionPermissionsSheet
import com.example.feature.extensions.ui.ExtensionsScreenContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebExtension
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FirefoxExtensionParityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun permissionCatalog_describesApiOriginsAndDataCollection() {
        assertEquals("Access browser tabs", ExtensionPermissionCatalog.describePermission("tabs"))
        assertEquals("Block or modify network requests", ExtensionPermissionCatalog.describePermission("webRequestBlocking"))
        assertEquals("Download files and read/modify download history", ExtensionPermissionCatalog.describePermission("downloads"))
        assertEquals("Access your data for all websites", ExtensionPermissionCatalog.describeOrigin("<all_urls>"))
        assertEquals(
            "Access your data for sites in the github.com domain",
            ExtensionPermissionCatalog.describeOrigin("*://*.github.com/*")
        )
        assertEquals(
            "Access your data for example.org",
            ExtensionPermissionCatalog.describeOrigin("https://example.org/*")
        )
        assertTrue(ExtensionPermissionCatalog.isBroadAllUrls("<all_urls>"))
        assertTrue(ExtensionPermissionCatalog.isBroadAllUrls("*://*/*"))
        assertFalse(ExtensionPermissionCatalog.isBroadAllUrls("https://example.org/*"))
        assertEquals(
            "Technical and interaction data",
            ExtensionPermissionCatalog.describeDataCollection("technicalAndInteraction")
        )
        assertTrue(
            ExtensionPermissionCatalog.shouldShowTechnicalDataConsent(listOf("browsingActivity", "technicalAndInteraction"))
        )
        assertFalse(
            ExtensionPermissionCatalog.shouldShowTechnicalDataConsent(listOf("none"))
        )
    }

    @Test
    fun installPrompt_withTechnicalDataConsent_reportsBothToggles() {
        var resolvedPair: Pair<Boolean, Boolean>? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionPermissionDialog(
                    prompt = ExtensionPermissionPromptUi(
                        requestId = "req-tech-1",
                        extensionId = "ext@example.com",
                        name = "Example Helper",
                        version = "1.5.0",
                        permissions = listOf("tabs"),
                        origins = listOf("<all_urls>"),
                        dataCollectionPermissions = listOf("technicalAndInteraction"),
                        isInstallPrompt = true,
                        requestsTechnicalDataConsent = true,
                        isRecommended = true
                    ),
                    onAllow = {},
                    onDeny = {},
                    onAllowWithOptions = { allowPrivate, allowTech ->
                        resolvedPair = allowPrivate to allowTech
                    }
                )
            }
        }

        composeRule.onNodeWithText("Access browser tabs").assertIsDisplayed()
        composeRule.onNodeWithText("Access your data for all websites").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Technical and interaction data").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("extension_prompt_technical_data_switch").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("extension_prompt_allow").performClick()

        assertEquals(false to true, resolvedPair)
    }

    @Test
    fun optionalPrompt_usesOptionalTitleAndAllowAction() {
        var allowed = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionPermissionDialog(
                    prompt = ExtensionPermissionPromptUi(
                        requestId = "req-opt-1",
                        extensionId = "ext@example.com",
                        name = "Dark Reader",
                        version = "4.9",
                        permissions = listOf("clipboardWrite"),
                        origins = emptyList(),
                        isInstallPrompt = false,
                        isOptionalPrompt = true
                    ),
                    onAllow = { allowed = true },
                    onDeny = {}
                )
            }
        }

        composeRule.onNodeWithText("Allow additional permissions?").assertIsDisplayed()
        composeRule.onNodeWithText("Input data to the clipboard").assertIsDisplayed()
        composeRule.onNodeWithTag("extension_prompt_allow").performClick()
        assertTrue(allowed)
    }

    @Test
    fun permissionsSheet_togglesOptionalPermissionsAndTriggersUpdate() {
        var permToggle: Pair<String, Boolean>? = null
        var originToggle: Pair<String, Boolean>? = null
        var dataToggle: Pair<String, Boolean>? = null
        var updateClicked = false

        val ext = InstalledExtensionUi(
            id = "ublock@raymondhill.net",
            name = "uBlock Origin",
            version = "1.62.0",
            enabled = true,
            isRecommended = true,
            signedState = WebExtension.SignedStateFlags.SIGNED,
            incognitoMode = "not_allowed",
            requiredPermissions = listOf("tabs"),
            requiredOrigins = listOf("<all_urls>"),
            optionalPermissions = listOf("downloads"),
            grantedOptionalPermissions = listOf("downloads"),
            optionalOrigins = listOf("https://example.org/*"),
            grantedOptionalOrigins = emptyList(),
            optionalDataCollectionPermissions = listOf("technicalAndInteraction"),
            grantedOptionalDataCollectionPermissions = emptyList()
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionPermissionsSheet(
                    extension = ext,
                    onToggleOptionalPermission = { perm, grant -> permToggle = perm to grant },
                    onToggleOptionalOrigin = { origin, grant -> originToggle = origin to grant },
                    onToggleOptionalDataCollection = { data, grant -> dataToggle = data to grant },
                    onCheckForUpdates = { updateClicked = true },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("extension_permissions_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("extension_opt_perm_downloads").performScrollTo().performClick()
        assertEquals("downloads" to false, permToggle)

        composeRule.onNodeWithTag("extension_opt_origin_https://example.org/*").performScrollTo().performClick()
        assertEquals("https://example.org/*" to true, originToggle)

        composeRule.onNodeWithTag("extension_opt_data_technicalAndInteraction").performScrollTo().performClick()
        assertEquals("technicalAndInteraction" to true, dataToggle)

        composeRule.onNodeWithTag("extension_check_updates_button").performScrollTo().performClick()
        assertTrue(updateClicked)
    }

    @Test
    fun extensionsScreen_disablesPrivateToggleWhenManifestForbids_andOpensPermissionsSheet() {
        val ext = InstalledExtensionUi(
            id = "strict@example.com",
            name = "Strict Add-on",
            version = "2.0",
            enabled = true,
            incognitoMode = "not_allowed",
            requiredPermissions = listOf("storage")
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(extensions = listOf(ext)),
                    onBrowseAmo = {},
                    onPickXpi = {},
                    onRefresh = {},
                    onToggleEnabled = { _, _ -> },
                    onTogglePrivateBrowsing = { _, _ -> },
                    onOpenExtensionAction = {},
                    onUninstall = {},
                    onClearStatusMessage = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("extension_private_toggle_strict@example.com").assertIsNotEnabled()
        composeRule.onNodeWithTag("extension_permissions_strict@example.com").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("extension_permissions_sheet").assertIsDisplayed()
    }
}
