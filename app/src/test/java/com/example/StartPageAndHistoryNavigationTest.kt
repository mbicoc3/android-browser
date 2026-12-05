package com.example

import android.app.KeyguardManager
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.UrlUtils
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StartPageAndHistoryNavigationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun startPage_switchingAll4Collections_keepsSearchBarAndPagerHeightUniform() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("start_page_search_input").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("speed_dial_collection_dot_3").fetchSemanticsNodes().isNotEmpty()
        }

        val initialSearchBounds = composeRule.onNodeWithTag("start_page_search_input").fetchSemanticsNode().boundsInRoot
        val initialPagerBounds = composeRule.onNodeWithTag("speed_dial_collections_pager").fetchSemanticsNode().boundsInRoot
        val initialSearchTop = initialSearchBounds.top
        val initialPagerHeight = initialPagerBounds.height

        for (dotIdx in listOf(1, 2, 3, 0)) {
            composeRule.onNodeWithTag("speed_dial_collection_dot_$dotIdx").performClick()
            composeRule.waitForIdle()

            val searchBounds = composeRule.onNodeWithTag("start_page_search_input").fetchSemanticsNode().boundsInRoot
            val pagerBounds = composeRule.onNodeWithTag("speed_dial_collections_pager").fetchSemanticsNode().boundsInRoot
            val currentSearchTop = searchBounds.top
            val currentPagerHeight = pagerBounds.height

            assertTrue(
                "Search bar jumped on collection $dotIdx: expected ~$initialSearchTop, was $currentSearchTop",
                abs(initialSearchTop - currentSearchTop) <= 1f
            )
            assertTrue(
                "Pager height changed on collection $dotIdx: expected ~$initialPagerHeight, was $currentPagerHeight",
                abs(initialPagerHeight - currentPagerHeight) <= 1f
            )
        }
    }

    @Test
    fun browserViewModel_homeGestureAndBackForward_preservesSessionAndHistory() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("start_page_search_input").fetchSemanticsNodes().isNotEmpty()
        }

        val vm = androidx.lifecycle.ViewModelProvider(composeRule.activity)[BrowserViewModel::class.java]
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.uiState.value.activeTab != null
        }
        val activeId = requireNotNull(vm.uiState.value.activeTab?.id)

        // 1. Navigate to webpage and finish loading
        vm.loadUrlInActiveTab("https://example.com")
        vm.onPageFinished(
            tabId = activeId,
            url = "https://example.com",
            title = "Example Domain",
            canGoBack = false,
            canGoForward = false
        )
        composeRule.waitForIdle()

        // 2. Trigger Home gesture (+ hold / swipe)
        vm.goHome()
        composeRule.waitForIdle()
        val atHomeFromGesture = requireNotNull(vm.uiState.value.activeTab)
        assertTrue(UrlUtils.isStartPage(atHomeFromGesture.url))
        assertTrue("Back button must remain active after Home gesture", atHomeFromGesture.canGoBack)
        assertEquals("https://example.com", atHomeFromGesture.backToWebUrl)

        // 3. Press Back (<) from Start Page -> restores webpage with Forward to Start Page
        assertTrue(vm.goBack())
        composeRule.waitForIdle()
        val restoredTab = requireNotNull(vm.uiState.value.activeTab)
        assertEquals("https://example.com", restoredTab.url)
        assertTrue(restoredTab.forwardToStartPage)
        assertFalse("Back on restored single-page site must still navigate to Start Page", restoredTab.canGoBack)

        // 4. Press Forward (>) -> returns to Start Page
        vm.goForward()
        composeRule.waitForIdle()
        val backAtStart = requireNotNull(vm.uiState.value.activeTab)
        assertTrue(UrlUtils.isStartPage(backAtStart.url))
        assertEquals("https://example.com", backAtStart.backToWebUrl)

        // 5. Restore page then press Back (<) as user without Home -> goes to Start Page with Forward to page
        assertTrue(vm.goBack())
        assertTrue(vm.goBack())
        composeRule.waitForIdle()
        val startWithForward = requireNotNull(vm.uiState.value.activeTab)
        assertTrue(UrlUtils.isStartPage(startWithForward.url))
        assertEquals("https://example.com", startWithForward.forwardToWebUrl)
        assertTrue(startWithForward.canGoForward)

        // 6. Press Forward (>) from Start Page -> restores webpage
        vm.goForward()
        composeRule.waitForIdle()
        val forwardRestored = requireNotNull(vm.uiState.value.activeTab)
        assertEquals("https://example.com", forwardRestored.url)

        // Reset back to Start Page for test isolation
        vm.closeAllTabs()
        composeRule.waitForIdle()
    }

    @Test
    fun biometricHelper_detectsPhoneLockDeviceSecurity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = VaultBiometricKeystoreHelper()
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val shadowKeyguard = Shadows.shadowOf(keyguard)

        shadowKeyguard.setIsDeviceSecure(false)
        assertFalse(helper.isDeviceSecure(context))

        shadowKeyguard.setIsDeviceSecure(true)
        assertTrue(helper.isDeviceSecure(context))
        assertTrue(helper.isDeviceLockOrBiometricAvailable(context))
    }

    @Test
    fun browserViewModel_spaNavigation_andBackFallback_workReliably() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("start_page_search_input").fetchSemanticsNodes().isNotEmpty()
        }

        val vm = androidx.lifecycle.ViewModelProvider(composeRule.activity)[BrowserViewModel::class.java]
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.uiState.value.activeTab != null
        }

        try {
            vm.openUrlInNewTab("https://example.com/app")
            composeRule.waitForIdle()
            val createdTab = requireNotNull(vm.uiState.value.activeTab)
            assertEquals("https://example.com/app", createdTab.url)

            // SPA history transition (pushState / doUpdateVisitedHistory)
            vm.onUrlHistoryUpdated(
                tabId = createdTab.id,
                url = "https://example.com/app/dashboard",
                canGoBack = true,
                canGoForward = false,
                isReload = false,
                pageTitle = "Dashboard"
            )
            composeRule.waitForIdle()
            val afterSpa = requireNotNull(vm.uiState.value.tabs.firstOrNull { it.id == createdTab.id })
            assertEquals("https://example.com/app/dashboard", afterSpa.url)
            assertEquals("Dashboard", afterSpa.title)
            assertEquals("https://example.com/app/dashboard", vm.uiState.value.omniboxText)

            // When WebView reports canGoBack=false on GoBack command, ViewModel returns tab to Start Page
            vm.handleWebViewCannotGoBack(createdTab.id)
            composeRule.waitForIdle()
            val atStart = requireNotNull(vm.uiState.value.tabs.firstOrNull { it.id == createdTab.id })
            assertTrue(UrlUtils.isStartPage(atStart.url))
            assertEquals("https://example.com/app/dashboard", atStart.forwardToWebUrl)
        } finally {
            vm.closeAllTabs()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun browserViewModel_speedDialAddEditDelete_andOmniboxDraftPreservation_workCorrectly() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("start_page_search_input").fetchSemanticsNodes().isNotEmpty()
        }

        val vm = androidx.lifecycle.ViewModelProvider(composeRule.activity)[BrowserViewModel::class.java]
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.uiState.value.activeTab != null && vm.uiState.value.speedDialItems.isNotEmpty()
        }

        try {
            // Invalid shortcut URL must not be added as search engine URL
            val countBeforeInvalid = vm.uiState.value.speedDialItems.size
            vm.addSpeedDialShortcut("Bad", "plain search text", collectionIndex = 1)
            composeRule.waitForIdle()
            assertEquals(countBeforeInvalid, vm.uiState.value.speedDialItems.size)

            // Add valid shortcut
            vm.addSpeedDialShortcut("Kotlin", "kotlinlang.org", collectionIndex = 1)
            composeRule.waitUntil(timeoutMillis = 5_000) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                vm.uiState.value.speedDialItems.any { it.url == "https://kotlinlang.org" }
            }
            val added = vm.uiState.value.speedDialItems.first { it.url == "https://kotlinlang.org" }
            assertEquals("Kotlin", added.title)
            assertEquals(1, added.collectionIndex)

            // Edit shortcut title, URL, and collection
            vm.editSpeedDialShortcut(added.id, "Compose Docs", "developer.android.com/compose", collectionIndex = 2)
            composeRule.waitUntil(timeoutMillis = 5_000) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                vm.uiState.value.speedDialItems.any {
                    it.id == added.id && it.title == "Compose Docs" && it.url == "https://developer.android.com/compose"
                }
            }
            val edited = vm.uiState.value.speedDialItems.first { it.id == added.id }
            assertEquals(2, edited.collectionIndex)

            // Delete shortcut
            vm.deleteSpeedDialShortcut(added.id)
            composeRule.waitUntil(timeoutMillis = 5_000) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                vm.uiState.value.speedDialItems.none { it.id == added.id }
            }

            // Omnibox draft on Start Page stays intact across repeated focus transitions
            vm.onOmniboxFocusChanged(true)
            vm.onOmniboxTextChanged("compose")
            vm.onOmniboxFocusChanged(true)
            assertEquals("compose", vm.uiState.value.omniboxText)
            vm.onOmniboxFocusChanged(false)
            assertEquals("compose", vm.uiState.value.omniboxText)
        } finally {
            vm.onOmniboxTextChanged("")
            vm.closeAllTabs()
            composeRule.waitForIdle()
        }
    }
}
