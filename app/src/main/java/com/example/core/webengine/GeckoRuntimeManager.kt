package com.example.core.webengine

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.DohProvider
import com.example.core.network.NetworkClientFactory
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtensionController

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

interface GeckoSessionExtensionHost {
    fun registerSession(tabId: String, geckoSession: GeckoSession, isActive: Boolean)
    fun onSessionActiveChanged(tabId: String, geckoSession: GeckoSession, isActive: Boolean)
    fun unregisterSession(tabId: String, geckoSession: GeckoSession)
}

/**
 * Process-wide singleton managing [GeckoRuntime], global engine privacy/DoH/dark-mode settings,
 * [WebExtensionController], and [StorageController].
 *
 * GeckoView allows only one [GeckoRuntime] instance per Android process and requires creation on
 * the main thread.
 */
object GeckoRuntimeManager {

    internal data class RuntimePrefSnapshot(
        val javaScriptEnabled: Boolean,
        val preferredColorScheme: Int,
        val trrMode: Int,
        val trrUri: String,
        val blockTrackers: Boolean
    )

    @Volatile
    private var runtime: GeckoRuntime? = null
    @Volatile
    private var lastAppliedPrefSnapshot: RuntimePrefSnapshot? = null
    @Volatile
    private var sessionExtensionHost: GeckoSessionExtensionHost? = null
    private val lock = Any()
    private val runtimeReadyListeners = CopyOnWriteArrayList<(GeckoRuntime) -> Unit>()
    private val unblockProxyListenerRegistered = AtomicBoolean(false)

    fun isInitialized(): Boolean = runtime != null

    fun getOrNull(): GeckoRuntime? = runtime

    fun setSessionExtensionHost(host: GeckoSessionExtensionHost?) {
        sessionExtensionHost = host
    }

    fun getSessionExtensionHost(): GeckoSessionExtensionHost? = sessionExtensionHost

    fun addRuntimeReadyListener(listener: (GeckoRuntime) -> Unit): () -> Unit {
        runtimeReadyListeners.add(listener)
        runtime?.let { current -> listener(current) }
        return { runtimeReadyListeners.remove(listener) }
    }

