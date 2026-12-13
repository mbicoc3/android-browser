package com.example.core.webengine

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.di.AppContainer
import com.example.feature.browser.viewmodel.BrowserViewModel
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
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GeckoEngineReliabilityTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun scrollEventCoalescer_prioritizesCompositorAndCoalescesBackgroundBursts() {
        var nowMs = 1_000L
        var mainThread = false
        val postedQueue = mutableListOf<Runnable>()
        val emitted = mutableListOf<Int>()

        val coalescer = GeckoSessionRuntimeSupport.ScrollEventCoalescer(
            nowMsProvider = { nowMs },
            isMainThread = { mainThread },
            postToMain = { runnable -> postedQueue.add(runnable) },
            onScrollChangedPx = { emitted.add(it) }
        )

        // Burst on background/compositor thread should coalesce to the latest position in a single post
        coalescer.onCompositorScroll(120)
        coalescer.onCompositorScroll(240)
        coalescer.onLayoutScroll(110) // Suppressed stale layout position during active compositor window
        assertEquals(1, postedQueue.size)

        mainThread = true
        postedQueue.removeAt(0).run()
        assertEquals(listOf(240), emitted)

        // Delayed layout callback within 350ms is suppressed so delta cannot flip negative mid-fling
        nowMs += 150L
        coalescer.onLayoutScroll(200)
        assertEquals(listOf(240), emitted)

        // Layout fallback resumes cleanly after the compositor quiet window elapses
        nowMs += GeckoSessionRuntimeSupport.ScrollEventCoalescer.COMPOSITOR_SUPPRESS_WINDOW_MS + 50L
        coalescer.onLayoutScroll(520)
        assertEquals(listOf(240, 520), emitted)
    }

    @Test
    fun permissionDecision_balancesMediaPlaybackWithIncognitoAndTrackerPrivacy() {
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                isIncognito = true,
                privateMode = true,
                blockTrackers = true
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                isIncognito = true,
                privateMode = false,
                blockTrackers = false
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION,
                isIncognito = false,
                privateMode = false,
                blockTrackers = false
            )
        )
    }

    @Test
    fun buildPermissionDelegate_respectsGrantedAndDeniedAndroidPermissions() {
        val delegate = GeckoSessionRuntimeSupport.buildPermissionDelegate(
            appContext = app,
            isIncognito = false,
            preferencesProvider = { BrowserPreferences() }
        )
        val dummySession = GeckoSession()

        val rejectedResult = AtomicBoolean(false)
        delegate.onAndroidPermissionsRequest(
            dummySession,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            object : GeckoSession.PermissionDelegate.Callback {
                override fun grant() {
                    rejectedResult.set(false)
                }

                override fun reject() {
                    rejectedResult.set(true)
                }
            }
        )
        assertTrue(rejectedResult.get())

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val grantedResult = AtomicBoolean(false)
        delegate.onAndroidPermissionsRequest(
            dummySession,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            object : GeckoSession.PermissionDelegate.Callback {
                override fun grant() {
                    grantedResult.set(true)
                }

                override fun reject() {
                    grantedResult.set(false)
                }
            }
        )
        assertTrue(grantedResult.get())
    }

    @Test
    fun crashRecoveryAndPickRecoverableUrl_guardLoopsAndIgnoreStartPages() {
        assertNull(
            GeckoSessionRuntimeSupport.pickRecoverableUrl(
                currentUrl = UrlUtils.START_PAGE_URL,
                pendingTargetUrl = "",
                lastDispatchedUrl = null
            )
        )
        assertEquals(
            "https://fallback.example/article",
            GeckoSessionRuntimeSupport.pickRecoverableUrl(
                currentUrl = "about:blank",
                pendingTargetUrl = null,
                lastDispatchedUrl = "https://fallback.example/article"
            )
        )

        assertTrue(
            GeckoSessionRuntimeSupport.shouldAttemptCrashRecovery(
                hasRecoverableTarget = true,
                lastRecoveryAtMs = 0L,
                nowMs = 1_000L
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldAttemptCrashRecovery(
                hasRecoverableTarget = true,
                lastRecoveryAtMs = 1_000L,
                nowMs = 2_500L
            )
        )
        assertTrue(
            GeckoSessionRuntimeSupport.shouldAttemptCrashRecovery(
                hasRecoverableTarget = true,
                lastRecoveryAtMs = 1_000L,
                nowMs = 5_500L
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldAttemptCrashRecovery(
                hasRecoverableTarget = false,
                lastRecoveryAtMs = 0L,
                nowMs = 10_000L
            )
        )
    }

    @Test
    fun companionSiteDataRequests_completeAndCancelCleanly() {
        var cancelledPayload: String? = "non-null"
        val cancelReqId = OrbitCompanionBridge.registerSiteDataCallback { cancelledPayload = it }
        OrbitCompanionBridge.cancelSiteDataRequest(cancelReqId)
        assertNull(cancelledPayload)

        var completedPayload: String? = null
        val okReqId = OrbitCompanionBridge.registerSiteDataCallback { completedPayload = it }
        OrbitCompanionBridge.completeSiteDataRequest(okReqId, """{"cookies":3}""")
        assertEquals("""{"cookies":3}""", completedPayload)
    }

    @Test
    fun browserViewModel_prepareExtensionTabNavigation_transitionsStartPageTabCleanly() {
        val container = AppContainer(app)
        val viewModel = BrowserViewModel(
            repository = container.browserRepository,
            sandboxRepository = container.sandboxRepository
        )
        val createdTab = viewModel.openExtensionCreatedTab(
            url = "",
            selectTab = true,
            isIncognito = false
        )
        assertEquals(UrlUtils.START_PAGE_URL, createdTab.url)

        val prepared = viewModel.prepareExtensionTabNavigation(
            tabId = createdTab.id,
            url = "https://oauth.example.org/authorize"
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(prepared)
        val updated = viewModel.uiState.value.tabs.first { it.id == createdTab.id }
        assertEquals("https://oauth.example.org/authorize", updated.url)
        assertEquals("oauth.example.org", updated.title)
        assertTrue(updated.isLoading)
        assertEquals("https://oauth.example.org/authorize", viewModel.uiState.value.omniboxText)
    }
}
