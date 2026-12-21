package com.example

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.RamSaverLevel
import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineSessionCallbacks
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.core.webengine.GeckoWebSessionDelegateBinder
import com.example.core.webengine.OrbitSessionPool
import com.example.core.webengine.WebEngineBackend
import com.example.core.webengine.WebEngineSession
import com.example.core.webengine.WebResourceCategory
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.webview.MobileWebCompatHelper
import com.example.feature.shield.engine.BuiltInFilterRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OAuthAndPopupCompatTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun isSsoIdentityOrigin_matchesKnownProvidersAndRejectsLookalikes() {
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://www.facebook.com/v18.0/dialog/oauth"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://m.facebook.com/login.php"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://appleid.apple.com/auth/authorize"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://login.microsoftonline.com/common/oauth2"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://github.com/login/oauth/authorize"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://challenges.cloudflare.com/turnstile"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://www.recaptcha.net/recaptcha/api2"))
        assertTrue(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://subdomain.auth0.com/authorize"))

        assertFalse(GeckoSessionRuntimeSupport.isSsoIdentityOrigin(null))
        assertFalse(GeckoSessionRuntimeSupport.isSsoIdentityOrigin(""))
        assertFalse(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://app.example.com/login"))
        assertFalse(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://evil-google.com/oauth"))
        assertFalse(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://google.com.evil.com/oauth"))
        assertFalse(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("https://accounts.google.com@evil.com/oauth"))
        assertFalse(GeckoSessionRuntimeSupport.isSsoIdentityOrigin("orbit://start"))
    }

    @Test
    fun storageAccessPermission_allowsSsoOriginsAndDeniesGenericTrackers() {
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = "https://accounts.google.com/o/oauth2/auth"
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = "https://www.facebook.com/dialog/oauth"
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = "https://tracker.example.com/"
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_TRACKING,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = "https://accounts.google.com/"
            )
        )
    }

    @Test
    fun filterRulesAndMobileCompatScript_preserveSocialLoginSdkAndConsentDialogs() {
        val trackingRules = BuiltInFilterRules.seedRulesForList(BuiltInFilterRules.LIST_ADGUARD_TRACKING)
        assertFalse(trackingRules.contains("||connect.facebook.net^"))
        assertTrue(trackingRules.contains("||pixel.facebook.com^"))

        val fbScript = MobileWebCompatHelper.buildMobileCompatScript("m.facebook.com")
        assertTrue(fbScript.contains("isAuthOrConsent"))
        assertTrue(fbScript.contains("oauth"))
        assertTrue(fbScript.contains("consent"))
    }

    @Test
    fun isExternalPopupScheme_distinguishesExternalAndInBrowserSchemes() {
        assertTrue(GeckoWebSessionDelegateBinder.isExternalPopupScheme("intent://login#Intent;end"))
        assertTrue(GeckoWebSessionDelegateBinder.isExternalPopupScheme("mailto:test@example.com"))
        assertTrue(GeckoWebSessionDelegateBinder.isExternalPopupScheme("tel:+123456789"))
        assertTrue(GeckoWebSessionDelegateBinder.isExternalPopupScheme("fb://facewebmodal/f"))

        assertFalse(GeckoWebSessionDelegateBinder.isExternalPopupScheme("https://accounts.google.com"))
        assertFalse(GeckoWebSessionDelegateBinder.isExternalPopupScheme("http://localhost:8080"))
        assertFalse(GeckoWebSessionDelegateBinder.isExternalPopupScheme("about:blank#orbit-popup"))
        assertFalse(GeckoWebSessionDelegateBinder.isExternalPopupScheme("data:text/html,ok"))
        assertFalse(GeckoWebSessionDelegateBinder.isExternalPopupScheme("blob:https://example.com/uuid"))
        assertFalse(GeckoWebSessionDelegateBinder.isExternalPopupScheme("moz-extension://id/popup.html"))
        assertFalse(GeckoWebSessionDelegateBinder.isExternalPopupScheme(""))
    }

    @Test
    fun sessionPool_popupInheritsOpenerHandlersProtectsOpenerAndClosesSpecificTab() {
        val fakeSessions = mutableMapOf<String, FakeWebEngineSession>()
        val pool = OrbitSessionPool(
            contentBlocker = object : ContentBlockerEngine {
                override fun evaluateRequest(
                    requestUrl: String,
                    documentHost: String?,
                    category: WebResourceCategory
                ): BlockDecision = BlockDecision(shouldBlock = false)

                override fun cosmeticCssForHost(host: String?): String? = null
            },
            sessionFactory = { _, tab, _, _, _, _, _, _, _, _ ->
                FakeWebEngineSession(initialUrl = tab.url).also { fakeSessions[tab.id] = it }
            }
        )
        val callbacks = NoOpCallbacks()
        val openerTab = BrowserTabModel(
            id = "tab-opener",
            url = "https://example.com/login",
            title = "Login",
            lastActiveAt = 1L
        )
        val unrelatedTab = BrowserTabModel(
            id = "tab-unrelated",
            url = "https://news.example.org",
            title = "News",
            lastActiveAt = 2L
        )
        val popupTab = BrowserTabModel(
            id = "tab-popup",
            url = "https://accounts.google.com/o/oauth2/v2/auth",
            title = "Sign in",
            lastActiveAt = 3L
        )

        val closedSpecificIds = mutableListOf<String>()
        var genericCloseCount = 0
        val prefs = BrowserPreferences(
            ramSaverEnabled = true,
            ramSaverLevel = RamSaverLevel.AGGRESSIVE
        )

        pool.getOrCreate(
            context = context,
            tab = openerTab,
            preferences = prefs,
            callbacks = callbacks,
            chromeUiHandlers = EngineChromeUiHandlers(
                onCloseTabRequested = { genericCloseCount++ },
                onCloseSpecificTabRequested = { tabId -> closedSpecificIds.add(tabId) }
            )
        )
        pool.getOrCreate(
            context = context,
            tab = unrelatedTab,
            preferences = prefs,
            callbacks = callbacks
        )

        val popupGeckoSession = pool.createDeferredExtensionTabSession(
            context = context,
            tab = popupTab,
            preferences = prefs,
            callbacks = callbacks,
            initialDispatchedUrl = popupTab.url,
            openerTabId = openerTab.id
        )

        assertEquals(openerTab.id, pool.getOpenerTabId(popupTab.id))

        // Early window.close() from the popup must close the popup's own tabId via inherited handler.
        popupGeckoSession.contentDelegate?.onCloseRequest(popupGeckoSession)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(popupTab.id), closedSpecificIds)
        assertEquals(0, genericCloseCount)

        // Pool eviction and trimMemory must keep the opener tab alive while the popup tab is active.
        val evicted = pool.enforcePoolLimit(
            activeTabId = popupTab.id,
            tabs = listOf(openerTab, unrelatedTab, popupTab),
            preferences = prefs,
            nowMs = 10_000L
        )
        assertTrue(pool.isTabLive(openerTab.id))
        assertFalse(openerTab.id in evicted)
        assertTrue(unrelatedTab.id in evicted)

        val trimmed = pool.onTrimMemory(
            level = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            activeTabId = popupTab.id
        )
        assertTrue(pool.isTabLive(openerTab.id))
        assertFalse(openerTab.id in trimmed)

        // Closing the popup clears the opener mapping.
        pool.destroyTab(popupTab.id)
        assertNull(pool.getOpenerTabId(popupTab.id))
        pool.destroyAll()
    }

    private class FakeWebEngineSession(initialUrl: String?) : WebEngineSession {
        override val backend: WebEngineBackend = WebEngineBackend.MOZILLA_GECKOVIEW
        override val currentUrl: String? = initialUrl
        override val currentTitle: String? = null
        override val canGoBack: Boolean = false
        override val canGoForward: Boolean = false
        override val lastDispatchedUrl: String? = initialUrl

        override fun loadUrl(url: String) {}
        override fun reload() {}
        override fun stopLoading() {}
        override fun goBack() {}
        override fun goForward() {}
        override fun findAllAsync(query: String) {}
        override fun findNext(forward: Boolean) {}
        override fun clearMatches() {}
        override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) { onResult?.invoke(null) }
        override fun clearHttpCache() {}
        override fun pauseSession() {}
        override fun resumeSession() {}
        override fun saveSessionState(outState: Bundle): Boolean = false
        override fun restoreSessionState(inState: Bundle): Boolean = false
        override fun captureVisualPreview(onResult: (Bitmap?) -> Unit) { onResult(null) }
        override fun fillCredentials(expectedPageUrl: String, username: String, password: String, isIncognito: Boolean) {}
        override fun fillGeneratedPassword(expectedPageUrl: String, generatedPassword: String) {}
        override fun inspectSiteData(action: String, keyOrName: String?, unregisterServiceWorker: Boolean, onResult: (String?) -> Unit) { onResult(null) }
        override fun saveAsPdf(outputFile: File, onResult: (Result<File>) -> Unit) {}
        override fun destroySession() {}
    }

    private class NoOpCallbacks : EngineSessionCallbacks {
        override fun onPageStarted(tabId: String, url: String) {}
        override fun onPageFinished(tabId: String, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean) {}
        override fun onProgressChanged(tabId: String, progress: Int) {}
        override fun onTitleReceived(tabId: String, title: String) {}
        override fun onTrackerBlocked(tabId: String) {}
        override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) {}
        override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) {}
        override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) {}
    }
}