    fun getOrCreate(
        context: Context,
        initialPreferences: BrowserPreferences = BrowserPreferences()
    ): GeckoRuntime {
        runtime?.let { return it }
        val created = synchronized(lock) {
            runtime?.let { return it }
            check(Looper.myLooper() == Looper.getMainLooper()) {
                "GeckoRuntime must be initialized on the Android main thread."
            }
            NetworkClientFactory.siteUnblockManager.applyModeIfUnset(initialPreferences.siteUnblockMode)
            val appContext = context.applicationContext
            val initialSnapshot = buildRuntimePrefSnapshot(initialPreferences)
            val settings = buildSettings(initialSnapshot)
            val newRuntime = GeckoRuntime.create(appContext, settings)
            lastAppliedPrefSnapshot = initialSnapshot
            OrbitCompanionBridge.ensureInstalled(newRuntime)
            runtime = newRuntime
            ensureUnblockProxyListenerRegistered()
            GeckoProxyConfigurator.syncFromStatus(
                status = NetworkClientFactory.siteUnblockManager.status.value,
                force = true
            )
            newRuntime
        }
        runtimeReadyListeners.forEach { listener ->
            runCatching { listener(created) }
        }
        return created
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun applyPreferences(preferences: BrowserPreferences) {
        val applyTask = {
            runtime?.let { currentRuntime ->
                val snapshot = buildRuntimePrefSnapshot(preferences)
                if (snapshot != lastAppliedPrefSnapshot) {
                    applyPreferencesInternal(currentRuntime.settings, snapshot)
                    lastAppliedPrefSnapshot = snapshot
                }
                GeckoProxyConfigurator.syncFromStatus(NetworkClientFactory.siteUnblockManager.status.value)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyTask()
        } else {
            mainHandler.post { applyTask() }
        }
    }

    private fun ensureUnblockProxyListenerRegistered() {
        if (unblockProxyListenerRegistered.compareAndSet(false, true)) {
            NetworkClientFactory.siteUnblockManager.addProxyStateListener(notifyImmediately = false) { status ->
                GeckoProxyConfigurator.syncFromStatus(status)
            }
        }
    }

    fun webExtensionControllerOrNull(): WebExtensionController? =
        runtime?.webExtensionController

    fun storageControllerOrNull(): StorageController? =
        runtime?.storageController

    internal fun buildRuntimePrefSnapshot(preferences: BrowserPreferences): RuntimePrefSnapshot {
        val trrConfig = resolveTrrConfig(preferences)
        return RuntimePrefSnapshot(
            javaScriptEnabled = preferences.javaScriptEnabled,
            preferredColorScheme = resolvePreferredColorScheme(preferences),
            trrMode = trrConfig.first,
            trrUri = trrConfig.second,
            blockTrackers = preferences.blockTrackers
        )
    }

    private fun buildSettings(snapshot: RuntimePrefSnapshot): GeckoRuntimeSettings {
        val cbSettings = buildContentBlockingSettings(snapshot.blockTrackers)
        return GeckoRuntimeSettings.Builder()
            .javaScriptEnabled(snapshot.javaScriptEnabled)
            .preferredColorScheme(snapshot.preferredColorScheme)
            .extensionsWebAPIEnabled(true)
            .extensionsProcessEnabled(true)
            .trustedRecursiveResolverMode(snapshot.trrMode)
            .apply {
                if (snapshot.trrUri.isNotBlank()) {
                    trustedRecursiveResolverUri(snapshot.trrUri)
                }
            }
            .contentBlocking(cbSettings)
            .consoleOutput(false)
            .aboutConfigEnabled(false)
            .build()
    }

    private fun applyPreferencesInternal(
        settings: GeckoRuntimeSettings,
        snapshot: RuntimePrefSnapshot
    ) {
        settings.javaScriptEnabled = snapshot.javaScriptEnabled
        settings.preferredColorScheme = snapshot.preferredColorScheme
        settings.extensionsWebAPIEnabled = true
        settings.setTrustedRecursiveResolverMode(snapshot.trrMode)
        if (snapshot.trrUri.isNotBlank()) {
            settings.setTrustedRecursiveResolverUri(snapshot.trrUri)
        }
        applyContentBlocking(settings.contentBlocking, snapshot.blockTrackers)
    }

    private fun buildContentBlockingSettings(blockTrackers: Boolean): ContentBlocking.Settings {
        return ContentBlocking.Settings.Builder()
            .apply {
                if (blockTrackers) {
                    antiTracking(
                        ContentBlocking.AntiTracking.AD or
                            ContentBlocking.AntiTracking.ANALYTIC or
                            ContentBlocking.AntiTracking.CRYPTOMINING or
                            ContentBlocking.AntiTracking.FINGERPRINTING
                    )
                    cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                    strictSocialTrackingProtection(false)
                    queryParameterStrippingEnabled(false)
                } else {
                    antiTracking(ContentBlocking.AntiTracking.NONE)
                    cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                    strictSocialTrackingProtection(false)
                    queryParameterStrippingEnabled(false)
                }
                safeBrowsing(
                    ContentBlocking.SafeBrowsing.MALWARE or
                        ContentBlocking.SafeBrowsing.PHISHING or
                        ContentBlocking.SafeBrowsing.UNWANTED or
                        ContentBlocking.SafeBrowsing.HARMFUL
                )
            }
            .build()
    }

    private fun applyContentBlocking(
        cb: ContentBlocking.Settings,
        blockTrackers: Boolean
    ) {
        if (blockTrackers) {
            cb.setAntiTracking(
                ContentBlocking.AntiTracking.AD or
                    ContentBlocking.AntiTracking.ANALYTIC or
                    ContentBlocking.AntiTracking.CRYPTOMINING or
                    ContentBlocking.AntiTracking.FINGERPRINTING
            )
            cb.setCookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            cb.setStrictSocialTrackingProtection(false)
            cb.setQueryParameterStrippingEnabled(false)
        } else {
            cb.setAntiTracking(ContentBlocking.AntiTracking.NONE)
            cb.setCookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
            cb.setStrictSocialTrackingProtection(false)
            cb.setQueryParameterStrippingEnabled(false)
        }
        cb.setSafeBrowsing(
            ContentBlocking.SafeBrowsing.MALWARE or
                ContentBlocking.SafeBrowsing.PHISHING or
                ContentBlocking.SafeBrowsing.UNWANTED or
                ContentBlocking.SafeBrowsing.HARMFUL
        )
    }

    private fun resolvePreferredColorScheme(preferences: BrowserPreferences): Int {
        return when {
            preferences.forceDarkWeb -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            preferences.themeMode == AppThemeMode.DARK -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            preferences.themeMode == AppThemeMode.LIGHT -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            else -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        }
    }

    internal fun resolveTrrConfig(preferences: BrowserPreferences): Pair<Int, String> {
        val provider = preferences.dohProvider
        if (preferences.siteUnblockMode == SiteUnblockMode.OFF ||
            provider == DohProvider.SYSTEM ||
            provider.dohUrl.isBlank()
        ) {
            return GeckoRuntimeSettings.TRR_MODE_OFF to ""
        }
        return GeckoRuntimeSettings.TRR_MODE_FIRST to provider.dohUrl
    }
}
