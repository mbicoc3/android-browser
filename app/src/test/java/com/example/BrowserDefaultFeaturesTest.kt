package com.example

import androidx.compose.material3.ExperimentalMaterial3Api
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.webengine.EngineConfirmActionKind
import com.example.core.webengine.EngineDateTimeMode
import com.example.core.webengine.EngineJsDialogRequest
import com.example.core.webengine.EngineWebPromptRequest
import com.example.core.webengine.GeckoBlobStagingHelper
import com.example.core.webengine.GeckoPromptDelegateFactory
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.core.webengine.GeckoWebPrintHelper
import com.example.feature.browser.ui.buildSelectableDates
import com.example.feature.browser.ui.cancelJsDialogRequest
import com.example.feature.browser.ui.cancelWebPromptRequest
import com.example.feature.browser.ui.clampDateMillis
import com.example.feature.browser.ui.normalizeAcceptTypesToMimeFilters
import com.example.feature.browser.ui.normalizeHexColorOrNull
import com.example.feature.browser.ui.normalizeMonthInput
import com.example.feature.browser.ui.normalizeWeekInput
import com.example.feature.browser.ui.parseOptionalDateMillis
import com.example.feature.browser.ui.shouldMiniBackNavigateOrClosePopup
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

    @Test
    fun urlUtils_usesHttpForLocalHostsAndLabelsPopupBlankCleanly() {
        assertEquals("http://localhost:3000", UrlUtils.resolveInputToUrl("localhost:3000", SearchEngine.DUCKDUCKGO))
        assertEquals("http://192.168.1.1", UrlUtils.resolveInputToUrl("192.168.1.1", SearchEngine.DUCKDUCKGO))
        assertEquals("http://127.0.0.1:8080/api", UrlUtils.resolveInputToUrl("127.0.0.1:8080/api", SearchEngine.DUCKDUCKGO))
        assertEquals("http://10.0.0.1", UrlUtils.resolveInputToUrl("10.0.0.1", SearchEngine.DUCKDUCKGO))
        assertEquals("http://router.local", UrlUtils.resolveInputToUrl("router.local", SearchEngine.DUCKDUCKGO))
        assertEquals("http://[::1]:5173", UrlUtils.resolveInputToUrl("[::1]:5173", SearchEngine.DUCKDUCKGO))
        assertEquals("https://example.com", UrlUtils.resolveInputToUrl("example.com", SearchEngine.DUCKDUCKGO))
        assertEquals("https://1.1.1.1", UrlUtils.resolveInputToUrl("1.1.1.1", SearchEngine.DUCKDUCKGO))
        assertEquals("Popup", UrlUtils.extractHost(UrlUtils.POPUP_BLANK_URL))
    }

    @Test
    fun blobStagingSanitizer_andFileMimeFallbacks_andMiniPopupBack() {
        assertEquals("abc_123-XYZ", GeckoBlobStagingHelper.sanitizeTransferId("../../abc_123-XYZ/.."))
        assertNull(GeckoBlobStagingHelper.sanitizeTransferId("../../../"))
        assertNull(GeckoBlobStagingHelper.sanitizeTransferId(null))

        val mimes = normalizeAcceptTypesToMimeFilters(listOf(".pdf", ".docx", ".mp3", ".mp4", ".zip", ".webm", ".csv"))
        assertTrue("application/pdf" in mimes)
        assertTrue("audio/mpeg" in mimes)
        assertTrue("video/mp4" in mimes)
        assertTrue("application/zip" in mimes)
        assertTrue("text/csv" in mimes || "text/comma-separated-values" in mimes)

        assertTrue(shouldMiniBackNavigateOrClosePopup(hasActivePopup = true, hasWebPage = true, canGoBack = false))
        assertTrue(shouldMiniBackNavigateOrClosePopup(hasActivePopup = true, hasWebPage = false, canGoBack = false))
        assertTrue(shouldMiniBackNavigateOrClosePopup(hasActivePopup = false, hasWebPage = true, canGoBack = true))
        assertFalse(shouldMiniBackNavigateOrClosePopup(hasActivePopup = false, hasWebPage = true, canGoBack = false))
        assertFalse(shouldMiniBackNavigateOrClosePopup(hasActivePopup = false, hasWebPage = false, canGoBack = false))
    }
}
