package com.example.feature.extensions.engine

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
    private val pendingInstallPrompts = ConcurrentHashMap<String, GeckoResult<WebExtension.PermissionPromptResponse>>()
    private val pendingUpdatePrompts = ConcurrentHashMap<String, GeckoResult<AllowOrDeny>>()
    private val pendingOptionalPrompts = ConcurrentHashMap<String, GeckoResult<AllowOrDeny>>()

    @Volatile
    var onOpenUrlInNewTab: ((String) -> Unit)? = null

    @Volatile
    var onSelectTabById: ((String) -> Unit)? = null

    @Volatile
    var onCloseTabById: ((String) -> Boolean)? = null

    private val sessionCoordinator = ExtensionSessionCoordinator(
        mainHandler = mainHandler,
        onStateChanged = ::rebuildExtensionUiList,
        onOpenPopup = ::openPopupSession,
        onTogglePopup = ::togglePopupSession,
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
        val controller = runtime.webExtensionController

        controller.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                val requestId = UUID.randomUUID().toString()
                val result = GeckoResult<WebExtension.PermissionPromptResponse>()
                pendingInstallPrompts[requestId] = result
                emitPermissionPrompt(requestId, extension, permissions, origins, dataCollectionPermissions, isUpdate = false)
                return result
            }

            override fun onUpdatePrompt(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<AllowOrDeny> {
                val requestId = UUID.randomUUID().toString()
                val result = GeckoResult<AllowOrDeny>()
                pendingUpdatePrompts[requestId] = result
                emitPermissionPrompt(requestId, extension, permissions, origins, dataCollectionPermissions, isUpdate = true)
                return result
            }

            override fun onOptionalPrompt(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<AllowOrDeny> {
                val requestId = UUID.randomUUID().toString()
                val result = GeckoResult<AllowOrDeny>()
                pendingOptionalPrompts[requestId] = result
                emitPermissionPrompt(requestId, extension, permissions, origins, dataCollectionPermissions, isUpdate = false)
                return result
            }
        }

        controller.setDebuggerDelegate(object : WebExtensionController.DebuggerDelegate {
            override fun onExtensionListUpdated() {
                refreshExtensions()
            }
        })

        controller.setAddonManagerDelegate(object : WebExtensionController.AddonManagerDelegate {
            override fun onInstalling(extension: WebExtension) {
                if (extension.id == OrbitCompanionBridge.EXTENSION_ID) return
                val label = extension.metaData.name?.takeIf { it.isNotBlank() } ?: "extension"
                _uiState.update { state ->
                    val nextMsg = "Installing $label…"
                    state.copy(isInstalling = true, statusMessage = if (state.statusMessage == nextMsg) state.statusMessage else nextMsg)
                }
            }

            override fun onInstalled(extension: WebExtension) {
                if (extension.id == OrbitCompanionBridge.EXTENSION_ID) return
                val label = extension.metaData.name?.takeIf { it.isNotBlank() } ?: extension.id
                postStatusMessage("Installed $label", clearInstalling = true)
                refreshExtensions()
            }

            override fun onInstallationFailed(
                extension: WebExtension?,
                installException: WebExtension.InstallException
            ) {
                if (extension?.id == OrbitCompanionBridge.EXTENSION_ID) return
                postStatusMessage("Extension install cancelled or failed", clearInstalling = true)
            }

            override fun onReady(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) refreshExtensions()
            }

            override fun onEnabled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) refreshExtensions()
            }

            override fun onDisabled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) refreshExtensions()
            }

            override fun onUninstalled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) {
                    handleExtensionRemoved(extension.id, extension.metaData.name, emitStatus = false)
                }
            }
        })

        controller.setExtensionProcessDelegate(object : WebExtensionController.ExtensionProcessDelegate {
            override fun onDisabledProcessSpawning() {
                mainHandler.post { runCatching { controller.enableExtensionProcessSpawning() } }
            }
        })
        refreshExtensions()
    }

    fun resolvePermissionPrompt(requestId: String, allow: Boolean) {
        _uiState.update { state ->
            if (state.pendingPrompt?.requestId == requestId) state.copy(pendingPrompt = null) else state
        }
        pendingInstallPrompts.remove(requestId)?.complete(
            WebExtension.PermissionPromptResponse(allow, false, false)
        )
        val allowOrDeny = if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY
        pendingUpdatePrompts.remove(requestId)?.complete(allowOrDeny)
        pendingOptionalPrompts.remove(requestId)?.complete(allowOrDeny)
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

    fun closePopup() {
        val current = _uiState.value.activePopup ?: return
        _uiState.update { it.copy(activePopup = null) }
        runOnMainThread {
            runCatching {
                current.session.setActive(false)
                current.session.close()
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
        sessionCoordinator.removeExtension(extensionId)
        _uiState.update { state ->
            state.copy(
                extensions = state.extensions.filterNot { it.id == extensionId },
                statusMessage = if (emitStatus) "Removed ${displayName ?: extensionId}" else state.statusMessage
            )
        }
        refreshExtensions()
    }

    private fun emitPermissionPrompt(
        requestId: String,
        extension: WebExtension,
        permissions: Array<String>,
        origins: Array<String>,
        dataCollectionPermissions: Array<String>,
        isUpdate: Boolean
    ) {
        _uiState.value.pendingPrompt?.requestId?.takeIf { it != requestId }?.let { previousId ->
            resolvePermissionPrompt(previousId, allow = false)
        }
        val prompt = ExtensionUiMapper.buildPermissionPromptUi(
            requestId = requestId,
            extension = extension,
            permissions = permissions,
            origins = origins,
            dataCollectionPermissions = dataCollectionPermissions,
            isUpdate = isUpdate
        )
        _uiState.update { it.copy(pendingPrompt = prompt) }
    }

    private fun bindExtensionDelegates(extension: WebExtension) {
        ExtensionUiMapper.bindExtensionDelegates(
            extension = extension,
            mainHandler = mainHandler,
            sessionCoordinator = sessionCoordinator,
            onOpenPopup = ::openPopupSession,
            onTogglePopup = ::togglePopupSession,
            onClosePopup = ::closePopup,
            onOpenTabUrl = { targetUrl -> onOpenUrlInNewTab?.invoke(targetUrl) }
        )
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
            }
        )
        _uiState.update { state ->
            state.copy(
                activePopup = ExtensionPopupState(
                    extensionId = ext.id,
                    title = action.title ?: ext.metaData.name ?: ext.id,
                    session = popupSession
                )
            )
        }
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
    }

    private fun mapToUi(ext: WebExtension) = ExtensionUiMapper.mapToUi(
        ext = ext,
        hasActionPopup = sessionCoordinator.resolveHasActionPopup(
            ext.id,
            ext.metaData.optionsPageUrl?.takeIf { it.isNotBlank() }
        ),
        hasToolbarAction = sessionCoordinator.hasResolvedToolbarAction(ext.id),
        badgeText = sessionCoordinator.resolveBadgeText(ext.id)
    )

    companion object {
        const val AMO_ANDROID_HOME_URL = "https://addons.mozilla.org/android/"
    }
}
