package com.example

import android.os.Handler
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.datastore.AppThemeMode
import com.example.core.navigation.BrowserRoutes
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import com.example.feature.browser.ui.ToolsMenuSheet
import com.example.feature.extensions.engine.ExtensionActionStateHelper
import com.example.feature.extensions.engine.ExtensionPopupNavigationHelper
import com.example.feature.extensions.engine.ExtensionUiMapper
import com.example.feature.extensions.model.ExtensionPermissionPromptUi
import com.example.feature.extensions.model.ExtensionsUiState
import com.example.feature.extensions.model.InstalledExtensionUi
import com.example.feature.extensions.ui.ExtensionPermissionDialog
import com.example.feature.extensions.ui.ExtensionPopupSheetContent
import com.example.feature.extensions.ui.ExtensionsScreenContent
import com.example.feature.settings.ui.SettingsEngineCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExtensionsFeatureTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun browserToolRegistry_exposesExtensionsModule() {
        val extModule = BrowserToolRegistry.getAllModules().firstOrNull { it.id == "extensions" }
        assertNotNull(extModule)
        assertEquals(BrowserRoutes.EXTENSIONS, extModule?.route)
        assertEquals("XPI", extModule?.badgeText)
        assertTrue(BrowserToolRegistry.getQuickSheetTools().take(8).any { it.id == "extensions" })
    }

    @Test
    fun extensionsUiState_filtersActivePopupCapableExtensions() {
        val state = ExtensionsUiState(
            extensions = listOf(
                InstalledExtensionUi(id = "ext-1", name = "uBlock Origin", version = "1.58", enabled = true, hasActionPopup = true),
                InstalledExtensionUi(id = "ext-2", name = "Dark Reader", version = "4.9", enabled = false, hasActionPopup = true),
                InstalledExtensionUi(id = "ext-3", name = "UserScript Helper", version = "1.0", enabled = true, hasActionPopup = false)
            )
        )
        val activePopups = state.activePopupCapableExtensions
        assertEquals(1, activePopups.size)
        assertEquals("ext-1", activePopups.first().id)
    }

    @Test
    fun extensionsScreenContent_showsEmptyState_andTriggersAmoAndXpiActions() {
        var amoClicks = 0
        var xpiClicks = 0

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(extensions = emptyList()),
                    onBrowseAmo = { amoClicks++ },
                    onPickXpi = { xpiClicks++ },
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

        composeRule.onNodeWithTag("extensions_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("extensions_browse_amo_button").performClick()
        composeRule.onNodeWithTag("extensions_install_xpi_button").performClick()

        assertEquals(1, amoClicks)
        assertEquals(1, xpiClicks)
    }

    @Test
    fun extensionsScreenContent_rendersExtensionCards_togglesSwitches_andConfirmsUninstall() {
        var toggledEnable: Pair<String, Boolean>? = null
        var toggledPrivate: Pair<String, Boolean>? = null
        var openedActionId: String? = null
        var uninstalledId: String? = null

        val ublock = InstalledExtensionUi(
            id = "ublock@raymondhill.net",
            name = "uBlock Origin",
            version = "1.58.0",
            description = "Efficient wide-spectrum content blocker.",
            enabled = true,
            allowedInPrivateBrowsing = true,
            hasActionPopup = true
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(extensions = listOf(ublock)),
                    onBrowseAmo = {},
                    onPickXpi = {},
                    onRefresh = {},
                    onToggleEnabled = { id, en -> toggledEnable = id to en },
                    onTogglePrivateBrowsing = { id, allowed -> toggledPrivate = id to allowed },
                    onOpenExtensionAction = { openedActionId = it },
                    onUninstall = { uninstalledId = it },
                    onClearStatusMessage = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("extension_card_ublock@raymondhill.net").assertIsDisplayed()
        composeRule.onNodeWithText("uBlock Origin").assertIsDisplayed()

        composeRule.onNodeWithTag("extension_toggle_ublock@raymondhill.net").performClick()
        assertEquals("ublock@raymondhill.net" to false, toggledEnable)

        composeRule.onNodeWithTag("extension_private_toggle_ublock@raymondhill.net").performClick()
        assertEquals("ublock@raymondhill.net" to false, toggledPrivate)

        composeRule.onNodeWithTag("extension_action_ublock@raymondhill.net").performClick()
        assertEquals("ublock@raymondhill.net", openedActionId)

        composeRule.onNodeWithTag("extension_uninstall_ublock@raymondhill.net").performClick()
        composeRule.onNodeWithTag("extension_confirm_uninstall_button").assertIsDisplayed().performClick()
        assertEquals("ublock@raymondhill.net", uninstalledId)
    }

    @Test
    fun extensionPermissionDialog_displaysPermissionsAndOrigins_andHandlesAllowDeny() {
        var allowed = false
        var denied = false

        val prompt = ExtensionPermissionPromptUi(
            requestId = "req-1",
            extensionId = "addon@example.org",
            name = "Privacy Add-on",
            version = "2.1.0",
            permissions = listOf("storage", "webRequestBlocking"),
            origins = listOf("*://*.example.com/*"),
            isUpdate = false
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionPermissionDialog(
                    prompt = prompt,
                    onAllow = { allowed = true },
                    onDeny = { denied = true }
                )
            }
        }

        composeRule.onNodeWithTag("extension_permission_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Privacy Add-on · v2.1.0").assertIsDisplayed()
        composeRule.onNodeWithText("storage").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("*://*.example.com/*").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("extension_prompt_allow").performClick()
        assertTrue(allowed)

        composeRule.onNodeWithTag("extension_prompt_deny").performClick()
        assertTrue(denied)
    }

    @Test
    fun extensionActionStateHelper_normalizesBadgeText_andResolvesTabActionVisibility() {
        assertNull(ExtensionActionStateHelper.normalizeBadgeText(null))
        assertNull(ExtensionActionStateHelper.normalizeBadgeText("   "))
        assertEquals("14", ExtensionActionStateHelper.normalizeBadgeText(" 14 "))
        assertEquals("12345678", ExtensionActionStateHelper.normalizeBadgeText("1234567890"))

        assertTrue(ExtensionActionStateHelper.resolveHasActionPopup(true, null, null))
        assertTrue(ExtensionActionStateHelper.resolveHasActionPopup(true, true, null))
        assertFalse(ExtensionActionStateHelper.resolveHasActionPopup(true, false, "moz-extension://x/options.html"))
        assertTrue(ExtensionActionStateHelper.resolveHasActionPopup(false, null, "moz-extension://x/options.html"))
        assertFalse(ExtensionActionStateHelper.resolveHasActionPopup(false, null, null))

        val pillWithBadge = InstalledExtensionUi(
            id = "ext-badge",
            name = "uBlock Origin",
            version = "1.58",
            badgeText = "5"
        )
        val pillNoBadge = InstalledExtensionUi(
            id = "ext-plain",
            name = "Dark Reader",
            version = "4.9",
            badgeText = "  "
        )
        assertEquals("uBlock Origin (5)", pillWithBadge.toolbarPillLabel())
        assertEquals("Dark Reader", pillNoBadge.toolbarPillLabel())
    }

    @Test
    fun toolsMenuSheet_rendersActiveExtensionPillsWithBadges_andDispatchesPopupClick() {
        var openedExtId: String? = null
        val extensions = listOf(
            InstalledExtensionUi(
                id = "ublock@raymondhill.net",
                name = "uBlock Origin",
                version = "1.58.0",
                enabled = true,
                hasActionPopup = true,
                badgeText = "12"
            )
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ToolsMenuSheet(
                    isDesktopMode = false,
                    isPageActive = true,
                    blockTrackers = true,
                    cosmeticFilteringEnabled = true,
                    blockedTrackersCount = 4,
                    onToggleBlockTrackers = {},
                    onToggleCosmeticFiltering = {},
                    onReloadActivePage = {},
                    onDismiss = {},
                    onModuleClick = {},
                    activePopupExtensions = extensions,
                    onOpenExtensionPopup = { openedExtId = it }
                )
            }
        }

        composeRule.onNodeWithTag("sheet_extension_popup_ublock@raymondhill.net").assertIsDisplayed()
        composeRule.onNodeWithText("uBlock Origin (12)").assertIsDisplayed()
        composeRule.onNodeWithTag("sheet_extension_popup_ublock@raymondhill.net").performClick()
        assertEquals("ublock@raymondhill.net", openedExtId)
    }

    @Test
    fun extensionsScreenContent_showsInstallProgressIndicator_whenInstalling() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(isInstalling = true),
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

        composeRule.onNodeWithTag("extensions_loading_indicator").assertIsDisplayed()
    }

    @Test
    fun extensionPopupNavigationHelper_routesHttpLinksToBrowserAndKeepsMozExtensionInPopup() {
        val currentTarget = GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT
        val newTarget = GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW

        assertTrue(ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab("https://addons.mozilla.org/android/", currentTarget))
        assertTrue(ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab("http://example.com/help", currentTarget))
        assertTrue(ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab("mailto:support@example.com", newTarget))

        assertFalse(ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab("moz-extension://1234-abcd/popup.html", currentTarget))
        assertFalse(ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab("moz-extension://1234-abcd/dashboard.html", newTarget))
        assertFalse(ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab("about:blank", currentTarget))
        assertFalse(ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab("   ", currentTarget))
    }

    @Test
    fun extensionPopupNavigationHelper_prunesOnlyStaleXpiFiles() {
        val cacheDir = Files.createTempDirectory("orbit_xpi_test").toFile()
        try {
            val xpiDir = File(cacheDir, "xpi_installs").apply { mkdirs() }
            val now = 100_000_000L
            val staleXpi = File(xpiDir, "old.xpi").apply {
                writeText("old")
                setLastModified(now - 2 * 60 * 60 * 1000L)
            }
            val freshXpi = File(xpiDir, "fresh.xpi").apply {
                writeText("fresh")
                setLastModified(now - 60_000L)
            }
            val otherFile = File(xpiDir, "notes.txt").apply {
                writeText("keep")
                setLastModified(now - 5 * 60 * 60 * 1000L)
            }

            ExtensionPopupNavigationHelper.pruneStaleXpiTempFiles(cacheDir, nowMs = now)

            assertFalse(staleXpi.exists())
            assertTrue(freshXpi.exists())
            assertTrue(otherFile.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun extensionPermissionDialog_longPermissionList_keepsActionsClickable() {
        var allowed = false
        val prompt = ExtensionPermissionPromptUi(
            requestId = "req-ublock",
            extensionId = "uBlock0@raymondhill.net",
            name = "uBlock Origin",
            version = "1.61.2",
            permissions = (1..12).map { "permission_$it" },
            origins = (1..6).map { "*://*.domain$it.example/*" }
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionPermissionDialog(
                    prompt = prompt,
                    onAllow = { allowed = true },
                    onDeny = {}
                )
            }
        }

        composeRule.onNodeWithTag("extension_prompt_allow").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("extension_prompt_deny").assertIsDisplayed()
        assertTrue(allowed)
    }

    @Test
    fun toolsMenuSheet_showsExtensionsOnFirstToolsPage_andDispatchesRoute() {
        var clickedModuleId: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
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
                    onModuleClick = { clickedModuleId = it.id }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_quick_extensions_button").assertIsDisplayed().performClick()
        assertEquals("extensions", clickedModuleId)

        clickedModuleId = null
        composeRule.onNodeWithTag("sheet_tool_extensions").assertIsDisplayed().performClick()
        assertEquals("extensions", clickedModuleId)
    }

    @Test
    fun browserPageMoreMenu_andSettingsEngineCard_exposeExtensionsEntryPoints() {
        var openedFromPageMenu = false
        var openedFromSettings = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                SettingsEngineCard(onOpenExtensions = { openedFromSettings = true })
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.org/",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {},
                        onOpenExtensions = { openedFromPageMenu = true }
                    )
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_open_extensions_button").assertIsDisplayed().performClick()
        assertTrue(openedFromSettings)

        composeRule.onNodeWithTag("more_menu_extensions").assertIsDisplayed().performClick()
        assertTrue(openedFromPageMenu)
    }

    @Test
    fun extensionsScreenContent_showsLoadingState_whenInitiallyLoading() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(isLoading = true, extensions = emptyList()),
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

        composeRule.onNodeWithTag("extensions_loading_state").assertIsDisplayed()
        composeRule.onNodeWithTag("extensions_empty_state").assertDoesNotExist()
    }

    @Test
    fun extensionsScreenContent_showsSeparateOptionsAndPopupButtons_whenExtensionHasBoth() {
        var openedPopupId: String? = null
        var openedOptionsId: String? = null

        val ublock = InstalledExtensionUi(
            id = "uBlock0@raymondhill.net",
            name = "uBlock Origin",
            version = "1.61.2",
            enabled = true,
            optionsPageUrl = "moz-extension://ublock-uuid/dashboard.html",
            hasActionPopup = true,
            hasToolbarAction = true
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(extensions = listOf(ublock)),
                    onBrowseAmo = {},
                    onPickXpi = {},
                    onRefresh = {},
                    onToggleEnabled = { _, _ -> },
                    onTogglePrivateBrowsing = { _, _ -> },
                    onOpenExtensionAction = { openedPopupId = it },
                    onOpenExtensionOptions = { openedOptionsId = it },
                    onUninstall = {},
                    onClearStatusMessage = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("extension_options_uBlock0@raymondhill.net").assertIsDisplayed().performClick()
        assertEquals("uBlock0@raymondhill.net", openedOptionsId)

        composeRule.onNodeWithTag("extension_action_uBlock0@raymondhill.net").assertIsDisplayed().performClick()
        assertEquals("uBlock0@raymondhill.net", openedPopupId)
    }

    @Test
    fun extensionsScreenContent_routesOptionsButtonToOnOpenOptions_evenWithoutToolbarAction() {
        var openedPopupId: String? = null
        var openedOptionsId: String? = null

        val vpnNoActionYet = InstalledExtensionUi(
            id = "vpn@example.com",
            name = "Example VPN",
            version = "1.2.0",
            enabled = true,
            optionsPageUrl = "moz-extension://vpn-uuid/options.html",
            hasActionPopup = true,
            hasToolbarAction = false
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ExtensionsScreenContent(
                    uiState = ExtensionsUiState(extensions = listOf(vpnNoActionYet)),
                    onBrowseAmo = {},
                    onPickXpi = {},
                    onRefresh = {},
                    onToggleEnabled = { _, _ -> },
                    onTogglePrivateBrowsing = { _, _ -> },
                    onOpenExtensionAction = { openedPopupId = it },
                    onOpenExtensionOptions = { openedOptionsId = it },
                    onUninstall = {},
                    onClearStatusMessage = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("extension_options_vpn@example.com").assertIsDisplayed().performClick()
        assertEquals("vpn@example.com", openedOptionsId)
        assertNull(openedPopupId)
        composeRule.onNodeWithTag("extension_action_vpn@example.com").assertDoesNotExist()
    }

    @Test
    fun browserPageMoreMenu_listsEnabledExtensions_andDispatchesActionAndOptions() {
        var clickedActionId: String? = null
        var clickedOptionsId: String? = null

        val vpn = InstalledExtensionUi(
            id = "vpn@proton.me",
            name = "Proton VPN",
            version = "1.2.8",
            enabled = true,
            optionsPageUrl = "moz-extension://proton-uuid/options.html",
            hasActionPopup = true,
            hasToolbarAction = true,
            badgeText = "ON"
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.org/",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    enabledExtensions = listOf(vpn),
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {},
                        onOpenExtensionAction = { clickedActionId = it },
                        onOpenExtensionOptions = { clickedOptionsId = it }
                    )
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_menu_extension_vpn@proton.me").assertIsDisplayed()
        composeRule.onNodeWithText("ON").assertIsDisplayed()

        composeRule.onNodeWithTag("more_menu_extension_options_vpn@proton.me").assertIsDisplayed().performClick()
        assertEquals("vpn@proton.me", clickedOptionsId)

        composeRule.onNodeWithTag("more_menu_extension_vpn@proton.me").performClick()
        assertEquals("vpn@proton.me", clickedActionId)
    }

    @Test
    fun extensionPopupSheet_displaysControlsReloadOptionsAndProgress() {
        var reloaded = false
        var openedOptions = false
        var dismissed = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                ExtensionPopupSheetContent(
                    title = "Proton VPN",
                    hasOptionsPage = true,
                    isLoading = true,
                    progress = 45,
                    onDismiss = { dismissed = true },
                    onReload = { reloaded = true },
                    onOpenOptions = { openedOptions = true }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Proton VPN").assertIsDisplayed()
        composeRule.onNodeWithTag("extension_popup_progress").assertIsDisplayed()

        composeRule.onNodeWithTag("extension_popup_options_button").assertIsDisplayed().performClick()
        assertTrue(openedOptions)

        composeRule.onNodeWithTag("extension_popup_reload_button").assertIsDisplayed().performClick()
        assertTrue(reloaded)

        composeRule.onNodeWithTag("extension_popup_close_button").assertIsDisplayed().performClick()
        assertTrue(dismissed)
    }

    @Test
    fun extensionUiMapper_onNewTab_returnsCreatedSessionResultWhenProvided() {
        val mainHandler = Handler(Looper.getMainLooper())
        val expectedSession = GeckoSession()
        val details = object : WebExtension.CreateTabDetails() {}

        val customResult = ExtensionUiMapper.resolveNewTabResult(
            createDetails = details,
            mainHandler = mainHandler,
            onClosePopup = {},
            onOpenTabUrl = {},
            onCreateTab = { GeckoResult.fromValue(expectedSession) }
        )

        assertNotNull(customResult)
        var resolved: GeckoSession? = null
        customResult?.accept { resolved = it }
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(expectedSession, resolved)

        var fallbackUrl: String? = null
        var closedPopup = false
        val fallbackResult = ExtensionUiMapper.resolveNewTabResult(
            createDetails = details,
            mainHandler = mainHandler,
            onClosePopup = { closedPopup = true },
            onOpenTabUrl = { fallbackUrl = it },
            onCreateTab = null
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(fallbackResult)
        assertTrue(closedPopup)
        assertEquals(com.example.core.common.UrlUtils.START_PAGE_URL, fallbackUrl)
    }
}
