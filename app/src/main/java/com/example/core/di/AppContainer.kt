package com.example.core.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.room.withTransaction
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.network.FaviconExtractor
import com.example.core.network.NetworkClientFactory
import com.example.core.security.KeystoreCryptoManager
import com.example.core.worker.MaintenanceWorker
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.bookmarks.viewmodel.BookmarksViewModel
import com.example.feature.browser.repository.BrowserRepository
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.collections.repository.ImageCollectionRepository
import com.example.feature.collections.scraper.DeepImageScraper
import com.example.feature.collections.viewmodel.ImageCollectionsViewModel
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.downloads.viewmodel.DownloadsViewModel
import com.example.feature.extensions.engine.GeckoExtensionManager
import com.example.feature.extensions.viewmodel.ExtensionsViewModel
import com.example.feature.history.repository.HistoryRepository
import com.example.feature.history.viewmodel.HistoryViewModel
import com.example.feature.imageexport.DefaultImageExportPlugin
import com.example.feature.imageexport.ImageExportFeature
import com.example.feature.imageexport.ImageExportRegistry
import com.example.feature.media.DefaultMediaDownloader
import com.example.feature.media.MediaDownloaderFeature
import com.example.feature.media.MediaDownloaderRegistry
import com.example.feature.offline.repository.OfflinePagesRepository
import com.example.feature.offline.viewmodel.OfflinePagesViewModel
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.provider.CredentialCoordinator
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import com.example.feature.passwords.viewmodel.PasswordsViewModel
import com.example.feature.sandbox.repository.SandboxRepository
import com.example.feature.sandbox.viewmodel.SandboxesViewModel
import com.example.feature.settings.viewmodel.SettingsViewModel
import com.example.feature.shield.engine.OrbitFilterEngine
import com.example.feature.shield.repository.ShieldRepository
import com.example.feature.shield.viewmodel.ShieldViewModel
import com.example.feature.snapshots.repository.SessionSnapshotRepository
import com.example.feature.snapshots.viewmodel.SessionSnapshotsViewModel
import com.example.feature.sitedata.engine.GeckoSiteDataExecutor
import com.example.feature.sitedata.repository.SiteDataRepository
import com.example.feature.sitedata.viewmodel.SiteDataViewModel
import com.example.feature.vault.repository.VaultRepository
import com.example.feature.vault.viewmodel.VaultViewModel
import java.util.concurrent.TimeUnit

