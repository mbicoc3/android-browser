package com.example

import android.content.Intent
import android.os.Bundle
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
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.WebCommand
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitWebViewPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val webViewPool by lazy {
        val container = (application as OrbitApplication).container
        OrbitWebViewPool(
            contentBlocker = container.filterEngine,
            passwordCoordinator = container.browserPasswordCoordinator
        )
    }
    private lateinit var browserViewModel: BrowserViewModel
    private var externalOpenRequestId by mutableIntStateOf(0)
    private var pendingNavigateRoute by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContainer = (application as OrbitApplication).container
        browserViewModel = ViewModelProvider(
            this,
            appContainer.browserViewModelFactory()
        )[BrowserViewModel::class.java]

        if (savedInstanceState == null) {
            handleIncomingIntent(intent, popToBrowser = false)
        }

        setContent {
            val navController = rememberNavController()
            val uiState by browserViewModel.uiState.collectAsStateWithLifecycle()
            val memoryStats by webViewPool.memoryStats.collectAsStateWithLifecycle()
            val isIncognito = uiState.activeTab?.isIncognito == true

            LaunchedEffect(uiState.preferences.tabPreviewEnabled) {
                if (!uiState.preferences.tabPreviewEnabled) {
                    webViewPool.clearPreviews()
                }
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
                            webViewPool.hibernateTab(command.tabId, capturePreview = capture)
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
                webViewPool.onActiveTabChanged(
                    newActiveTabId = uiState.activeTabId,
                    isActiveTabStartPage = isActiveStartPage
                )
                val evictedIds = webViewPool.enforcePoolLimit(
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
                    webViewPool = webViewPool,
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
            webViewPool.onAppForegrounded(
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
        val hibernatedIds = webViewPool.onTrimMemory(level = level, activeTabId = activeId)
        if (hibernatedIds.isNotEmpty() && ::browserViewModel.isInitialized) {
            browserViewModel.markTabsSleeping(hibernatedIds)
        }
    }

    override fun onStop() {
        super.onStop()
        webViewPool.onAppBackgrounded()
        if (!isChangingConfigurations) {
            (application as OrbitApplication).container.localVaultRepository.onAppBackgrounded()
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            val appContainer = (application as OrbitApplication).container
            CoroutineScope(Dispatchers.IO).launch {
                val prefs = appContainer.preferencesDataStore.preferencesFlow.first()
                if (prefs.clearHistoryOnExit) {
                    appContainer.historyRepository.clearAll()
                }
            }
        }
        webViewPool.destroyAll()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_NAVIGATE_ROUTE = "orbit_navigate_route"
    }
}
