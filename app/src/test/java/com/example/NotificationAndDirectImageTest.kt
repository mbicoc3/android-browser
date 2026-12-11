package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import com.example.core.common.SearchEngine
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.notifications.NotificationPermissionSnapshot
import com.example.core.notifications.OrbitNotificationManager
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.ui.BrowserOmniboxBar
import com.example.feature.browser.ui.DirectImageDetailCard
import com.example.feature.browser.ui.OmniboxMultiPurposeCallbacks
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.core.webengine.OrbitCompanionBridge
import com.example.feature.downloads.ui.DownloadSettingsSheet
import com.example.feature.settings.ui.NotificationSettingsSection
import com.example.feature.settings.viewmodel.SettingsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NotificationAndDirectImageTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun companionBridge_parsesDirectImageMessage_andDirectImageInfoFormatsSizes() {
        val payload = JSONObject().apply {
            put("isImage", true)
            put("width", 1280)
            put("height", 720)
            put("mimeType", "image/webp")
            put("src", "https://cdn.example.com/photo.webp")
            put("sizeBytes", 245_760L)
        }
        val parsed = OrbitCompanionBridge.parseDirectImageMessage(payload)
        assertNotNull(parsed)
        assertEquals(245_760L, parsed?.fileSizeBytes)
        assertEquals("240.0 KB", parsed?.fileSizeLabel)
        assertEquals("1280×720 · 240.0 KB", parsed?.compactBadgeLabel)

        val nonImage = OrbitCompanionBridge.parseDirectImageMessage(
            JSONObject().apply {
                put("isImage", false)
                put("src", "https://example.com")
            }
        )
        assertNull(nonImage)
    }

    @Test
    fun omniboxAndDirectImageCard_displayDimensionsAndFileSizeTogether() {
        val info = DirectImageInfo(
            url = "https://images.example.com/wallpaper.png",
            width = 1920,
            height = 1080,
            mimeType = "image/png",
            fileSizeBytes = 430_080L
        )
        val tab = BrowserTabModel(
            id = "tab-img",
            title = "wallpaper.png",
            url = info.url,
            directImage = info
        )

        composeRule.setContent {
            val focusRequester = remember { FocusRequester() }
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserOmniboxBar(
                    activeTab = tab,
                    omniboxText = info.url,
                    isOmniboxFocused = false,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = SearchEngine.DUCKDUCKGO,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    focusRequester = focusRequester,
                    onTextChange = {},
                    onFocusChange = {},
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onReloadOrStop = {},
                    onSwitchTab = {},
                    onInspectSiteData = {},
                    onDirectImageDownload = {},
                    multiPurposeCallbacks = OmniboxMultiPurposeCallbacks(
                        onPasteAndGo = {},
                        onCopyCurrentUrl = {},
                        onDownloadCurrentUrl = {},
                        onShareCurrentUrl = {},
                        onInspectSiteData = {},
                        onFindInPage = {},
                        onToggleDesktopMode = {},
                        onPinToHome = {},
                        onOpenInPrivateTab = {},
                        onSearchWithEngine = { _, _ -> },
                        onLocalMatchClick = {},
                        onSuggestionClick = {},
                        onFillOmniboxText = {},
                        onCopyText = {},
                        onExecuteSlashCommand = {}
                    ),
                    pageMenuCallbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {}
                    )
                )
            }
        }

        composeRule.onNodeWithTag("omnibox_image_dimension_badge")
            .assertIsDisplayed()
            .assertTextContains("1920×1080 · 420.0 KB")
    }

    @Test
    fun directImageDetailCard_showsDimensionsAndByteSizeHeadline() {
        val info = DirectImageInfo(
            url = "https://images.example.com/photo.jpg",
            width = 3840,
            height = 2160,
            mimeType = "image/jpeg",
            fileSizeBytes = 2_621_440L
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                DirectImageDetailCard(
                    info = info,
                    onCollect = {},
                    onDownload = {},
                    onCopyUrl = {}
                )
            }
        }

        composeRule.onNodeWithText("3840 × 2160 px · 2.5 MB").assertIsDisplayed()
    }

    @Test
    fun notificationSettingsSection_andViewModel_updateNotificationPreferences() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OrbitNotificationManager.ensureChannels(context)
        val dataStore = BrowserPreferencesDataStore(context)
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SettingsViewModel(context, dataStore, WorkManager.getInstance(context)) as T
            }
        )[SettingsViewModel::class.java]

        try {
            viewModel.setNotificationsEnabled(true)
            viewModel.setDownloadNotificationsEnabled(false)
            viewModel.setPrivateDownloadNotificationsEnabled(true)

            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val prefs = dataStore.preferencesFlow.first()
                if (prefs.notificationsEnabled &&
                    !prefs.downloadNotificationsEnabled &&
                    prefs.privateDownloadNotificationsEnabled
                ) {
                    break
                }
                kotlinx.coroutines.delay(25)
            }
            val persisted = dataStore.preferencesFlow.first()
            assertTrue(persisted.notificationsEnabled)
            assertFalse(persisted.downloadNotificationsEnabled)
            assertTrue(persisted.privateDownloadNotificationsEnabled)
        } finally {
            store.clear()
        }

        var toggledMaster = true
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationSettingsSection(
                        preferences = BrowserPreferences(
                            notificationsEnabled = true,
                            downloadNotificationsEnabled = true,
                            privateDownloadNotificationsEnabled = false
                        ),
                        permissionSnapshot = NotificationPermissionSnapshot(
                            runtimePermissionRequired = true,
                            runtimePermissionGranted = true,
                            systemNotificationsEnabled = true
                        ),
                        onRefreshPermissionStatus = {},
                        onNotificationsEnabledChange = { toggledMaster = it },
                        onDownloadNotificationsEnabledChange = {},
                        onPrivateDownloadNotificationsEnabledChange = {},
                        onOpenSystemSettings = {},
                        onSendTestNotification = {},
                        onPermissionResult = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("settings_notifications_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Allowed").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_notifications_test_button").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_notifications_enabled").performScrollTo().performClick()
        assertFalse(toggledMaster)
    }

    @Test
    fun downloadSettingsSheet_togglesDownloadNotificationsWhenProvided() {
        var downloadAlertsEnabled = true

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                DownloadSettingsSheet(
                    preferences = BrowserPreferences(
                        notificationsEnabled = true,
                        downloadNotificationsEnabled = true
                    ),
                    onFolderPicked = {},
                    onResetFolder = {},
                    onConfirmBeforeDownloadChanged = {},
                    onChunkCountChanged = {},
                    onWifiOnlyChanged = {},
                    onDownloadNotificationsChanged = { downloadAlertsEnabled = it },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("settings_download_notifications_switch")
            .performScrollTo()
            .performClick()
        assertFalse(downloadAlertsEnabled)
    }
}
