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

    @Volatile
    private var runtime: GeckoRuntime? = null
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
            val settings = buildSettings(initialPreferences)
            val newRuntime = GeckoRuntime.create(appContext, settings)
            applyPreferencesInternal(newRuntime.settings, initialPreferences)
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
                applyPreferencesInternal(currentRuntime.settings, preferences)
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
            NetworkClientFactory.siteUnblockManager.addProxyStateListener { status ->
                GeckoProxyConfigurator.syncFromStatus(status)
            }
        }
    }

    fun webExtensionControllerOrNull(): WebExtensionController? =
        runtime?.webExtensionController

    fun storageControllerOrNull(): StorageController? =
        runtime?.storageController

    private fun buildSettings(preferences: BrowserPreferences): GeckoRuntimeSettings {
        val cbSettings = buildContentBlockingSettings(preferences.blockTrackers)
        val trrConfig = resolveTrrConfig(preferences)
        return GeckoRuntimeSettings.Builder()
            .javaScriptEnabled(preferences.javaScriptEnabled)
            .preferredColorScheme(resolvePreferredColorScheme(preferences))
            .extensionsWebAPIEnabled(true)
            .extensionsProcessEnabled(true)
            .trustedRecursiveResolverMode(trrConfig.first)
            .apply {
                if (trrConfig.second.isNotBlank()) {
                    trustedRecursiveResolverUri(trrConfig.second)
                }
            }
            .contentBlocking(cbSettings)
            .consoleOutput(false)
            .aboutConfigEnabled(false)
            .build()
    }

    private fun applyPreferencesInternal(
        settings: GeckoRuntimeSettings,
        preferences: BrowserPreferences
    ) {
        settings.javaScriptEnabled = preferences.javaScriptEnabled
        settings.preferredColorScheme = resolvePreferredColorScheme(preferences)
        settings.extensionsWebAPIEnabled = true
        val trrConfig = resolveTrrConfig(preferences)
        settings.setTrustedRecursiveResolverMode(trrConfig.first)
        if (trrConfig.second.isNotBlank()) {
            settings.setTrustedRecursiveResolverUri(trrConfig.second)
        }
        applyContentBlocking(settings.contentBlocking, preferences.blockTrackers)
    }

    private fun buildContentBlockingSettings(blockTrackers: Boolean): ContentBlocking.Settings {
        return ContentBlocking.Settings.Builder()
            .apply {
                if (blockTrackers) {
                    antiTracking(
                        ContentBlocking.AntiTracking.AD or
                            ContentBlocking.AntiTracking.ANALYTIC or
                            ContentBlocking.AntiTracking.SOCIAL or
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
                    ContentBlocking.AntiTracking.SOCIAL or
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