/**
 * Lightweight manual dependency container providing singletons and ViewModel factories
 * with zero reflection or code-gen overhead.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val database: OrbitDatabase by lazy { OrbitDatabase.getInstance(appContext) }
    val preferencesDataStore: BrowserPreferencesDataStore by lazy {
        BrowserPreferencesDataStore(appContext)
    }
    val cryptoManager: KeystoreCryptoManager by lazy { KeystoreCryptoManager() }
    val workManager: WorkManager by lazy { WorkManager.getInstance(appContext) }

    private val okHttpClient: okhttp3.OkHttpClient
        get() = NetworkClientFactory.sharedOkHttpClient
    private val moshi: com.squareup.moshi.Moshi
        get() = NetworkClientFactory.sharedMoshi
    private val suggestionApi by lazy {
        NetworkClientFactory.createSearchSuggestionApi(okHttpClient, moshi)
    }
    private val filterListApi by lazy {
        NetworkClientFactory.createFilterListApi(okHttpClient)
    }

    val filterEngine: OrbitFilterEngine by lazy { OrbitFilterEngine() }

    val shieldRepository: ShieldRepository by lazy {
        ShieldRepository(
            appContext = appContext,
            filterListDao = database.filterListDao(),
            filterRuleDao = database.filterRuleDao(),
            filterListApi = filterListApi,
            filterEngine = filterEngine,
            preferencesDataStore = preferencesDataStore,
            workManager = workManager
        )
    }

    val bookmarkRepository: BookmarkRepository by lazy {
        BookmarkRepository(database.bookmarkDao())
    }
    val imageCollectionRepository: ImageCollectionRepository by lazy {
        ImageCollectionRepository(database.imageCollectionDao())
    }
    val deepImageScraper: DeepImageScraper by lazy {
        DeepImageScraper(okHttpClient)
    }
    val sessionSnapshotRepository: SessionSnapshotRepository by lazy {
        SessionSnapshotRepository(database.sessionSnapshotDao(), moshi)
    }
    val historyRepository: HistoryRepository by lazy {
        HistoryRepository(database.historyDao())
    }
    val offlinePagesRepository: OfflinePagesRepository by lazy {
        OfflinePagesRepository(appContext, database.offlinePageDao())
    }
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(
            appContext = appContext,
            downloadDao = database.downloadDao(),
            workManager = workManager,
            preferencesDataStore = preferencesDataStore
        )
    }
    val vaultRepository: VaultRepository by lazy {
        VaultRepository(database.vaultNoteDao(), cryptoManager)
    }
    val vaultBiometricHelper: VaultBiometricKeystoreHelper by lazy {
        VaultBiometricKeystoreHelper()
    }
    val localVaultRepository: LocalVaultRepository by lazy {
        LocalVaultRepository(
            appContext = appContext,
            dao = database.passwordVaultDao(),
            biometricHelper = vaultBiometricHelper
        )
    }
    val protonPassIntegration: ProtonPassIntegration by lazy {
        ProtonPassIntegration(appContext)
    }
    val credentialCoordinator: CredentialCoordinator by lazy {
        CredentialCoordinator(
            localVaultRepository = localVaultRepository,
            protonPassIntegration = protonPassIntegration
        )
    }
    val browserPasswordCoordinator: BrowserPasswordCoordinator by lazy {
        BrowserPasswordCoordinator(
            localVaultRepository = localVaultRepository,
            coordinator = credentialCoordinator
        )
    }
    val siteDataExecutor: GeckoSiteDataExecutor by lazy {
        GeckoSiteDataExecutor()
    }
    val siteDataRepository: SiteDataRepository by lazy {
        SiteDataRepository(
            appContext = appContext,
            siteRecordDao = database.siteRecordDao(),
            historyDao = database.historyDao(),
            browserTabDao = database.browserTabDao(),
            executor = siteDataExecutor
        )
    }
    val sandboxRepository: SandboxRepository by lazy {
        SandboxRepository(
            appContext = appContext,
            sandboxDao = database.sandboxDao(),
            browserTabDao = database.browserTabDao(),
            runInTransaction = { block -> database.withTransaction { block() } }
        )
    }
    val faviconExtractor: FaviconExtractor by lazy {
        FaviconExtractor(okHttpClient)
    }

    val browserRepository: BrowserRepository by lazy {
        BrowserRepository(
            appContext = appContext,
            tabDao = database.browserTabDao(),
            speedDialDao = database.speedDialDao(),
            siteRecordDao = database.siteRecordDao(),
            bookmarkRepository = bookmarkRepository,
            historyRepository = historyRepository,
            downloadRepository = downloadRepository,
            preferencesDataStore = preferencesDataStore,
            suggestionApi = suggestionApi,
            faviconExtractor = faviconExtractor,
            tabGroupDao = database.tabGroupDao(),
            runInTransaction = { block -> database.withTransaction { block() } }
        )
    }

    fun schedulePeriodicMaintenance() {
        val request = PeriodicWorkRequestBuilder<MaintenanceWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(1, TimeUnit.HOURS)
            .build()
        workManager.enqueueUniquePeriodicWork(
            MaintenanceWorker.UNIQUE_PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    val siteUnblockManager: com.example.core.network.OrbitSiteUnblockManager
        get() = NetworkClientFactory.siteUnblockManager

    val extensionManager: GeckoExtensionManager by lazy {
        GeckoExtensionManager(
            context = appContext,
            historyRepositoryProvider = { historyRepository },
            downloadRepositoryProvider = { downloadRepository }
        )
    }

    // Standalone, easily removable/swappable Best-Quality Media Detector + Downloader module.
    val mediaDownloader: MediaDownloaderFeature? by lazy {
        MediaDownloaderRegistry.resolve {
            DefaultMediaDownloader(
                appContext = appContext,
                okHttpClient = okHttpClient,
                downloadRepository = downloadRepository
            )
        }
    }

    // Standalone, easily removable/swappable Image Convert & Resize preset plugin.
    val imageExporter: ImageExportFeature? by lazy {
        ImageExportRegistry.resolve {
            DefaultImageExportPlugin(
                appContext = appContext,
                okHttpClient = okHttpClient
            )
        }
    }

    fun browserViewModelFactory(): ViewModelProvider.Factory = factory {
        BrowserViewModel(browserRepository, sandboxRepository, siteUnblockManager)
    }

    fun sandboxesViewModelFactory(): ViewModelProvider.Factory = factory {
        SandboxesViewModel(sandboxRepository)
    }

    fun bookmarksViewModelFactory(): ViewModelProvider.Factory = factory {
        BookmarksViewModel(bookmarkRepository)
    }

    fun imageCollectionsViewModelFactory(
        initialScrapeUrl: String? = null
    ): ViewModelProvider.Factory = factory {
        ImageCollectionsViewModel(
            repository = imageCollectionRepository,
            deepImageScraper = deepImageScraper,
            initialScrapeUrl = initialScrapeUrl
        )
    }

    fun historyViewModelFactory(): ViewModelProvider.Factory = factory {
        HistoryViewModel(historyRepository)
    }

    fun offlinePagesViewModelFactory(): ViewModelProvider.Factory = factory {
        OfflinePagesViewModel(offlinePagesRepository)
    }

    fun downloadsViewModelFactory(): ViewModelProvider.Factory = factory {
        DownloadsViewModel(downloadRepository)
    }

    fun vaultViewModelFactory(): ViewModelProvider.Factory = factory {
        VaultViewModel(vaultRepository)
    }

    fun passwordsViewModelFactory(): ViewModelProvider.Factory = factory {
        PasswordsViewModel(
            appContext = appContext,
            localVaultRepository = localVaultRepository,
            protonPassIntegration = protonPassIntegration,
            okHttpClient = okHttpClient
        )
    }

    fun settingsViewModelFactory(): ViewModelProvider.Factory = factory {
        SettingsViewModel(appContext, preferencesDataStore, workManager, siteUnblockManager)
    }

    fun shieldViewModelFactory(): ViewModelProvider.Factory = factory {
        ShieldViewModel(shieldRepository)
    }

    fun sessionSnapshotsViewModelFactory(): ViewModelProvider.Factory = factory {
        SessionSnapshotsViewModel(sessionSnapshotRepository)
    }

    fun siteDataViewModelFactory(
        sessionPool: OrbitSessionPool,
        initialOrigin: String?
    ): ViewModelProvider.Factory = factory {
        SiteDataViewModel(
            repository = siteDataRepository,
            sessionPool = sessionPool,
            initialOrigin = initialOrigin
        )
    }

    fun extensionsViewModelFactory(): ViewModelProvider.Factory = factory {
        ExtensionsViewModel(extensionManager)
    }

    private inline fun <reified VM : ViewModel> factory(
        crossinline creator: () -> VM
    ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = creator() as T
    }
}
