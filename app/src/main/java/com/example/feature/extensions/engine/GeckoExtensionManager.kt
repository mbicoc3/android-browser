package com.example.feature.extensions.engine

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.example.core.common.UrlUtils
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.GeckoRuntimeManager
import com.example.core.webengine.GeckoSessionExtensionHost
import com.example.core.webengine.OrbitCompanionBridge
import com.example.feature.extensions.model.ExtensionPopupState
import com.example.feature.extensions.model.ExtensionsUiState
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
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages GeckoView [WebExtension] lifecycle: AMO store & local `.xpi` installation,
 * enable/disable toggles, private-browsing permissions, permission confirmation dialogs,
 * tab-scoped action popups/badges, and opening/updating/closing extension tabs inside Orbit.
 */
class GeckoExtensionManager(
    context: Context
) : GeckoSessionExtensionHost {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow(ExtensionsUiState())
    val uiState: StateFlow<ExtensionsUiState> = _uiState.asStateFlow()

    private val extensionObjects = ConcurrentHashMap<String, WebExtension>()
    private val iconStore = ExtensionIconStore()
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
                refreshExtensions()
            },
            onInstallFailed = {
                postStatusMessage("Extension install cancelled or failed", clearInstalling = true)
            },
            onRefreshExtensions = ::refreshExtensions,
            onUninstalled = { extensionId, name ->
                handleExtensionRemoved(extensionId, name, emitStatus = false)
            }
        )
        refreshExtensions()
    }

    fun resolvePermissionPrompt(requestId: String, allow: Boolean) {
        promptCoordinator.resolve(requestId, allow)
    }

    fun refreshExtensions() {
        scope.launch { ExtensionPopupNavigationHelper.pruneStaleXpiTempFiles(appContext.cacheDir) }
        runOnMainThread {
            val runtime = GeckoRuntimeManager.getOrCreate(appContext)
            if (!delegatesAttached) {
                attachRuntimeDelegates(runtime)
                return@runOnMainThread
            }
            _uiState.update { it.copy(isLoading = true) }
            runtime.webExtensionController.list().accept(
                { list ->
                    val filtered = list.orEmpty()
                        .filter { it.id != OrbitCompanionBridge.EXTENSION_ID }
                    extensionObjects.clear()
                    filtered.forEach { ext ->
                        extensionObjects[ext.id] = ext
                        bindExtensionDelegates(ext)
                        sessionCoordinator.bindExtensionAcrossSessions(ext)
                    }
                    val mapped = filtered.map { ext -> mapToUi(ext) }
                    _uiState.update { it.copy(extensions = mapped, isLoading = false) }
                    syncExtensionIcons(filtered)
                },
                { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            statusMessage = err?.message ?: "Could not load extensions"
                        )
                    }
                }
            )
        }
    }

    fun installFromUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return
        runOnMainThread {
            val runtime = GeckoRuntimeManager.getOrCreate(appContext)
            attachRuntimeDelegates(runtime)
            postStatusMessage("Installing extension…", setInstalling = true)
            runtime.webExtensionController.install(trimmed).accept(
                { ext ->
                    postStatusMessage("Installed ${ext?.metaData?.name ?: "extension"}", clearInstalling = true)
                    refreshExtensions()
                },
                { err ->
                    postStatusMessage("Extension install cancelled or failed: ${err?.message ?: "Error"}", clearInstalling = true)
                }
            )
        }
    }

    fun installFromContentUri(uri: Uri) {
        postStatusMessage("Installing extension…", setInstalling = true)
        scope.launch {
            val copied = ExtensionPopupNavigationHelper.copyContentUriToTempXpi(appContext, uri)
            runOnMainThread {
                copied.onFailure { err ->
                    postStatusMessage(err.message ?: "Failed to read .xpi file", clearInstalling = true)
                }.onSuccess { file ->
                    val runtime = GeckoRuntimeManager.getOrCreate(appContext)
                    attachRuntimeDelegates(runtime)
                    runtime.webExtensionController.install(Uri.fromFile(file).toString()).accept(
                        { ext ->
                            runCatching { file.delete() }
                            postStatusMessage("Installed ${ext?.metaData?.name ?: "extension"}", clearInstalling = true)
                            refreshExtensions()
                        },
                        { err ->
                            runCatching { file.delete() }
                            postStatusMessage("Install failed: ${err?.message ?: "Invalid .xpi"}", clearInstalling = true)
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
                    refreshExtensions()
                },
                { err -> postStatusMessage(err?.message ?: "Failed to update private access") }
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
                action.click()
                return@runOnMainThread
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
        if (isNowEnabled) {
            bindExtensionDelegates(updated)
            sessionCoordinator.bindExtensionAcrossSessions(updated)
        } else {
            if (_uiState.value.activePopup?.extensionId == updated.id) closePopup()
            sessionCoordinator.removeExtension(updated.id)
        }
        rebuildExtensionUiList()
    }

    private fun handleExtensionRemoved(extensionId: String, displayName: String?, emitStatus: Boolean) {
        if (_uiState.value.activePopup?.extensionId == extensionId) closePopup()
        _uiState.value.pendingPrompt?.takeIf { it.extensionId == extensionId }?.let { prompt ->
            resolvePermissionPrompt(prompt.requestId, allow = false)
        }
        extensionObjects.remove(extensionId)
        iconStore.remove(extensionId)
        sessionCoordinator.removeExtension(extensionId)
        _uiState.update { state ->
            state.copy(
                extensions = state.extensions.filterNot { it.id == extensionId },
                statusMessage = if (emitStatus) "Removed ${displayName ?: extensionId}" else state.statusMessage
            )
        }
        refreshExtensions()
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
            onCreateTab = ::handleCreateExtensionTab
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
        val runtime = GeckoRuntimeManager.getOrNull() ?: GeckoRuntimeManager.getOrCreate(appContext)
        closePopup()
        val popupSession = ExtensionPopupSessionHelper.createConfiguredPopupSession(
            runtime = runtime,
            mainHandler = mainHandler,
            onCloseRequested = { closedSession ->
                if (_uiState.value.activePopup?.session === closedSession) closePopup()
            },
            onOpenExternalUrl = { sourceSession, targetUrl ->
                if (_uiState.value.activePopup?.session === sourceSession) closePopup()
                onOpenUrlInNewTab?.invoke(targetUrl)
            },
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
        const val AMO_ANDROID_HOME_URL = "https://addons.mozilla.org/android/"
    }
}
