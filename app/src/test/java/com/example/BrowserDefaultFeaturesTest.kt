package com.example

import androidx.compose.material3.ExperimentalMaterial3Api
import com.example.core.webengine.EngineConfirmActionKind
import com.example.core.webengine.EngineDateTimeMode
import com.example.core.webengine.EngineJsDialogRequest
import com.example.core.webengine.EngineWebPromptRequest
import com.example.core.webengine.GeckoPromptDelegateFactory
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.core.webengine.GeckoWebPrintHelper
import com.example.feature.browser.ui.buildSelectableDates
import com.example.feature.browser.ui.cancelJsDialogRequest
import com.example.feature.browser.ui.cancelWebPromptRequest
import com.example.feature.browser.ui.clampDateMillis
import com.example.feature.browser.ui.normalizeHexColorOrNull
import com.example.feature.browser.ui.normalizeMonthInput
import com.example.feature.browser.ui.normalizeWeekInput
import com.example.feature.browser.ui.parseOptionalDateMillis
import com.example.feature.browser.webview.MobileNavigationAction
import com.example.feature.browser.webview.MobileWebCompatHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BrowserDefaultFeaturesTest {

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun dateTimeAndColorHelpers_validateNormalizeAndClamp() {
        val minMillis = parseOptionalDateMillis("2025-01-10")
        val maxMillis = parseOptionalDateMillis("2025-01-20T23:59")
        val before = parseOptionalDateMillis("2025-01-05")!!
        val inside = parseOptionalDateMillis("2025-01-15")!!
        val after = parseOptionalDateMillis("2025-01-25")!!

        assertNotNull(minMillis)
        assertNotNull(maxMillis)
        assertNull(parseOptionalDateMillis("not-a-date"))
        assertNull(parseOptionalDateMillis(""))

        assertEquals(minMillis, clampDateMillis(before, minMillis, maxMillis))
        assertEquals(inside, clampDateMillis(inside, minMillis, maxMillis))
        assertEquals(maxMillis, clampDateMillis(after, minMillis, maxMillis))

        val selectable = buildSelectableDates(minMillis, maxMillis)
        assertFalse(selectable.isSelectableDate(before))
        assertTrue(selectable.isSelectableDate(inside))
        assertFalse(selectable.isSelectableDate(after))
        assertFalse(selectable.isSelectableYear(2024))
        assertTrue(selectable.isSelectableYear(2025))
        assertFalse(selectable.isSelectableYear(2026))

        assertEquals("2025-03", normalizeMonthInput("2025-3"))
        assertEquals("2025-12", normalizeMonthInput(" 2025-12 "))
        assertNull(normalizeMonthInput("2025-13"))
        assertNull(normalizeMonthInput("2025-00"))
        assertNull(normalizeMonthInput("abc"))

        assertEquals("2025-W04", normalizeWeekInput("2025-w4"))
        assertEquals("2025-W53", normalizeWeekInput("2025-W53"))
        assertNull(normalizeWeekInput("2025-W54"))
        assertNull(normalizeWeekInput("2025-W00"))
        assertNull(normalizeWeekInput("2025-04"))

        assertEquals("#AABBCC", normalizeHexColorOrNull("#abc"))
        assertEquals("#00FF88", normalizeHexColorOrNull("0f8"))
        assertEquals("#2563EB", normalizeHexColorOrNull("#2563eb"))
        assertNull(normalizeHexColorOrNull("#12"))
        assertNull(normalizeHexColorOrNull("#zzzzzz"))
    }

    @Test
    fun webShareAndPrintHelpers_sanitizeInputs() {
        assertEquals(
            "Check this out\nhttps://example.com/post",
            GeckoPromptDelegateFactory.buildWebShareText(
                title = "Post",
                text = "Check this out",
                uri = "https://example.com/post"
            )
        )
        assertEquals(
            "Read https://example.com/post",
            GeckoPromptDelegateFactory.buildWebShareText(
                title = "Post",
                text = "Read https://example.com/post",
                uri = "https://example.com/post"
            )
        )
        assertEquals(
            "https://example.com",
            GeckoPromptDelegateFactory.buildWebShareText(title = "Title", text = null, uri = "https://example.com")
        )
        assertEquals(
            "Only title",
            GeckoPromptDelegateFactory.buildWebShareText(title = "Only title", text = "", uri = "")
        )

        assertEquals("Orbit Page", GeckoWebPrintHelper.sanitizeJobName(null))
        assertEquals("Orbit Page", GeckoWebPrintHelper.sanitizeJobName("   \n\t  "))
        assertEquals("My Report PDF", GeckoWebPrintHelper.sanitizeJobName("My\nReport\tPDF"))
        assertEquals(80, GeckoWebPrintHelper.sanitizeJobName("A".repeat(120)).length)
    }

    @Test
    fun confirmActionKindsAndCancellationHelpers_invokeCallbacks() {
        val kinds = EngineConfirmActionKind.entries.toSet()
        assertTrue(EngineConfirmActionKind.REPOST in kinds)
        assertTrue(EngineConfirmActionKind.BEFORE_UNLOAD in kinds)
        assertTrue(EngineConfirmActionKind.POPUP in kinds)
        assertTrue(EngineConfirmActionKind.FOLDER_UPLOAD in kinds)
        assertTrue(EngineConfirmActionKind.SLOW_SCRIPT in kinds)
        assertTrue(EngineConfirmActionKind.REDIRECT in kinds)

        var jsCancelled = 0
        cancelJsDialogRequest(
            EngineJsDialogRequest.Alert("t1", "https://example.com", "hi", {}, { jsCancelled++ })
        )
        cancelJsDialogRequest(
            EngineJsDialogRequest.Confirm("t1", "https://example.com", "ok?", {}, { jsCancelled++ })
        )
        cancelJsDialogRequest(
            EngineJsDialogRequest.Prompt("t1", "https://example.com", "name?", "a", {}, { jsCancelled++ })
        )
        assertEquals(3, jsCancelled)

        var webCancelled = 0
        cancelWebPromptRequest(
            EngineWebPromptRequest.Choice("t1", "https://example.com", "Pick", false, emptyList(), {}, { webCancelled++ })
        )
        cancelWebPromptRequest(
            EngineWebPromptRequest.DateTime("t1", "https://example.com", "Date", EngineDateTimeMode.DATE, "", "", "", {}, { webCancelled++ })
        )
        cancelWebPromptRequest(
            EngineWebPromptRequest.Color("t1", "https://example.com", "Color", "#FFFFFF", emptyList(), {}, { webCancelled++ })
        )
        cancelWebPromptRequest(
            EngineWebPromptRequest.Auth("t1", "https://example.com", "", "", false, false, false, { _, _ -> }, { webCancelled++ })
        )
        cancelWebPromptRequest(
            EngineWebPromptRequest.ConfirmAction("t1", "https://example.com", EngineConfirmActionKind.REDIRECT, "https://other.example", {}, { webCancelled++ })
        )
        assertEquals(5, webCancelled)
    }

    @Test
    fun javascriptScheme_staysInBrowserNeverExternalIntent() {
        val action = MobileWebCompatHelper.resolveNavigationAction(
            rawUrl = "javascript:void(0)",
            currentDocHost = "accounts.google.com",
            isRedirect = false,
            keepInBrowser = true
        )
        assertEquals(MobileNavigationAction.LoadInWebView, action)
    }

    @Test
    fun ssoStorageAccess_allowsThirdPartyGoogleIdentityOnNonGoogleSites() {
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://accounts.google.com/gsi/transform"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://ssl.gstatic.com/images/branding/product/1x/gsa_512dp.png"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://lh3.googleusercontent.com/a/avatar"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://static.xx.fbcdn.net/rsrc.php"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://www.fbsbx.com/platform/page_proxy"))

        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = "https://www.pinterest.com/",
                thirdPartyOrigin = "https://accounts.google.com"
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = "https://www.pinterest.com/",
                thirdPartyOrigin = "https://www.facebook.com"
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = "https://www.pinterest.com/",
                thirdPartyOrigin = "https://tracker.example.com"
            )
        )
    }
}
