package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (OrbitMediaPipController.isValidPipActionIntent(intent)) {
                OrbitMediaPipController.togglePlayPause()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        registerPipReceiverIfNeeded()

        val appContainer = (application as OrbitApplication).container
        browserViewModel = ViewModelProvider(
            this,
            appContainer.browserViewModelFactory()
        )[BrowserViewModel::class.java]

        removeTrackerListener = OrbitCompanionBridge.addTrackerBlockedListener { pageUrl ->
            val targetTabId = sessionPool.findTabIdForUrl(pageUrl) ?: return@addTrackerBlockedListener
            runOnUiThread {
                if (::browserViewModel.isInitialized) {
                    browserViewModel.onTrackerBlocked(targetTabId)
                }
            }
        }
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

        setContent {
            val navController = rememberNavController()
            val uiState by browserViewModel.uiState.collectAsStateWithLifecycle()
            val memoryStats by sessionPool.memoryStats.collectAsStateWithLifecycle()
            val mediaPipState by OrbitMediaPipController.state.collectAsStateWithLifecycle()
            val isIncognito = uiState.activeTab?.isIncognito == true

            LaunchedEffect(
                mediaPipState.canEnterPip,
                mediaPipState.isPlaying,
                mediaPipState.aspectWidth,
                mediaPipState.aspectHeight
            ) {
                if (OrbitMediaPipController.isPipSupported(this@MainActivity)) {
                    runCatching {
                        setPictureInPictureParams(
                            OrbitMediaPipController.buildPipParams(this@MainActivity, mediaPipState)
                        )
                    }
                }
            }

            LaunchedEffect(uiState.preferences.tabPreviewEnabled) {
                if (!uiState.preferences.tabPreviewEnabled) {
                    sessionPool.clearPreviews()
                }
            }

            LaunchedEffect(
                uiState.preferences.blockTrackers,
                uiState.preferences.dohProvider,
                uiState.preferences.siteUnblockMode,
                uiState.preferences.javaScriptEnabled,
                uiState.preferences.forceDarkWeb,
                uiState.preferences.cosmeticFilteringEnabled,
                uiState.preferences.systemAutofillEnabled,
                uiState.preferences.systemAutofillInPrivateTabs,
                uiState.preferences.browserAutofillMode
            ) {
                sessionPool.applyGlobalPreferences(uiState.preferences)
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

            LaunchedEffect(
                uiState.activeTabId,
                uiState.activeTab?.url,
                uiState.tabs.size,
                memoryStats.liveWebViewCount,
                uiState.preferences.ramSaverEnabled,
                uiState.preferences.ramSaverLevel
            ) {
                val isActiveStartPage = uiState.activeTab?.let { UrlUtils.isStartPage(it.url) } == true
                sessionPool.onActiveTabChanged(
                    newActiveTabId = uiState.activeTabId,
                    isActiveTabStartPage = isActiveStartPage
                )
                val evictedIds = sessionPool.enforcePoolLimit(
                    activeTabId = uiState.activeTabId,
                    tabs = uiState.tabs,
                    preferences = uiState.preferences
                )
                if (evictedIds.isNotEmpty()) {
                    browserViewModel.markTabsSleeping(evictedIds)
                }
            }

            OrbitBrowserTheme(
                themeMode = uiState.preferences.themeMode,
                isIncognito = isIncognito
            ) {
                OrbitNavHost(
                    navController = navController,
                    container = appContainer,
                    browserViewModel = browserViewModel,
                    tabsStateProvider = { uiState.tabs to uiState.activeTabId },
                    sessionPool = sessionPool,
                    externalOpenRequestId = externalOpenRequestId,
                    pendingNavigateRoute = pendingNavigateRoute,
                    onConsumedNavigateRoute = { pendingNavigateRoute = null }
                )
            }
        }

        if (!Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            Looper.myQueue().addIdleHandler {
                if (!isDestroyed && !isFinishing) {
                    runCatching {
                        val prefs = if (::browserViewModel.isInitialized) {
                            browserViewModel.uiState.value.preferences
                        } else {
                            BrowserPreferences()
                        }
                        val runtime = GeckoRuntimeManager.getOrCreate(applicationContext, prefs)
                        appContainer.extensionManager.attachRuntimeDelegates(runtime)
                    }
                }
                false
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
            val dataUrl = intent.dataString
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
        GeckoRuntimeManager.setSessionExtensionHost(null)
        val extManager = (application as OrbitApplication).container.extensionManager
        extManager.onOpenUrlInNewTab = null
        extManager.onCreateTabSessionForExtension = null
        extManager.onNavigateTabById = null
        extManager.onSelectTabById = null
        extManager.onCloseTabById = null
        if (isFinishing) {
            val appContainer = (application as OrbitApplication).container
            CoroutineScope(Dispatchers.IO).launch {
                val prefs = appContainer.preferencesDataStore.preferencesFlow.first()
                if (prefs.clearHistoryOnExit) {
                    appContainer.historyRepository.clearAll()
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
