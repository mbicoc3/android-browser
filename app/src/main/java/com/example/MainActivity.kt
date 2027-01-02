package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.navigation.compose.rememberNavController
import com.example.app.OrbitNavHost
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.GeckoRuntimeManager
import com.example.core.webengine.OrbitCompanionBridge
import com.example.core.webengine.OrbitMediaPipController
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.viewmodel.BrowserViewModel
import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicInteger

internal object MainActivityHostRegistry {
    private val nextToken = AtomicInteger(0)

    @Volatile
    private var activeToken: Int = 0

    fun claim(): Int = synchronized(this) {
        val token = nextToken.incrementAndGet()
        activeToken = token
        token
    }

    fun release(token: Int): Boolean = synchronized(this) {
        if (token == 0 || activeToken != token) return false
        activeToken = 0
        true
    }
}

class MainActivity : FragmentActivity() {

    private val sessionPool by lazy {
        val container = (application as OrbitApplication).container
        OrbitSessionPool(
            contentBlocker = container.filterEngine,
            passwordCoordinator = container.browserPasswordCoordinator
        )
    }
    private lateinit var browserViewModel: BrowserViewModel
    private var removeTrackerListener: (() -> Unit)? = null
    private var removeRuntimeListener: (() -> Unit)? = null
    private var externalOpenRequestId by mutableIntStateOf(0)
    private var pendingNavigateRoute by mutableStateOf<String?>(null)
    private var pipReceiverRegistered = false
    private var hostToken = 0
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (OrbitMediaPipController.isValidPipActionIntent(intent)) {
                OrbitMediaPipController.togglePlayPause()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        registerPipReceiverIfNeeded()

        val appContainer = (application as OrbitApplication).container
        browserViewModel = ViewModelProvider(
            this,
            appContainer.browserViewModelFactory()
        )[BrowserViewModel::class.java]

        removeTrackerListener = OrbitCompanionBridge.addTrackerBlockedBatchListener { pageUrl, count ->
            val targetTabId = sessionPool.findTabIdForUrl(pageUrl) ?: return@addTrackerBlockedBatchListener
            runOnUiThread {
                if (::browserViewModel.isInitialized) {
                    browserViewModel.onTrackerBlockedBatch(targetTabId, count)
                }
            }
        }
        hostToken = MainActivityHostRegistry.claim()
        GeckoRuntimeManager.setSessionExtensionHost(appContainer.extensionManager)
        appContainer.extensionManager.onOpenUrlInNewTab = { url ->
            runOnUiThread {
                if (::browserViewModel.isInitialized) {
                    browserViewModel.openUrlInNewTab(url)
                    externalOpenRequestId++
                }
            }
        }
        appContainer.extensionManager.onCreateTabSessionForExtension = { url, selectActive, isIncognito ->
            if (!::browserViewModel.isInitialized) {
                null
            } else {
                val createdTab = browserViewModel.openExtensionCreatedTab(
                    url = url,
                    selectTab = selectActive,
                    isIncognito = isIncognito
                )
                val initialUrl = url.takeIf { !UrlUtils.isStartPage(it) }
                val deferredSession = sessionPool.createDeferredExtensionTabSession(
                    context = this,
                    tab = createdTab,
                    preferences = browserViewModel.uiState.value.preferences,
                    callbacks = browserViewModel,
                    initialDispatchedUrl = initialUrl
                )
                if (selectActive) {
                    externalOpenRequestId++
                }
                deferredSession
            }
        }
        appContainer.extensionManager.onNavigateTabById = { tabId, url ->
            if (!::browserViewModel.isInitialized) {
                false
            } else {
                val session = sessionPool.getSessionIfPresent(tabId)
                if (session != null) {
                    val prepared = browserViewModel.prepareExtensionTabNavigation(tabId, url)
                    if (prepared) {
                        session.loadUrl(url)
                    }
                    prepared
                } else {
                    browserViewModel.loadUrlInTab(tabId, url)
                }
            }
        }
        appContainer.extensionManager.onSelectTabById = { tabId ->
            runOnUiThread {
                if (::browserViewModel.isInitialized) {
                    browserViewModel.selectTab(tabId)
                    externalOpenRequestId++
                }
            }
        }
        appContainer.extensionManager.onCloseTabById = { tabId ->
            runOnUiThread {
                if (::browserViewModel.isInitialized) {
                    browserViewModel.closeTab(tabId)
                }
            }
            true
        }
        removeRuntimeListener = GeckoRuntimeManager.addRuntimeReadyListener { runtime ->
            appContainer.extensionManager.attachRuntimeDelegates(runtime)
        }

        if (savedInstanceState == null) {
            handleIncomingIntent(intent, popToBrowser = false)
        }

        val initialUi = browserViewModel.uiState.value
        val initialRuntimePrefsKey = initialUi.preferences.let { p ->
            listOf(
                p.blockTrackers,
                p.dohProvider,
                p.siteUnblockMode,
                p.javaScriptEnabled,
                p.forceDarkWeb,
                p.cosmeticFilteringEnabled,
                p.systemAutofillEnabled,
                p.systemAutofillInPrivateTabs,
                p.browserAutofillMode
            )
        }
        val initialPoolSyncKey = initialUi.let { state ->
            val active = state.activeTab
            Triple(
                active?.id to (active?.let { UrlUtils.isStartPage(it.url) } == true),
                state.tabs.size,
                state.preferences.ramSaverEnabled to state.preferences.ramSaverLevel
            )
        }
        val initialThemeMode = initialUi.preferences.themeMode
        val initialIsIncognito = initialUi.activeTab?.isIncognito == true
        val initialTabPreviewEnabled = initialUi.preferences.tabPreviewEnabled
        val initialLiveWebViewCount = sessionPool.memoryStats.value.liveWebViewCount

        setContent {
            val navController = rememberNavController()
            val themeMode by remember(browserViewModel) {
                browserViewModel.uiState
                    .map { it.preferences.themeMode }
                    .distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialThemeMode)
            val isIncognito by remember(browserViewModel) {
                browserViewModel.uiState
                    .map { it.activeTab?.isIncognito == true }
                    .distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialIsIncognito)
            val tabPreviewEnabled by remember(browserViewModel) {
                browserViewModel.uiState
                    .map { it.preferences.tabPreviewEnabled }
                    .distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialTabPreviewEnabled)
            val runtimePrefsKey by remember(browserViewModel) {
                browserViewModel.uiState
                    .map { state ->
                        val p = state.preferences
                        listOf(
                            p.blockTrackers,
                            p.dohProvider,
                            p.siteUnblockMode,
                            p.javaScriptEnabled,
                            p.forceDarkWeb,
                            p.cosmeticFilteringEnabled,
                            p.systemAutofillEnabled,
                            p.systemAutofillInPrivateTabs,
                            p.browserAutofillMode
                        )
                    }
                    .distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialRuntimePrefsKey)
            val poolSyncKey by remember(browserViewModel) {
                browserViewModel.uiState
                    .map { state ->
                        val active = state.activeTab
                        Triple(
                            active?.id to (active?.let { UrlUtils.isStartPage(it.url) } == true),
                            state.tabs.size,
                            state.preferences.ramSaverEnabled to state.preferences.ramSaverLevel
                        )
                    }
                    .distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialPoolSyncKey)
            val hasPrefsLoaded by browserViewModel.hasPreferencesLoaded.collectAsStateWithLifecycle()
            val liveWebViewCount by remember(sessionPool) {
                sessionPool.memoryStats
                    .map { it.liveWebViewCount }
                    .distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialLiveWebViewCount)
            val mediaPipState by OrbitMediaPipController.state.collectAsStateWithLifecycle()

            LaunchedEffect(hasPrefsLoaded) {
                if (hasPrefsLoaded && !Build.FINGERPRINT.equals("robolectric", ignoreCase = true) && !isDestroyed && !isFinishing) {
                    runCatching {
                        val prefs = browserViewModel.uiState.value.preferences
                        val runtime = GeckoRuntimeManager.getOrCreate(applicationContext, prefs)
                        appContainer.extensionManager.attachRuntimeDelegates(runtime)
                    }
                }
            }

            LaunchedEffect(
                mediaPipState.canEnterPip,
                mediaPipState.isPlaying,
                mediaPipState.aspectWidth,
                mediaPipState.aspectHeight,
                mediaPipState.title,
                mediaPipState.artist
            ) {
                if (OrbitMediaPipController.isPipSupported(this@MainActivity) && !isDestroyed && !isFinishing) {
                    runCatching {
                        setPictureInPictureParams(
                            OrbitMediaPipController.buildPipParams(this@MainActivity, mediaPipState)
                        )
                    }
                }
            }

            LaunchedEffect(tabPreviewEnabled) {
                if (!tabPreviewEnabled) {
                    sessionPool.clearPreviews()
                }
            }

            LaunchedEffect(runtimePrefsKey) {
                sessionPool.applyGlobalPreferences(browserViewModel.uiState.value.preferences)
            }

            LaunchedEffect(browserViewModel) {
                browserViewModel.webCommands.collect { command ->
                    if (command is WebCommand.HibernateTab) {
                        val snapshot = browserViewModel.uiState.value
                        val targetTab = snapshot.tabs.firstOrNull { it.id == command.tabId }
                        val shouldHibernate = targetTab == null ||
                            targetTab.id != snapshot.activeTabId ||
                            targetTab.isSleeping ||
                            UrlUtils.isStartPage(targetTab.url)
                        if (shouldHibernate) {
                            val capture = snapshot.preferences.tabPreviewEnabled
                            sessionPool.hibernateTab(command.tabId, capturePreview = capture)
                        }
                    }
                }
            }

            LaunchedEffect(poolSyncKey, liveWebViewCount) {
                val snapshot = browserViewModel.uiState.value
                val isActiveStartPage = snapshot.activeTab?.let { UrlUtils.isStartPage(it.url) } == true
                sessionPool.onActiveTabChanged(
                    newActiveTabId = snapshot.activeTabId,
                    isActiveTabStartPage = isActiveStartPage
                )
                val evictedIds = sessionPool.enforcePoolLimit(
                    activeTabId = snapshot.activeTabId,
                    tabs = snapshot.tabs,
                    preferences = snapshot.preferences
                )
                if (evictedIds.isNotEmpty()) {
                    browserViewModel.markTabsSleeping(evictedIds)
                }
            }

            OrbitBrowserTheme(
                themeMode = themeMode,
                isIncognito = isIncognito
            ) {
                OrbitNavHost(
                    navController = navController,
                    container = appContainer,
                    browserViewModel = browserViewModel,
                    tabsStateProvider = {
                        val current = browserViewModel.uiState.value
                        current.tabs to current.activeTabId
                    },
                    sessionPool = sessionPool,
                    externalOpenRequestId = externalOpenRequestId,
                    pendingNavigateRoute = pendingNavigateRoute,
                    onConsumedNavigateRoute = { pendingNavigateRoute = null }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::browserViewModel.isInitialized) {
            val activeTab = browserViewModel.uiState.value.activeTab
            val isActiveStartPage = activeTab?.let { UrlUtils.isStartPage(it.url) } == true
            sessionPool.onAppForegrounded(
                activeTabId = activeTab?.id,
                isActiveTabStartPage = isActiveStartPage
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent, popToBrowser = true)
    }

    private fun handleIncomingIntent(intent: Intent?, popToBrowser: Boolean) {
        val route = intent?.getStringExtra(EXTRA_NAVIGATE_ROUTE)
        if (!route.isNullOrBlank()) {
            pendingNavigateRoute = route
            return
        }
        if (intent?.action == Intent.ACTION_VIEW) {
            val dataUri = intent.data
            val dataUrl = intent.dataString
            val isXpiMime = intent.type.equals("application/x-xpinstall", ignoreCase = true)
            val isXpiPath = dataUrl?.substringBefore('?')?.endsWith(".xpi", ignoreCase = true) == true
            if (dataUri != null && (isXpiMime || isXpiPath)) {
                val scheme = dataUri.scheme?.lowercase().orEmpty()
                val extManager = (application as OrbitApplication).container.extensionManager
                if (scheme == "content" || scheme == "file") {
                    extManager.installFromContentUri(dataUri)
                    pendingNavigateRoute = com.example.core.navigation.BrowserRoutes.EXTENSIONS
                    return
                } else if (!dataUrl.isNullOrBlank()) {
                    extManager.installFromUrl(dataUrl)
                    pendingNavigateRoute = com.example.core.navigation.BrowserRoutes.EXTENSIONS
                    return
                }
            }
            if (!dataUrl.isNullOrBlank()) {
                browserViewModel.openUrlInNewTab(dataUrl)
                if (popToBrowser) {
                    externalOpenRequestId++
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val activeId = if (::browserViewModel.isInitialized) {
            browserViewModel.uiState.value.activeTabId
        } else null
        val hibernatedIds = sessionPool.onTrimMemory(level = level, activeTabId = activeId)
        if (hibernatedIds.isNotEmpty() && ::browserViewModel.isInitialized) {
            browserViewModel.markTabsSleeping(hibernatedIds)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        val pipState = OrbitMediaPipController.state.value
        if (pipState.canEnterPip &&
            !isInPictureInPictureMode &&
            OrbitMediaPipController.isPipSupported(this)
        ) {
            runCatching {
                enterPictureInPictureMode(OrbitMediaPipController.buildPipParams(this, pipState))
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        OrbitMediaPipController.setInPipMode(isInPictureInPictureMode)
    }

    private fun registerPipReceiverIfNeeded() {
        if (pipReceiverRegistered) return
        val filter = IntentFilter(OrbitMediaPipController.ACTION_PIP_PLAY_PAUSE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            // API 26-32 avoids ContextCompat's DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION crash;
            // broadcasts are authenticated via OrbitMediaPipController's per-process nonce.
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(pipActionReceiver, filter)
        }
        pipReceiverRegistered = true
    }

    override fun onStop() {
        super.onStop()
        sessionPool.onAppBackgrounded()
        if (!isChangingConfigurations) {
            (application as OrbitApplication).container.localVaultRepository.onAppBackgrounded()
        }
    }

    override fun onDestroy() {
        if (pipReceiverRegistered) {
            runCatching { unregisterReceiver(pipActionReceiver) }
            pipReceiverRegistered = false
        }
        if (!isChangingConfigurations) {
            OrbitMediaPipController.reset()
        }
        removeTrackerListener?.invoke()
        removeTrackerListener = null
        removeRuntimeListener?.invoke()
        removeRuntimeListener = null
        val isActiveOwner = MainActivityHostRegistry.release(hostToken)
        hostToken = 0
        if (isActiveOwner) {
            GeckoRuntimeManager.setSessionExtensionHost(null)
            val extManager = (application as OrbitApplication).container.extensionManager
            extManager.onOpenUrlInNewTab = null
            extManager.onCreateTabSessionForExtension = null
            extManager.onNavigateTabById = null
            extManager.onSelectTabById = null
            extManager.onCloseTabById = null
            if (isFinishing && !isChangingConfigurations) {
                val app = application as OrbitApplication
                val appContainer = app.container
                app.launchBackgroundTask("clear_history_on_exit") {
                    val prefs = appContainer.preferencesDataStore.preferencesFlow.first()
                    if (prefs.clearHistoryOnExit) {
                        appContainer.historyRepository.clearAll()
                    }
                }
            }
        }
        sessionPool.destroyAll()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_NAVIGATE_ROUTE = "orbit_navigate_route"
    }
}
