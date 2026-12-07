package com.example

import android.app.Application
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.core.di.AppContainer
import com.example.core.network.NetworkClientFactory
import com.example.core.notifications.OrbitNotificationManager
import com.example.core.telemetry.OrbitCrashReporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class OrbitApplication : Application(), Configuration.Provider, ImageLoaderFactory {

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        OrbitCrashReporter.install(this)
        OrbitNotificationManager.ensureChannels(this)
        container = AppContainer(this)
        appScope.launch {
            container.schedulePeriodicMaintenance()
        }
        appScope.launch {
            container.preferencesDataStore.preferencesFlow
                .map { it.dohProvider }
                .distinctUntilChanged()
                .collectLatest { dohProvider ->
                    NetworkClientFactory.setDohProvider(dohProvider)
                }
        }
        appScope.launch {
            container.preferencesDataStore.preferencesFlow
                .map { it.siteUnblockMode }
                .distinctUntilChanged()
                .collectLatest { mode ->
                    NetworkClientFactory.setSiteUnblockMode(mode)
                }
        }
        appScope.launch {
            container.shieldRepository.ensureInitializedAndCompile()
            container.shieldRepository.schedulePeriodicSync()
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { NetworkClientFactory.sharedOkHttpClient }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("orbit_image_cache"))
                    .maxSizeBytes(24L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(true)
            .build()
    }
}
