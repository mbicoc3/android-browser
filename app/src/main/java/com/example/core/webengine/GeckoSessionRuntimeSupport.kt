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

    fun shouldBypassCacheOnReload(
        forceBypassCache: Boolean,
        lastLoadFailed: Boolean
    ): Boolean = forceBypassCache || lastLoadFailed

    fun resolveReloadFlags(
        forceBypassCache: Boolean,
        lastLoadFailed: Boolean
    ): Int = if (shouldBypassCacheOnReload(forceBypassCache, lastLoadFailed)) {
        GeckoSession.LOAD_FLAGS_BYPASS_CACHE
    } else {
        GeckoSession.LOAD_FLAGS_NONE
    }

    /**
     * Never reopen/restore a killed session while the app is minimized or detached from a view,
     * otherwise GeckoView attaches a blank compositor before a valid Surface exists.
     */
    fun shouldRecoverProcessLossImmediately(
        isAppForeground: Boolean,
        isViewAttached: Boolean
    ): Boolean = isAppForeground && isViewAttached

    /**
     * Determines whether a reload should issue `load(uri)` instead of `reload()`, avoiding the
     * trap where reloading a reopened/blank/unrendered session stays permanently blank.
     */
    fun shouldReloadViaLoadUri(
        wasOpen: Boolean,
        isSessionBlankOrUnrendered: Boolean,
        lastLoadFailed: Boolean,
        hasRecoverableUrl: Boolean,
        currentUrl: String?
    ): Boolean {
        if (!hasRecoverableUrl) return false
        val normalizedCurrent = currentUrl?.trim().orEmpty()
        val currentIsBlank = normalizedCurrent.isBlank() ||
            normalizedCurrent.equals("about:blank", ignoreCase = true)
        return !wasOpen || isSessionBlankOrUnrendered || currentIsBlank ||
            (lastLoadFailed && currentIsBlank)
    }

    /**
     * Single-shot watchdog guard ensuring a foreground, attached, active session that has never
     * produced a composite frame since open/restore recovers automatically instead of staying blank.
     */
    fun shouldTriggerBlankSessionRecovery(
        isAppForeground: Boolean,
        isViewAttached: Boolean,
        isSessionActive: Boolean,
        hasCompositedSinceOpen: Boolean,
        isCurrentlyLoading: Boolean,
        hasRecoverableTarget: Boolean,
        recoveryAttemptedForOpen: Boolean
    ): Boolean = isAppForeground &&
        isViewAttached &&
        isSessionActive &&
        !hasCompositedSinceOpen &&
        !isCurrentlyLoading &&
        hasRecoverableTarget &&
        !recoveryAttemptedForOpen

    internal const val BLANK_RECOVERY_WATCHDOG_MS = 1_500L

    /**
     * Prevents transient `onProgressChange(0)` events right after `onPageStart` / reload from
     * prematurely clearing `isLoading = false` and hiding the progress bar & stop button.
     */
    fun resolveNextLoadingState(
        previousIsLoading: Boolean,
        previousProgress: Int,
        incomingProgress: Int
    ): Pair<Boolean, Int> {
        val clamped = incomingProgress.coerceIn(0, 100)
        return when {
            clamped >= 100 -> false to 100
            clamped == 0 && previousIsLoading -> true to previousProgress.coerceIn(6, 99)
            clamped == 0 -> false to 0
            else -> true to clamped
        }
    }

    /**
     * Ignores same-document `#fragment` navigations emitted via `onPageStart` while the page is
     * already settled, preventing SPA anchor clicks from re-arming a loading bar with no `onPageStop`.
     */
    fun shouldIgnoreFragmentOnlyPageStart(
        previousUrl: String?,
        nextUrl: String,
        isErrorPage: Boolean,
        lastLoadFailed: Boolean,
        isCurrentlyLoading: Boolean
    ): Boolean {
        if (isErrorPage || lastLoadFailed || isCurrentlyLoading) return false
        val prev = previousUrl?.trim().orEmpty()
        val next = nextUrl.trim()
        if (prev.isBlank() || next.isBlank() || prev == next) return false
        val prevBase = prev.substringBefore('#')
        val nextBase = next.substringBefore('#')
        return prevBase.isNotBlank() && prevBase == nextBase && next.contains('#')
    }

    /**
     * Returns true when returning to a foreground visible GeckoView whose surface was dropped
     * or has not composited yet since the view re-attached/resumed.
     */
    fun shouldRefreshSurfaceOnForeground(
        isAppForeground: Boolean,
        isViewAttached: Boolean,
        hasCompositedSinceAttach: Boolean,
        needsDisplayRebind: Boolean
    ): Boolean = isAppForeground && isViewAttached && (!hasCompositedSinceAttach || needsDisplayRebind)

    /**
     * Returns true only when a session still holds active or focused engine state that must be
     * flushed and paused, preventing redundant `flushSessionState()` and IPC churn on already-paused tabs.
     */
    fun shouldPauseEngineSession(
        isSessionActive: Boolean,
        isEngineActive: Boolean,
        isEngineFocused: Boolean
    ): Boolean = isSessionActive || isEngineActive || isEngineFocused

    fun mapGeckoContentPermission(permission: Int): SitePermissionType? = when (permission) {
        GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> SitePermissionType.LOCATION
        GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> SitePermissionType.NOTIFICATIONS
        GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> SitePermissionType.PROTECTED_MEDIA
        GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> SitePermissionType.AUTOPLAY
        GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> SitePermissionType.PERSISTENT_STORAGE
        else -> null
    }

    fun resolveContentPermissionDecision(
        permission: Int,
        isIncognito: Boolean,
        privateMode: Boolean,
        blockTrackers: Boolean,
        uri: String? = null,
        permissionsStore: SitePermissionsStore? = null,
        thirdPartyOrigin: String? = null
    ): Int {
        if (permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE) {
            return GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
        }
        if (permission == GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS) {
            return if (!blockTrackers ||
                isSsoIdentityOrigin(uri) ||
                isSsoIdentityOrigin(thirdPartyOrigin)
            ) {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            } else {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            }
        }
        if (permission == GeckoSession.PermissionDelegate.PERMISSION_TRACKING) {
            return if (!blockTrackers) {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            } else {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            }
        }
        val mappedType = mapGeckoContentPermission(permission)
        if (mappedType != null && permissionsStore != null) {
            return when (permissionsStore.resolveDecision(uri, mappedType, isIncognito || privateMode)) {
                SitePermissionDecision.ALLOW -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                SitePermissionDecision.BLOCK -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                SitePermissionDecision.ASK -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT
            }
        }
        return when (permission) {
            GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ->
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
            GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE ->
                if (!isIncognito && !privateMode) {
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                } else {
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                }
            else -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
        }
    }

    private val SSO_IDENTITY_DOMAINS = setOf(
        "accounts.google.com",
        "google.com",
        "gstatic.com",
        "googleusercontent.com",
        "facebook.com",
        "fbcdn.net",
        "fbsbx.com",
        "appleid.apple.com",
        "login.microsoftonline.com",
        "login.live.com",
        "github.com",
        "gitlab.com",
        "discord.com",
        "auth0.com",
        "okta.com",
        "twitter.com",
        "x.com",
        "linkedin.com",
        "reddit.com",
        "challenges.cloudflare.com",
        "recaptcha.net",
        "hcaptcha.com"
    )

    internal fun isSsoIdentityOrigin(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        val host = UrlUtils.extractHost(uri).trim().lowercase().trimEnd('.')
        if (host.isBlank() || host.contains('/') || host.contains(' ')) return false
        return SSO_IDENTITY_DOMAINS.any { domain ->
            host == domain || host.endsWith(".$domain")
        }
    }

    fun selectPreferredMediaSource(
        sources: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
        preferFrontCamera: Boolean = true
    ): GeckoSession.PermissionDelegate.MediaSource? {
        if (sources.isNullOrEmpty()) return null
        if (preferFrontCamera) {
            sources.firstOrNull {
                it.source == GeckoSession.PermissionDelegate.MediaSource.SOURCE_CAMERA &&
                    it.name?.contains("front", ignoreCase = true) == true
            }?.let { return it }
        }
        return sources.firstOrNull()
    }

    fun buildPermissionDelegate(
        appContext: Context,
        isIncognito: Boolean,
        preferencesProvider: () -> BrowserPreferences,
        tabId: String = "",
        currentUrlProvider: () -> String = { "" },
        chromeHandlersProvider: () -> EngineChromeUiHandlers? = { null },
        permissionsStore: SitePermissionsStore = SitePermissionsStore.getInstance(appContext)
    ): GeckoSession.PermissionDelegate = object : GeckoSession.PermissionDelegate {
        override fun onAndroidPermissionsRequest(
            session: GeckoSession,
            permissions: Array<out String>?,
            callback: GeckoSession.PermissionDelegate.Callback
        ) {
            val requested = permissions?.filter { it.isNotBlank() }.orEmpty()
            if (requested.isEmpty()) {
                callback.reject()
                return
            }
            val missing = requested.filter { perm ->
                ContextCompat.checkSelfPermission(appContext, perm) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) {
                callback.grant()
                return
            }
            val promptHandler = chromeHandlersProvider()?.onAndroidPermissionsPrompt
            if (promptHandler == null) {
                callback.reject()
                return
            }
            promptHandler(
                AndroidPermissionPromptRequest(
                    tabId = tabId,
                    permissions = missing,
                    onResult = { granted ->
                        if (granted) callback.grant() else callback.reject()
                    }
                )
            )
        }

        override fun onContentPermissionRequest(
            session: GeckoSession,
            perm: GeckoSession.PermissionDelegate.ContentPermission
        ): GeckoResult<Int> {
            val targetUrl = perm.uri.takeIf { it.isNotBlank() } ?: currentUrlProvider()
            val effectivePrivate = isIncognito || perm.privateMode
            val decision = resolveContentPermissionDecision(
                permission = perm.permission,
                isIncognito = isIncognito,
                privateMode = perm.privateMode,
                blockTrackers = preferencesProvider().blockTrackers,
                uri = targetUrl,
                permissionsStore = permissionsStore,
                thirdPartyOrigin = perm.thirdPartyOrigin
            )
            if (decision != GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT) {
                return GeckoResult.fromValue(decision)
            }
            val mappedType = mapGeckoContentPermission(perm.permission)
                ?: return GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
            val promptHandler = chromeHandlersProvider()?.onSitePermissionPrompt
                ?: return GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)

            val result = GeckoResult<Int>()
            promptHandler(
                SitePermissionPromptRequest(
                    tabId = tabId,
                    url = targetUrl,
                    permissions = listOf(mappedType),
                    isIncognito = effectivePrivate,
                    onAllow = { remember ->
                        if (remember) {
                            permissionsStore.setSiteDecision(
                                targetUrl,
                                mappedType,
                                SitePermissionDecision.ALLOW,
                                isIncognito = effectivePrivate
                            )
                        }
                        result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
                    },
                    onBlock = { remember ->
                        if (remember) {
                            permissionsStore.setSiteDecision(
                                targetUrl,
                                mappedType,
                                SitePermissionDecision.BLOCK,
                                isIncognito = effectivePrivate
                            )
                        }
                        result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                    }
                )
            )
            return result
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            callback: GeckoSession.PermissionDelegate.MediaCallback
        ) {
            val targetUrl = uri.takeIf { it.isNotBlank() } ?: currentUrlProvider()
            val videoSource = selectPreferredMediaSource(video)
            val audioSource = selectPreferredMediaSource(audio, preferFrontCamera = false)
            val requestedTypes = buildList {
                if (videoSource != null) add(SitePermissionType.CAMERA)
                if (audioSource != null) add(SitePermissionType.MICROPHONE)
            }
            if (requestedTypes.isEmpty()) {
                callback.reject()
                return
            }
            val decisions = requestedTypes.associateWith { type ->
                permissionsStore.resolveDecision(targetUrl, type, isIncognito)
            }
            if (decisions.values.all { it == SitePermissionDecision.BLOCK }) {
                callback.reject()
                return
            }
            val allowedVideo = if (decisions[SitePermissionType.CAMERA] == SitePermissionDecision.ALLOW) videoSource else null
            val allowedAudio = if (decisions[SitePermissionType.MICROPHONE] == SitePermissionDecision.ALLOW) audioSource else null
            val needsPromptTypes = requestedTypes.filter { decisions[it] == SitePermissionDecision.ASK }
            if (needsPromptTypes.isEmpty()) {
                if (allowedVideo != null || allowedAudio != null) {
                    callback.grant(allowedVideo, allowedAudio)
                } else {
                    callback.reject()
                }
                return
            }
            val promptHandler = chromeHandlersProvider()?.onSitePermissionPrompt
            if (promptHandler == null) {
                callback.reject()
                return
            }
            promptHandler(
                SitePermissionPromptRequest(
                    tabId = tabId,
                    url = targetUrl,
                    permissions = needsPromptTypes,
                    isIncognito = isIncognito,
                    onAllow = { remember ->
                        if (remember) {
                            needsPromptTypes.forEach { type ->
                                permissionsStore.setSiteDecision(
                                    targetUrl,
                                    type,
                                    SitePermissionDecision.ALLOW,
                                    isIncognito = isIncognito
                                )
                            }
                        }
                        val grantVideo = allowedVideo ?: videoSource?.takeIf { SitePermissionType.CAMERA in needsPromptTypes }
                        val grantAudio = allowedAudio ?: audioSource?.takeIf { SitePermissionType.MICROPHONE in needsPromptTypes }
                        if (grantVideo != null || grantAudio != null) {
                            callback.grant(grantVideo, grantAudio)
                        } else {
                            callback.reject()
                        }
                    },
                    onBlock = { remember ->
                        if (remember) {
                            needsPromptTypes.forEach { type ->
                                permissionsStore.setSiteDecision(
                                    targetUrl,
                                    type,
                                    SitePermissionDecision.BLOCK,
                                    isIncognito = isIncognito
                                )
                            }
                        }
                        if (allowedVideo != null || allowedAudio != null) {
                            callback.grant(allowedVideo, allowedAudio)
                        } else {
                            callback.reject()
                        }
                    }
                )
            )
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
