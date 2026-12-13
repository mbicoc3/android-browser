package com.example.core.webengine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.os.BundleCompat
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Permission, coalesced compositor scroll tracking, crash-recovery throttling, and hibernation
 * bundle serialization helpers for [GeckoWebEngineSession].
 */
internal object GeckoSessionRuntimeSupport {

    private const val KEY_GECKO_STATE = "orbit_gecko_session_state"
    private const val KEY_LAST_URL = "orbit_gecko_last_url"
    private const val KEY_LAST_TITLE = "orbit_gecko_last_title"
    private const val KEY_LAST_DISPATCHED_URL = "orbit_gecko_last_dispatched_url"
    private const val KEY_CAN_GO_BACK = "orbit_gecko_can_go_back"
    private const val KEY_CAN_GO_FORWARD = "orbit_gecko_can_go_forward"
    internal const val DEFAULT_CRASH_RECOVERY_COOLDOWN_MS = 4_000L

    internal data class RestoredSessionSnapshot(
        val sessionState: GeckoSession.SessionState,
        val lastUrl: String?,
        val lastTitle: String?,
        val lastDispatchedUrl: String?,
        val canGoBack: Boolean,
        val canGoForward: Boolean
    )

    fun writeSessionSnapshot(
        outState: Bundle,
        sessionState: GeckoSession.SessionState,
        lastUrl: String?,
        lastTitle: String?,
        lastDispatchedUrl: String?,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) {
        outState.putParcelable(KEY_GECKO_STATE, sessionState)
        lastUrl?.let { outState.putString(KEY_LAST_URL, it) }
        lastTitle?.let { outState.putString(KEY_LAST_TITLE, it) }
        lastDispatchedUrl?.let { outState.putString(KEY_LAST_DISPATCHED_URL, it) }
        outState.putBoolean(KEY_CAN_GO_BACK, canGoBack)
        outState.putBoolean(KEY_CAN_GO_FORWARD, canGoForward)
    }

    fun readSessionSnapshot(inState: Bundle): RestoredSessionSnapshot? {
        val state = BundleCompat.getParcelable(
            inState,
            KEY_GECKO_STATE,
            GeckoSession.SessionState::class.java
        ) ?: return null
        return RestoredSessionSnapshot(
            sessionState = state,
            lastUrl = inState.getString(KEY_LAST_URL),
            lastTitle = inState.getString(KEY_LAST_TITLE),
            lastDispatchedUrl = inState.getString(KEY_LAST_DISPATCHED_URL),
            canGoBack = inState.getBoolean(KEY_CAN_GO_BACK, false),
            canGoForward = inState.getBoolean(KEY_CAN_GO_FORWARD, false)
        )
    }

    fun shouldAttemptCrashRecovery(
        hasRecoverableTarget: Boolean,
        lastRecoveryAtMs: Long,
        nowMs: Long,
        cooldownMs: Long = DEFAULT_CRASH_RECOVERY_COOLDOWN_MS
    ): Boolean {
        if (!hasRecoverableTarget) return false
        if (lastRecoveryAtMs <= 0L) return true
        return (nowMs - lastRecoveryAtMs) >= cooldownMs
    }

    fun pickRecoverableUrl(
        currentUrl: String?,
        pendingTargetUrl: String?,
        lastDispatchedUrl: String?
    ): String? {
        return currentUrl?.takeIf { !UrlUtils.isStartPage(it) }
            ?: pendingTargetUrl?.takeIf { !UrlUtils.isStartPage(it) }
            ?: lastDispatchedUrl?.takeIf { !UrlUtils.isStartPage(it) }
    }

    fun resolveContentPermissionDecision(
        permission: Int,
        isIncognito: Boolean,
        privateMode: Boolean,
        blockTrackers: Boolean
    ): Int = when (permission) {
        GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
        GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ->
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
        GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
        GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE ->
            if (!isIncognito && !privateMode) {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            } else {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            }
        GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
        GeckoSession.PermissionDelegate.PERMISSION_TRACKING ->
            if (!blockTrackers) {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            } else {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            }
        else -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
    }

