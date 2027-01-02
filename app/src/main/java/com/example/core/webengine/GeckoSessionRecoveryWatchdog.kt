package com.example.core.webengine

import android.os.Handler
import com.example.core.common.UrlUtils

/**
 * Coordinates blank-session watchdog timers and crash-recovery rate limiting
 * for [GeckoWebEngineSession].
 */
internal class GeckoSessionRecoveryWatchdog(
    private val mainHandler: Handler
) {
    @Volatile
    private var lastCrashRecoveryAtMs = 0L

    @Volatile
    private var pendingBlankWatchdog: Runnable? = null

    fun cancel() {
        pendingBlankWatchdog?.let { mainHandler.removeCallbacks(it) }
        pendingBlankWatchdog = null
    }

    fun shouldAttemptCrashRecovery(hasRecoverable: Boolean, nowMs: Long): Boolean {
        val allowed = GeckoSessionRuntimeSupport.shouldAttemptCrashRecovery(
            hasRecoverableTarget = hasRecoverable,
            lastRecoveryAtMs = lastCrashRecoveryAtMs,
            nowMs = nowMs
        )
        if (allowed) {
            lastCrashRecoveryAtMs = nowMs
        }
        return allowed
    }

    fun scheduleBlankRecoveryIfNeeded(
        shouldTrigger: () -> Boolean,
        isDestroyed: () -> Boolean,
        pickRecoveryUrl: () -> String?,
        onTriggerRecovery: (String) -> Unit
    ) {
        if (!shouldTrigger()) return
        cancel()
        val task = Runnable {
            pendingBlankWatchdog = null
            if (isDestroyed()) return@Runnable
            if (shouldTrigger()) {
                val recoveryUrl = pickRecoveryUrl() ?: return@Runnable
                onTriggerRecovery(recoveryUrl)
            }
        }
        pendingBlankWatchdog = task
        mainHandler.postDelayed(task, GeckoSessionRuntimeSupport.BLANK_RECOVERY_WATCHDOG_MS)
    }

    fun pickEffectiveRecoveryUrl(
        currentUrl: String?,
        pendingTargetUrl: String?,
        lastDispatchedUrl: String?,
        fallbackTabUrl: String?
    ): String? = GeckoSessionRuntimeSupport.pickRecoverableUrl(
        currentUrl = currentUrl,
        pendingTargetUrl = pendingTargetUrl,
        lastDispatchedUrl = lastDispatchedUrl ?: fallbackTabUrl
    ) ?: fallbackTabUrl?.takeIf { !UrlUtils.isStartPage(it) && it != UrlUtils.POPUP_BLANK_URL }
}
