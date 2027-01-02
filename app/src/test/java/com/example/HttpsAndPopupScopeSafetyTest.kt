package com.example

import com.example.core.webengine.HttpsFirstPolicy
import com.example.core.webengine.HttpsFirstSessionTracker
import com.example.feature.extensions.engine.ExtensionIconStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpsAndPopupScopeSafetyTest {

    @Test
    fun httpsFirstPolicy_handlesNullBlankAndUpgradeFallbackWithoutCrashing() {
        val tracker = HttpsFirstSessionTracker()
        assertNull(HttpsFirstPolicy.resolveNavigationUpgrade("tab-1", null, httpsFirstEnabled = true, isRedirect = false, tracker = tracker))
        assertNull(HttpsFirstPolicy.resolveNavigationUpgrade("tab-1", "   ", httpsFirstEnabled = true, isRedirect = false, tracker = tracker))
        assertNull(HttpsFirstPolicy.resolveNavigationUpgrade("tab-1", "http://example.com", httpsFirstEnabled = false, isRedirect = false, tracker = tracker))

        val upgraded = HttpsFirstPolicy.resolveNavigationUpgrade(
            tabId = "tab-1",
            rawUrl = "  http://example.com/login  ",
            httpsFirstEnabled = true,
            isRedirect = false,
            tracker = tracker
        )
        assertEquals("https://example.com/login", upgraded)

        val fallback = HttpsFirstPolicy.resolveNavigationUpgrade(
            tabId = "tab-1",
            rawUrl = "http://example.com/login",
            httpsFirstEnabled = true,
            isRedirect = true,
            tracker = tracker
        )
        assertNull(fallback)
        assertEquals("http://example.com/login", tracker.failedUpgradeOffers.value["tab-1"]?.httpFallbackUrl)
    }

    @Test
    fun extensionIconStore_linksToParentScopeAndCancelsCleanlyOnClose() {
        val parentScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val linkedStore = ExtensionIconStore(parentScope = parentScope)
        assertTrue(linkedStore.isScopeActive)
        parentScope.cancel()
        assertFalse(linkedStore.isScopeActive)

        val standaloneStore = ExtensionIconStore()
        assertTrue(standaloneStore.isScopeActive)
        standaloneStore.close()
        assertFalse(standaloneStore.isScopeActive)
    }
}