    fun buildPermissionDelegate(
        appContext: Context,
        isIncognito: Boolean,
        preferencesProvider: () -> BrowserPreferences
    ): GeckoSession.PermissionDelegate = object : GeckoSession.PermissionDelegate {
        override fun onAndroidPermissionsRequest(
            session: GeckoSession,
            permissions: Array<out String>?,
            callback: GeckoSession.PermissionDelegate.Callback
        ) {
            val requested = permissions?.filter { it.isNotBlank() }.orEmpty()
            val allGranted = requested.isNotEmpty() && requested.all { perm ->
                ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
            }
            if (allGranted) callback.grant() else callback.reject()
        }

        override fun onContentPermissionRequest(
            session: GeckoSession,
            perm: GeckoSession.PermissionDelegate.ContentPermission
        ): GeckoResult<Int> {
            val decision = resolveContentPermissionDecision(
                permission = perm.permission,
                isIncognito = isIncognito,
                privateMode = perm.privateMode,
                blockTrackers = preferencesProvider().blockTrackers
            )
            return GeckoResult.fromValue(decision)
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            callback: GeckoSession.PermissionDelegate.MediaCallback
        ) {
            callback.reject()
        }
    }

    /**
     * Prioritizes GeckoView's compositor scroll stream while coalescing cross-thread posts so
     * delayed layout scroll callbacks never emit out-of-order scroll positions during a fling.
     */
    internal class ScrollEventCoalescer(
        private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
        private val isMainThread: () -> Boolean = { Looper.myLooper() == Looper.getMainLooper() },
        private val postToMain: (Runnable) -> Unit,
        private val onScrollChangedPx: (Int) -> Unit
    ) {
        private val pendingScrollY = AtomicInteger(UNSET_SCROLL)
        private val drainScheduled = AtomicBoolean(false)
        private val lastCompositorEventMs = AtomicLong(0L)

        fun onCompositorScroll(rawScrollY: Int) {
            val safeY = rawScrollY.coerceAtLeast(0)
            lastCompositorEventMs.set(nowMsProvider())
            dispatch(safeY)
        }

        fun onLayoutScroll(rawScrollY: Int) {
            val lastCompositor = lastCompositorEventMs.get()
            val elapsed = nowMsProvider() - lastCompositor
            if (lastCompositor > 0L && elapsed in 0L..COMPOSITOR_SUPPRESS_WINDOW_MS) {
                return
            }
            dispatch(rawScrollY.coerceAtLeast(0))
        }

        private fun dispatch(safeY: Int) {
            if (isMainThread() && !drainScheduled.get()) {
                pendingScrollY.set(UNSET_SCROLL)
                onScrollChangedPx(safeY)
                return
            }
            pendingScrollY.set(safeY)
            if (drainScheduled.compareAndSet(false, true)) {
                postToMain(
                    Runnable {
                        drainScheduled.set(false)
                        val latest = pendingScrollY.getAndSet(UNSET_SCROLL)
                        if (latest != UNSET_SCROLL) {
                            onScrollChangedPx(latest)
                        }
                    }
                )
            }
        }

        companion object {
            private const val UNSET_SCROLL = Int.MIN_VALUE
            internal const val COMPOSITOR_SUPPRESS_WINDOW_MS = 350L
        }
    }

    fun attachScrollTracking(
        session: GeckoSession,
        mainHandler: Handler,
        onScrollChangedPx: (Int) -> Unit
    ) {
        val coalescer = ScrollEventCoalescer(
            postToMain = { runnable -> mainHandler.post(runnable) },
            onScrollChangedPx = onScrollChangedPx
        )
        session.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                coalescer.onLayoutScroll(scrollY)
            }
        }
        session.compositorScrollDelegate = object : GeckoSession.CompositorScrollDelegate {
            override fun onScrollChanged(
                session: GeckoSession,
                update: GeckoSession.ScrollPositionUpdate
            ) {
                val zoom = if (update.zoom.isFinite() && update.zoom > 0.05f) update.zoom else 1f
                val computedScrollY = (update.scrollY * zoom).toInt().coerceAtLeast(0)
                coalescer.onCompositorScroll(computedScrollY)
            }
        }
    }
}
