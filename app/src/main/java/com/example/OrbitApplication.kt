package com.example

import android.app.Application
import android.util.Log
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.core.di.AppContainer
import com.example.core.network.NetworkClientFactory
import com.example.core.notifications.OrbitNotificationManager
import com.example.core.telemetry.OrbitCrashReporter
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class OrbitApplication : Application(), Configuration.Provider, ImageLoaderFactory {

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    lateinit var container: AppContainer
        private set

    private val appExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "Background startup task failed", throwable)
    }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + appExceptionHandler)

    override fun onCreate() {
        super.onCreate()
        OrbitCrashReporter.install(this)
        container = AppContainer(this)
        appScope.launch {
            OrbitNotificationManager.ensureChannels(this@OrbitApplication)
        }
        appScope.launch {
            var lastDoh: com.example.core.network.DohProvider? = null
            var lastUnblock: com.example.core.datastore.SiteUnblockMode? = null
            container.preferencesDataStore.preferencesFlow
                .map { it.dohProvider to it.siteUnblockMode }
                .distinctUntilChanged()
                .collectLatest { (dohProvider, mode) ->
                    if (dohProvider != lastDoh) {
                        lastDoh = dohProvider
                        NetworkClientFactory.setDohProvider(dohProvider)
                    }
                    if (mode != lastUnblock) {
                        lastUnblock = mode
                        NetworkClientFactory.setSiteUnblockMode(mode)
                    }
                }
        }
        // Defer non-critical background init briefly so first frame, tab restore, and GeckoRuntime launch first.
        appScope.launch {
            delay(350L)
            container.historyRepository.seedVisitedLinksStore()
            container.shieldRepository.ensureInitializedAndCompile()
            delay(250L)
            container.schedulePeriodicMaintenance()
            container.shieldRepository.schedulePeriodicSync()
        }
    }

    internal fun launchBackgroundTask(label: String, block: suspend () -> Unit) {
        appScope.launch {
            runCatching {
                block()
            }.onFailure { throwable ->
                Log.w(TAG, "Background task '$label' failed", throwable)
            }
        }
    }

    override fun onTerminate() {
        appScope.cancel()
        super.onTerminate()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { NetworkClientFactory.sharedOkHttpClient }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.18)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("orbit_image_cache"))
                    .maxSizeBytes(24L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .respectCacheHeaders(false)
            .crossfade(false)
            .build()
    }

    private companion object {
        const val TAG = "OrbitApplication"
    }
}
