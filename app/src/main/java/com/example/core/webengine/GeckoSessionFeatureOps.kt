package com.example.core.webengine

import android.graphics.Bitmap
import android.os.Handler
import com.example.core.datastore.BrowserPreferences
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import java.io.File
import java.io.FileOutputStream

/**
 * Stateless helper operations for [GeckoWebEngineSession] settings, finder,
 * preview capture, and PDF export.
 */
internal object GeckoSessionFeatureOps {

    fun buildInitialSettings(
        isIncognito: Boolean,
        sandboxProfileName: String?,
        initialDesktopMode: Boolean,
        prefs: BrowserPreferences
    ): GeckoSessionSettings = GeckoSessionSettings.Builder()
        .usePrivateMode(isIncognito)
        .apply {
            if (!isIncognito && !sandboxProfileName.isNullOrBlank()) {
                contextId(sandboxProfileName)
            }
        }
        .useTrackingProtection(prefs.blockTrackers)
        .allowJavascript(prefs.javaScriptEnabled)
        .userAgentMode(
            if (initialDesktopMode) {
                GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            } else {
                GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            }
        )
        .build()

    fun applyRuntimeSettings(
        geckoSession: GeckoSession,
        isDesktopMode: Boolean,
        preferences: BrowserPreferences
    ) {
        geckoSession.settings.apply {
            allowJavascript = preferences.javaScriptEnabled
            useTrackingProtection = preferences.blockTrackers
            userAgentMode = if (isDesktopMode) {
                GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            } else {
                GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            }
        }
    }

    fun findAllAsync(
        geckoSession: GeckoSession,
        tabId: String,
        query: String,
        callbacks: EngineSessionCallbacks
    ) {
        geckoSession.finder.find(query, 0).accept(
            { res -> if (res != null) callbacks.onFindMatchesUpdated(tabId, res.current, res.total) },
            { _ -> callbacks.onFindMatchesUpdated(tabId, 0, 0) }
        )
    }

    fun findNext(
        geckoSession: GeckoSession,
        tabId: String,
        forward: Boolean,
        callbacks: EngineSessionCallbacks
    ) {
        val flags = if (forward) 0 else GeckoSession.FINDER_FIND_BACKWARDS
        geckoSession.finder.find(null, flags).accept(
            { res -> if (res != null) callbacks.onFindMatchesUpdated(tabId, res.current, res.total) },
            { _ -> }
        )
    }

    fun captureVisualPreview(
        view: GeckoView?,
        isDestroyed: Boolean,
        onResult: (Bitmap?) -> Unit
    ) {
        if (view == null || isDestroyed || !view.isAttachedToWindow || view.width <= 0 || view.height <= 0) {
            onResult(null)
            return
        }
        view.capturePixels().accept({ bmp -> onResult(bmp) }, { _ -> onResult(null) })
    }

    fun saveAsPdf(
        geckoSession: GeckoSession,
        outputFile: File,
        mainHandler: Handler,
        executeIo: (() -> Unit) -> Unit,
        onResult: (Result<File>) -> Unit
    ) {
        geckoSession.saveAsPdf().accept(
            { stream ->
                if (stream == null) {
                    onResult(Result.failure(IllegalStateException("Empty PDF stream")))
                    return@accept
                }
                executeIo {
                    val res = runCatching {
                        stream.use { input -> FileOutputStream(outputFile).use { input.copyTo(it) } }
                        outputFile
                    }
                    mainHandler.post { onResult(res) }
                }
            },
            { err -> onResult(Result.failure(err ?: IllegalStateException("PDF export failed"))) }
        )
    }
}
