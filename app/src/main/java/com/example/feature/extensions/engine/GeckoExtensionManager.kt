package com.example.feature.extensions.engine

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.example.core.common.UrlUtils
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoRuntimeManager
import com.example.core.webengine.GeckoSessionExtensionHost
import com.example.core.webengine.OrbitCompanionBridge
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.extensions.model.ExtensionPopupState
import com.example.feature.extensions.model.ExtensionsUiState
import com.example.feature.history.repository.HistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages GeckoView [WebExtension] lifecycle: AMO store & local `.xpi` installation,
 * enable/disable toggles, private-browsing permissions, permission confirmation dialogs,
 * tab-scoped action popups/badges, and opening/updating/closing extension tabs inside Orbit.
 */
class GeckoExtensionManager(
    context: Context,
    private val historyRepositoryProvider: () -> HistoryRepository? = { null },
    private val downloadRepositoryProvider: () -> DownloadRepository? = { null }
) : GeckoSessionExtensionHost {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow(ExtensionsUiState())
    val uiState: StateFlow<ExtensionsUiState> = _uiState.asStateFlow()

    private val extensionObjects = ConcurrentHashMap<String, WebExtension>()
    private val boundExtensionIdentities = ConcurrentHashMap<String, Int>()
    private val refreshInFlight = AtomicBoolean(false)
    private val refreshQueued = AtomicBoolean(false)
    private val pendingRefreshRunnable = Runnable { refreshExtensions() }
    private val iconStore = ExtensionIconStore(parentScope = scope)
    private val popupChromeHandlersRef = AtomicReference<EngineChromeUiHandlers?>(null)
    private val promptCoordinator = ExtensionPermissionPromptCoordinator(
        onShowPrompt = { prompt -> _uiState.update { it.copy(pendingPrompt = prompt) } },
        onDismissPrompt = { requestId ->
            _uiState.update { state ->
                if (state.pendingPrompt?.requestId == requestId) state.copy(pendingPrompt = null) else state
            }
        }
    )

    @Volatile
    var onOpenUrlInNewTab: ((String) -> Unit)? = null

    @Volatile
    var onCreateTabSessionForExtension: ((url: String, selectActive: Boolean, isIncognito: Boolean) -> GeckoSession?)? = null

    @Volatile
    var onNavigateTabById: ((String, String) -> Boolean)? = null

    @Volatile
    var onSelectTabById: ((String) -> Unit)? = null

    @Volatile
    var onCloseTabById: ((String) -> Boolean)? = null

    @Volatile
    var onDownloadFromExtension: ((EngineDownloadRequest) -> Unit)? = null

    private val downloadDelegate: WebExtension.DownloadDelegate by lazy {
        ExtensionBrowsingDataAndDownloadHelper.buildDownloadDelegate { req ->
            val repo = downloadRepositoryProvider()
                ?: return@buildDownloadDelegate GeckoResult.fromException(IllegalStateException("Downloads unavailable"))
            ExtensionBrowsingDataAndDownloadHelper.runEnqueueDownloadOnScope(scope, mainHandler, req, repo)
        }
    }

    private val browsingDataDelegate: WebExtension.BrowsingDataDelegate by lazy {
        ExtensionBrowsingDataAndDownloadHelper.buildBrowsingDataDelegate(
            scope = scope,
            historyRepositoryProvider = historyRepositoryProvider,
            downloadRepositoryProvider = downloadRepositoryProvider
        )
    }

    private val sessionCoordinator = ExtensionSessionCoordinator(
        mainHandler = mainHandler,
        onStateChanged = ::rebuildExtensionUiList,
        onOpenPopup = ::openPopupSession,
        onTogglePopup = ::togglePopupSession,
        onNavigateTabById = { tabId, url -> onNavigateTabById?.invoke(tabId, url) == true },
        onSelectTabById = { tabId -> onSelectTabById?.invoke(tabId) },
        onCloseTabById = { tabId -> onCloseTabById?.invoke(tabId) == true }
    )

    private var delegatesAttached = false

    override fun registerSession(tabId: String, geckoSession: GeckoSession, isActive: Boolean) {
        sessionCoordinator.registerSession(
            tabId = tabId,
            geckoSession = geckoSession,
            isActive = isActive,
            installedExtensions = extensionObjects.values.toList()
        )
    }

    override fun onSessionActiveChanged(tabId: String, geckoSession: GeckoSession, isActive: Boolean) {
        sessionCoordinator.onSessionActiveChanged(tabId, geckoSession, isActive)
    }

    override fun unregisterSession(tabId: String, geckoSession: GeckoSession) {
        sessionCoordinator.unregisterSession(tabId, geckoSession)
    }

    fun attachRuntimeDelegates(runtime: GeckoRuntime) {
        GeckoRuntimeManager.setSessionExtensionHost(this)
        if (delegatesAttached) return
        delegatesAttached = true
        ExtensionRuntimeDelegateBinder.attachControllerDelegates(
            controller = runtime.webExtensionController,
            mainHandler = mainHandler,
            promptCoordinator = promptCoordinator,
            onInstalling = { label ->
                _uiState.update { state ->
                    val nextMsg = "Installing $label…"
                    state.copy(isInstalling = true, statusMessage = if (state.statusMessage == nextMsg) state.statusMessage else nextMsg)
                }
            },
            onInstalled = { label ->
                postStatusMessage("Installed $label", clearInstalling = true)
                scheduleRefresh(delayMs = 150L)
            },
            onInstallFailed = { installException ->
                postStatusMessage(ExtensionInstallHelper.formatInstallError(installException), clearInstalling = true)
            },
            onRefreshExtensions = { scheduleRefresh(delayMs = 250L) },
            onUninstalled = { extensionId, name ->
                handleExtensionRemoved(extensionId, name, emitStatus = false)
            }
        )
        scheduleRefresh(delayMs = 0L)
    }

    fun resolvePermissionPrompt(
        requestId: String,
        allow: Boolean,
        allowInPrivateBrowsing: Boolean = false,
        allowTechnicalData: Boolean = false
    ) {
        promptCoordinator.resolve(requestId, allow, allowInPrivateBrowsing, allowTechnicalData)
    }

    /**
     * Schedules an extension list refresh after the current UI/navigation frame so opening
     * Extensions from a bottom sheet never blocks dismissal or triggers a main-thread hitch.
     */
    fun refreshExtensionsDeferred() {
        scheduleRefresh(delayMs = 60L)
    }

    private fun scheduleRefresh(delayMs: Long = 200L) {
        mainHandler.removeCallbacks(pendingRefreshRunnable)
        mainHandler.postDelayed(pendingRefreshRunnable, delayMs)
    }

    fun refreshExtensions() {
        mainHandler.removeCallbacks(pendingRefreshRunnable)
        scope.launch { ExtensionPopupNavigationHelper.pruneStaleXpiTempFiles(appContext.cacheDir) }
        runOnMainThread {
            if (!refreshInFlight.compareAndSet(false, true)) {
                refreshQueued.set(true)
                return@runOnMainThread
            }
            val runtime = runCatching { GeckoRuntimeManager.getOrCreate(appContext) }.getOrNull()
            if (runtime == null) {
                refreshInFlight.set(false)
                _uiState.update { it.copy(isLoading = false, statusMessage = "Web engine unavailable") }
                return@runOnMainThread
            }
            if (!delegatesAttached) {
                refreshInFlight.set(false)
                attachRuntimeDelegates(runtime)
                return@runOnMainThread
            }
            _uiState.update { it.copy(isLoading = true) }
            val controller = runtime.webExtensionController
            val dispatched = runCatching {
                controller.list().accept(
                    { list ->
                        val filtered = list.orEmpty()
                            .filter { it.id != OrbitCompanionBridge.EXTENSION_ID }
                        val liveIds = filtered.mapTo(HashSet()) { it.id }
                        extensionObjects.keys.retainAll(liveIds)
                        boundExtensionIdentities.keys.retainAll(liveIds)
                        filtered.forEach { ext ->
                            extensionObjects[ext.id] = ext
                            val extIdentity = System.identityHashCode(ext)
                            val prevIdentity = boundExtensionIdentities.put(ext.id, extIdentity)
                            if (prevIdentity != extIdentity) {
                                if (prevIdentity != null) {
                                    sessionCoordinator.removeExtensionIdentity(prevIdentity)
                                }
                                bindExtensionDelegates(ext)
                            }
                            sessionCoordinator.bindExtensionAcrossSessions(ext)
                        }
                        runOnMainThread { syncActiveTabForExtensions(controller) }
                        val mapped = filtered.map { ext -> mapToUi(ext) }
                        _uiState.update { it.copy(extensions = mapped, isLoading = false) }
                        syncExtensionIcons(filtered)
                        completeRefreshCycle()
                    },
                    { err ->
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                statusMessage = err?.message ?: "Could not load extensions"
                            )
                        }
                        completeRefreshCycle()
                    }
                )
            }
            if (dispatched.isFailure) {
                _uiState.update { it.copy(isLoading = false, statusMessage = "Could not load extensions") }
                completeRefreshCycle()
            }
        }
    }

    private fun completeRefreshCycle() {
        refreshInFlight.set(false)
        if (refreshQueued.getAndSet(false)) {
            scheduleRefresh(delayMs = 200L)
        }
    }

    fun installFromUrl(url: String) {
        val validated = ExtensionInstallHelper.normalizeInstallUrl(url)
        val trimmed = validated.getOrElse { err ->
            postStatusMessage(err.message ?: "Invalid extension URL", clearInstalling = true)
            return
        }
        runOnMainThread {
            val runtime = runCatching { GeckoRuntimeManager.getOrCreate(appContext) }.getOrNull()
            if (runtime == null) {
                postStatusMessage("Web engine unavailable", clearInstalling = true)
                return@runOnMainThread
            }
            attachRuntimeDelegates(runtime)
            postStatusMessage("Installing extension…", setInstalling = true)
            runtime.webExtensionController.install(trimmed).accept(
                { ext ->
                    postStatusMessage("Installed ${ext?.metaData?.name ?: "extension"}", clearInstalling = true)
                    scheduleRefresh(delayMs = 150L)
                },
                { err ->
                    postStatusMessage(ExtensionInstallHelper.formatInstallError(err), clearInstalling = true)
                }
            )
        }
    }

    fun installFromContentUri(uri: Uri) {
        postStatusMessage("Validating extension…", setInstalling = true)
        scope.launch {
            val copied = ExtensionPopupNavigationHelper.copyContentUriToTempXpi(appContext, uri)
                .mapCatching { file ->
                    ExtensionPopupNavigationHelper.validateXpiFile(file).getOrElse { err ->
                        runCatching { file.delete() }
                        throw err
                    }
                    file
                }
            runOnMainThread {
                copied.onFailure { err ->
                    postStatusMessage(err.message ?: "Failed to read .xpi file", clearInstalling = true)
                }.onSuccess { file ->
                    val runtime = runCatching { GeckoRuntimeManager.getOrCreate(appContext) }.getOrNull()
                    if (runtime == null) {
                        runCatching { file.delete() }
                        postStatusMessage("Web engine unavailable", clearInstalling = true)
                        return@onSuccess
                    }
                    attachRuntimeDelegates(runtime)
                    postStatusMessage("Installing extension…", setInstalling = true)
                    runtime.webExtensionController.install(Uri.fromFile(file).toString()).accept(
                        { ext ->
                            runCatching { file.delete() }
                            postStatusMessage("Installed ${ext?.metaData?.name ?: "extension"}", clearInstalling = true)
                            scheduleRefresh(delayMs = 150L)
                        },
                        { err ->
                            runCatching { file.delete() }
                            postStatusMessage(ExtensionInstallHelper.formatInstallError(err), clearInstalling = true)
                        }
                    )
                }
            }
        }
    }

    fun setEnabled(extensionId: String, enabled: Boolean) {
        runOnMainThread {
            val ext = extensionObjects[extensionId] ?: return@runOnMainThread
            val controller = GeckoRuntimeManager.webExtensionControllerOrNull() ?: return@runOnMainThread
            val result = if (enabled) {
                controller.enable(ext, WebExtensionController.EnableSource.USER)
            } else {
                controller.disable(ext, WebExtensionController.EnableSource.USER)
            }
            result.accept(
                { updated ->
                    applyUpdatedExtension(updated, isEnabledHint = enabled)
                    if (enabled) {
                        postStatusMessage("Enabled — reload open tabs to apply")
                    }
                    refreshExtensions()
                },
                { err -> postStatusMessage(err?.message ?: "Failed to update extension") }
            )
        }
    }

    fun setAllowedInPrivateBrowsing(extensionId: String, allowed: Boolean) {
        runOnMainThread {
            val ext = extensionObjects[extensionId] ?: return@runOnMainThread
            val controller = GeckoRuntimeManager.webExtensionControllerOrNull() ?: return@runOnMainThread
            controller.setAllowedInPrivateBrowsing(ext, allowed).accept(
                { updated ->
                    applyUpdatedExtension(updated)
                    if (allowed) {
                        postStatusMessage("Allowed in Private tabs — reload tab to apply")
                    }
                    refreshExtensions()
                },
                { err -> postStatusMessage(err?.message ?: "Failed to update private access") }
            )
        }
    }

    fun setOptionalPermissions(
        extensionId: String,
        permissions: Array<String> = emptyArray(),
        origins: Array<String> = emptyArray(),
        dataCollectionPermissions: Array<String> = emptyArray(),
        grant: Boolean
    ) {
        runOnMainThread {
            val controller = GeckoRuntimeManager.webExtensionControllerOrNull() ?: return@runOnMainThread
            val result = if (grant) {
                controller.addOptionalPermissions(extensionId, permissions, origins, dataCollectionPermissions)
            } else {
                controller.removeOptionalPermissions(extensionId, permissions, origins, dataCollectionPermissions)
            }
            result.accept(
                { updated ->
                    applyUpdatedExtension(updated)
                    postStatusMessage(
                        if (grant) "Permission granted" else "Permission removed"
                    )
                    refreshExtensions()
                },
                { err ->
                    postStatusMessage(err?.message ?: "Failed to update extension permission")
                }
            )
        }
    }

    fun updateExtension(extensionId: String) {
        runOnMainThread {
            val ext = extensionObjects[extensionId] ?: return@runOnMainThread
            val controller = GeckoRuntimeManager.webExtensionControllerOrNull() ?: return@runOnMainThread
            postStatusMessage("Checking updates for ${ext.metaData.name ?: extensionId}…")
            controller.update(ext).accept(
                { updated ->
                    if (updated != null) {
                        applyUpdatedExtension(updated)
                        postStatusMessage("Updated ${updated.metaData.name ?: extensionId} to v${updated.metaData.version.orEmpty()}")
                    } else {
                        postStatusMessage("${ext.metaData.name ?: extensionId} is up to date")
                    }
                    refreshExtensions()
                },
                { err ->
                    postStatusMessage(err?.message ?: "No update available")
                }
            )
        }
    }

    fun uninstall(extensionId: String) {
        runOnMainThread {
            val ext = extensionObjects[extensionId] ?: return@runOnMainThread
            val controller = GeckoRuntimeManager.webExtensionControllerOrNull() ?: return@runOnMainThread
            controller.uninstall(ext).accept(
                { _ -> handleExtensionRemoved(extensionId, ext.metaData.name, emitStatus = true) },
                { err -> postStatusMessage(err?.message ?: "Uninstall failed") }
            )
        }
    }

    fun openExtensionAction(extensionId: String) {
        runOnMainThread {
            val action = sessionCoordinator.resolveAction(extensionId)
            if (action != null && action.enabled != false) {
                val clicked = runCatching { action.click() }
                if (clicked.isSuccess) return@runOnMainThread
            }
            val optionsUrl = _uiState.value.extensions.firstOrNull { it.id == extensionId }?.optionsPageUrl
            if (!optionsUrl.isNullOrBlank()) {
                onOpenUrlInNewTab?.invoke(optionsUrl)
            } else {
                postStatusMessage("No toolbar popup available for this extension")
            }
        }
    }

    fun openExtensionOptions(extensionId: String) {
        runOnMainThread {
            val optionsUrl = _uiState.value.extensions.firstOrNull { it.id == extensionId }?.optionsPageUrl
            if (!optionsUrl.isNullOrBlank()) {
                closePopup()
                onOpenUrlInNewTab?.invoke(optionsUrl)
            } else {
                postStatusMessage("No options page available for this extension")
            }
        }
    }

    fun setPopupChromeHandlers(handlers: EngineChromeUiHandlers?) {
        popupChromeHandlersRef.set(handlers)
    }

    fun reloadPopup() {
        runOnMainThread {
            val session = _uiState.value.activePopup?.session ?: return@runOnMainThread
            if (session.isOpen) {
                runCatching { session.reload() }
            }
        }
    }

    fun closePopup() {
        val current = _uiState.value.activePopup ?: return
        _uiState.update { it.copy(activePopup = null) }
        runOnMainThread {
            runCatching {
                if (current.session.isOpen) {
                    current.session.setActive(false)
                    current.session.close()
                }
            }
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun runOnMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun postStatusMessage(
        message: String,
        setInstalling: Boolean = false,
        clearInstalling: Boolean = false
    ) {
        _uiState.update { state ->
            val nextInstalling = when {
                clearInstalling -> false
                setInstalling -> true
                else -> state.isInstalling
            }
            state.copy(isInstalling = nextInstalling, statusMessage = message)
        }
    }

    private fun applyUpdatedExtension(updated: WebExtension?, isEnabledHint: Boolean? = null) {
        if (updated == null) return
        extensionObjects[updated.id] = updated
        val isNowEnabled = isEnabledHint ?: updated.metaData.enabled
        val newIdentity = System.identityHashCode(updated)
        if (isNowEnabled) {
            val prevIdentity = boundExtensionIdentities.put(updated.id, newIdentity)
            if (prevIdentity != null && prevIdentity != newIdentity) {
                sessionCoordinator.removeExtensionIdentity(prevIdentity)
            }
            if (prevIdentity != newIdentity) {
                bindExtensionDelegates(updated)
            }
            sessionCoordinator.bindExtensionAcrossSessions(updated)
            GeckoRuntimeManager.webExtensionControllerOrNull()?.let(::syncActiveTabForExtensions)
        } else {
            if (_uiState.value.activePopup?.extensionId == updated.id) closePopup()
            val prevIdentity = boundExtensionIdentities.remove(updated.id) ?: newIdentity
            sessionCoordinator.removeExtension(updated.id, prevIdentity)
        }
        rebuildExtensionUiList()
    }

    private fun syncActiveTabForExtensions(controller: WebExtensionController) {
        val activeSession = sessionCoordinator.getActiveSessionOrNull() ?: return
        if (activeSession.isOpen) {
            runCatching { controller.setTabActive(activeSession, true) }
        }
    }

    private fun handleExtensionRemoved(extensionId: String, displayName: String?, emitStatus: Boolean) {
        if (_uiState.value.activePopup?.extensionId == extensionId) closePopup()
        _uiState.value.pendingPrompt?.takeIf { it.extensionId == extensionId }?.let { prompt ->
            resolvePermissionPrompt(prompt.requestId, allow = false)
        }
        promptCoordinator.cancelAllForExtension(extensionId)
        extensionObjects.remove(extensionId)
        val prevIdentity = boundExtensionIdentities.remove(extensionId)
        iconStore.remove(extensionId)
        sessionCoordinator.removeExtension(extensionId, prevIdentity)
        _uiState.update { state ->
            state.copy(
                extensions = state.extensions.filterNot { it.id == extensionId },
                statusMessage = if (emitStatus) "Removed ${displayName ?: extensionId}" else state.statusMessage
            )
        }
        scheduleRefresh(delayMs = 150L)
    }

    private fun bindExtensionDelegates(extension: WebExtension) {
        ExtensionUiMapper.bindExtensionDelegates(
            extension = extension,
            mainHandler = mainHandler,
            sessionCoordinator = sessionCoordinator,
            onOpenPopup = ::openPopupSession,
            onTogglePopup = ::togglePopupSession,
            onClosePopup = ::closePopup,
            onOpenTabUrl = { targetUrl -> onOpenUrlInNewTab?.invoke(targetUrl) },
            onCreateTab = ::handleCreateExtensionTab,
            downloadDelegate = downloadDelegate,
            browsingDataDelegate = browsingDataDelegate
        )
    }

    private fun handleCreateExtensionTab(details: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
        val creator = onCreateTabSessionForExtension ?: return null
        val selectActive = details.active != false
        val targetUrl = details.url?.trim()?.takeIf { it.isNotEmpty() } ?: UrlUtils.START_PAGE_URL
        val isIncognito = details.cookieStoreId?.contains("private", ignoreCase = true) == true
        val result = GeckoResult<GeckoSession>()
        runOnMainThread {
            if (selectActive) {
                closePopup()
            }
            val createdSession = runCatching {
                creator(targetUrl, selectActive, isIncognito)
            }.getOrNull()
            result.complete(createdSession)
        }
        return result
    }

    private fun openPopupSession(
        ext: WebExtension,
        action: WebExtension.Action
    ): GeckoResult<GeckoSession>? {
        val runtime = GeckoRuntimeManager.getOrNull()
            ?: runCatching { GeckoRuntimeManager.getOrCreate(appContext) }.getOrNull()
            ?: run {
                postStatusMessage("Web engine unavailable")
                return GeckoResult.fromValue(null)
            }
        closePopup()
        val popupSession = ExtensionPopupSessionHelper.createConfiguredPopupSession(
            appContext = appContext,
            runtime = runtime,
            extensionId = ext.id,
            mainHandler = mainHandler,
            onCloseRequested = { closedSession ->
                if (_uiState.value.activePopup?.session === closedSession) closePopup()
            },
            onOpenExternalUrl = { sourceSession, targetUrl ->
                if (_uiState.value.activePopup?.session === sourceSession) closePopup()
                onOpenUrlInNewTab?.invoke(targetUrl)
            },
            onInstallExtensionUrl = ::installFromUrl,
            onDownloadRequest = { req ->
                val handler = onDownloadFromExtension
                if (handler != null) {
                    handler(req)
                } else {
                    downloadRepositoryProvider()?.let { repo ->
                        ExtensionBrowsingDataAndDownloadHelper.runEnqueueDownloadOnScope(scope, mainHandler, req, repo)
                    }
                }
            },
            executeIo = { task -> scope.launch { task() } },
            onTitleChanged = { sourceSession, updatedTitle ->
                _uiState.update { state ->
                    val current = state.activePopup
                    if (current != null && current.session === sourceSession) {
                        state.copy(activePopup = current.copy(title = updatedTitle))
                    } else state
                }
            },
            onProgressChanged = { sourceSession, isLoading, progress ->
                _uiState.update { state ->
                    val current = state.activePopup
                    if (current != null && current.session === sourceSession) {
                        state.copy(activePopup = current.copy(isLoading = isLoading, progress = progress))
                    } else state
                }
            },
            chromeHandlersProvider = { popupChromeHandlersRef.get() }
        )
        _uiState.update { state ->
            state.copy(
                activePopup = ExtensionPopupState(
                    extensionId = ext.id,
                    title = action.title ?: ext.metaData.name ?: ext.id,
                    session = popupSession,
                    iconBitmap = iconStore.getCachedIcon(ext.id),
                    optionsPageUrl = ext.metaData.optionsPageUrl?.takeIf { it.isNotBlank() }
                )
            )
        }
        syncExtensionIcons(listOf(ext))
        return GeckoResult.fromValue(popupSession)
    }

    private fun togglePopupSession(
        ext: WebExtension,
        action: WebExtension.Action
    ): GeckoResult<GeckoSession>? {
        if (_uiState.value.activePopup?.extensionId == ext.id) {
            closePopup()
            return GeckoResult.fromValue(null)
        }
        return openPopupSession(ext, action)
    }

    private fun syncExtensionIcons(extensions: Collection<WebExtension>) {
        iconStore.syncIcons(
            extensions = extensions,
            resolveAction = sessionCoordinator::resolveAction,
            onIconUpdated = { extId, bmp ->
                _uiState.update { state ->
                    val updatedList = state.extensions.map { item ->
                        if (item.id == extId) item.copy(iconBitmap = bmp) else item
                    }
                    val updatedPopup = state.activePopup?.let { popup ->
                        if (popup.extensionId == extId) popup.copy(iconBitmap = bmp) else popup
                    }
                    state.copy(extensions = updatedList, activePopup = updatedPopup)
                }
            }
        )
    }

    private fun rebuildExtensionUiList() {
        val currentExtensions = extensionObjects.values.toList()
        if (currentExtensions.isEmpty()) return
        val mappedById = currentExtensions.associateBy({ it.id }, { mapToUi(it) })
        _uiState.update { state ->
            if (state.extensions.isEmpty()) {
                state
            } else {
                state.copy(
                    extensions = state.extensions.map { existing ->
                        mappedById[existing.id] ?: existing
                    }
                )
            }
        }
        syncExtensionIcons(currentExtensions)
    }

    private fun mapToUi(ext: WebExtension) = ExtensionUiMapper.mapToUi(
        ext = ext,
        hasActionPopup = sessionCoordinator.resolveHasActionPopup(
            ext.id,
            ext.metaData.optionsPageUrl?.takeIf { it.isNotBlank() }
        ),
        hasToolbarAction = sessionCoordinator.hasResolvedToolbarAction(ext.id),
        badgeText = sessionCoordinator.resolveBadgeText(ext.id),
        iconBitmap = iconStore.getCachedIcon(ext.id)
    )

    companion object {
        const val AMO_ANDROID_HOME_URL = ExtensionInstallHelper.AMO_ANDROID_HOME_URL
        const val AMO_DESKTOP_HOME_URL = ExtensionInstallHelper.AMO_DESKTOP_HOME_URL
    }
}
