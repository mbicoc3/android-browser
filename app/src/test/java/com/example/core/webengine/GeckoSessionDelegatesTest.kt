package com.example.core.webengine

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.AllowOrDeny
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GeckoSessionDelegatesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun isXpiExtensionResponse_detectsXpiMimeAndUrl() {
        assertTrue(GeckoSessionDelegates.isXpiExtensionResponse("https://addons.mozilla.org/firefox/downloads/file/4321/ublock_origin-1.58.0.xpi", null))
        assertTrue(GeckoSessionDelegates.isXpiExtensionResponse("https://addons.mozilla.org/dl?id=1", "application/x-xpinstall"))
        assertTrue(GeckoSessionDelegates.isXpiExtensionResponse("https://example.org/ext.xpi?token=abc", "application/octet-stream"))
        assertTrue(
            GeckoSessionDelegates.isXpiExtensionResponse(
                url = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/addon-607454-latest",
                mimeType = "application/octet-stream",
                contentDisposition = "attachment; filename=\"ublock_origin-1.61.2.xpi\""
            )
        )
        assertTrue(
            GeckoSessionDelegates.isXpiExtensionResponse(
                url = "https://github.com/org/repo/releases/download/v1/release",
                mimeType = "application/zip",
                contentDisposition = "attachment; filename=\"darkreader.xpi\""
            )
        )
        assertFalse(GeckoSessionDelegates.isXpiExtensionResponse("https://example.org/archive.zip", "application/zip"))
        assertFalse(
            GeckoSessionDelegates.isXpiExtensionResponse(
                url = "https://example.org/download?id=9",
                mimeType = "application/zip",
                contentDisposition = "attachment; filename=\"source.zip\""
            )
        )
    }

    @Test
    fun parseExternalIntent_sanitizesDangerousIntentFields() {
        val rawIntent = "intent://example.com/item#Intent;scheme=https;component=com.evil/.Hidden;S.browser_fallback_url=https://example.com/item;end"
        val sanitized = GeckoSessionDelegates.parseExternalIntent(rawIntent)
        assertNotNull(sanitized)
        assertNull(sanitized!!.component)
        assertNull(sanitized.selector)
        assertNull(sanitized.clipData)
        assertTrue(sanitized.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertTrue((sanitized.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertEquals(0, sanitized.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun handleNavigationRequest_allowsMozExtensionAndOfflineArchivesAndBlocksArbitraryFiles() {
        assertEquals(
            AllowOrDeny.ALLOW,
            GeckoSessionDelegates.handleNavigationRequest(
                context = context,
                rawUrl = "moz-extension://1234-5678/popup.html",
                currentDocHost = "example.com",
                isRedirect = false,
                keepInBrowser = true,
                onLoadFallback = {}
            )
        )
        assertEquals(
            AllowOrDeny.ALLOW,
            GeckoSessionDelegates.handleNavigationRequest(
                context = context,
                rawUrl = "file:///storage/emulated/0/Documents/orbit_offline_pages/test.pdf",
                currentDocHost = null,
                isRedirect = false,
                keepInBrowser = true,
                onLoadFallback = {}
            )
        )
        assertEquals(
            AllowOrDeny.DENY,
            GeckoSessionDelegates.handleNavigationRequest(
                context = context,
                rawUrl = "file:///etc/passwd",
                currentDocHost = null,
                isRedirect = false,
                keepInBrowser = true,
                onLoadFallback = {}
            )
        )
    }

    @Test
    fun extractHeaderCaseInsensitive_resolvesMixedCaseKeys() {
        val headers = mapOf("content-type" to "application/x-xpinstall", "Content-Length" to "1024")
        assertEquals("application/x-xpinstall", GeckoSessionDelegates.extractHeaderCaseInsensitive(headers, "Content-Type"))
        assertEquals("1024", GeckoSessionDelegates.extractHeaderCaseInsensitive(headers, "content-length"))
        assertNull(GeckoSessionDelegates.extractHeaderCaseInsensitive(headers, "Content-Disposition"))
    }

    @Test
    fun externalSchemeAllowlist_permitsSafeSchemesAndBlocksDangerousDirectOrWrappedSchemes() {
        assertTrue(GeckoSessionDelegates.isAllowedExternalScheme("https"))
        assertTrue(GeckoSessionDelegates.isAllowedExternalScheme("MAILTO"))
        assertTrue(GeckoSessionDelegates.isAllowedExternalScheme("tel"))
        assertTrue(GeckoSessionDelegates.isAllowedExternalScheme("geo"))
        assertTrue(GeckoSessionDelegates.isAllowedExternalScheme("market"))
        assertTrue(GeckoSessionDelegates.isAllowedExternalScheme("upi"))

        assertFalse(GeckoSessionDelegates.isAllowedExternalScheme("file"))
        assertFalse(GeckoSessionDelegates.isAllowedExternalScheme("content"))
        assertFalse(GeckoSessionDelegates.isAllowedExternalScheme("javascript"))
        assertFalse(GeckoSessionDelegates.isAllowedExternalScheme("data"))
        assertFalse(GeckoSessionDelegates.isAllowedExternalScheme("android-app"))
        assertFalse(GeckoSessionDelegates.isAllowedExternalScheme(""))
        assertFalse(GeckoSessionDelegates.isAllowedExternalScheme(null))

        assertNull(GeckoSessionDelegates.parseExternalIntent("intent:///etc/passwd#Intent;scheme=file;end"))
        assertNull(GeckoSessionDelegates.parseExternalIntent("intent://secret#Intent;scheme=content;end"))
        assertNull(GeckoSessionDelegates.parseExternalIntent("intent://alert(1)#Intent;scheme=javascript;end"))
        assertNotNull(GeckoSessionDelegates.parseExternalIntent("intent://example.com/item#Intent;scheme=https;end"))

        val app = context as android.app.Application
        var fallbackInvoked = false
        GeckoSessionDelegates.launchExternalUri(app, "file:///etc/passwd") { fallbackInvoked = true }
        GeckoSessionDelegates.launchExternalUri(app, "content://com.example.fileprovider/secret") { fallbackInvoked = true }
        GeckoSessionDelegates.launchExternalUri(app, "javascript:alert(1)") { fallbackInvoked = true }
        GeckoSessionDelegates.launchExternalUri(
            app,
            "intent:///etc/passwd#Intent;scheme=file;S.browser_fallback_url=https://example.com;end"
        ) { fallbackInvoked = true }
        assertFalse(fallbackInvoked)
        assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
    }
}
