package com.example.feature.extensions.engine

import android.os.Handler
import com.example.core.webengine.OrbitCompanionBridge
import com.example.feature.extensions.model.ExtensionPermissionPromptUi
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class ExtensionPermissionPromptCoordinator(
    private val onShowPrompt: (ExtensionPermissionPromptUi) -> Unit,
    private val onDismissPrompt: (String) -> Unit
) {
    private val pendingInstallPrompts = ConcurrentHashMap<String, GeckoResult<WebExtension.PermissionPromptResponse>>()
    private val pendingUpdatePrompts = ConcurrentHashMap<String, GeckoResult<AllowOrDeny>>()
    private val pendingOptionalPrompts = ConcurrentHashMap<String, GeckoResult<AllowOrDeny>>()
    @Volatile
    private var activeRequestId: String? = null

    fun createPromptDelegate(): WebExtensionController.PromptDelegate =
        object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                val requestId = UUID.randomUUID().toString()
                val result = GeckoResult<WebExtension.PermissionPromptResponse>()
                pendingInstallPrompts[requestId] = result
                emitPrompt(
                    requestId,
                    extension,
                    permissions,
                    origins,
                    dataCollectionPermissions,
                    isUpdate = false,
                    isInstallPrompt = true
                )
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
                emitPrompt(requestId, extension, permissions, origins, dataCollectionPermissions, isUpdate = true)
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
                emitPrompt(requestId, extension, permissions, origins, dataCollectionPermissions, isUpdate = false)
                return result
            }
        }

    fun resolve(requestId: String, allow: Boolean, allowInPrivateBrowsing: Boolean = false) {
        if (activeRequestId == requestId) {
            activeRequestId = null
        }
        onDismissPrompt(requestId)
        pendingInstallPrompts.remove(requestId)?.complete(
            WebExtension.PermissionPromptResponse(allow, allow && allowInPrivateBrowsing, false)
        )
        val allowOrDeny = if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY
        pendingUpdatePrompts.remove(requestId)?.complete(allowOrDeny)
        pendingOptionalPrompts.remove(requestId)?.complete(allowOrDeny)
    }

    private fun emitPrompt(
        requestId: String,
        extension: WebExtension,
        permissions: Array<String>,
        origins: Array<String>,
        dataCollectionPermissions: Array<String>,
        isUpdate: Boolean,
        isInstallPrompt: Boolean = false
    ) {
        activeRequestId?.takeIf { it != requestId }?.let { prev -> resolve(prev, allow = false) }
        activeRequestId = requestId
        onShowPrompt(
            ExtensionUiMapper.buildPermissionPromptUi(
                requestId = requestId,
                extension = extension,
                permissions = permissions,
                origins = origins,
                dataCollectionPermissions = dataCollectionPermissions,
                isUpdate = isUpdate,
                isInstallPrompt = isInstallPrompt
            )
        )
    }
}

internal object ExtensionRuntimeDelegateBinder {

    fun attachControllerDelegates(
        controller: WebExtensionController,
        mainHandler: Handler,
        promptCoordinator: ExtensionPermissionPromptCoordinator,
        onInstalling: (String) -> Unit,
        onInstalled: (String) -> Unit,
        onInstallFailed: (WebExtension.InstallException?) -> Unit,
        onRefreshExtensions: () -> Unit,
        onUninstalled: (String, String?) -> Unit
    ) {
        controller.promptDelegate = promptCoordinator.createPromptDelegate()

        controller.setDebuggerDelegate(object : WebExtensionController.DebuggerDelegate {
            override fun onExtensionListUpdated() {
                onRefreshExtensions()
            }
        })

        controller.setAddonManagerDelegate(object : WebExtensionController.AddonManagerDelegate {
            override fun onInstalling(extension: WebExtension) {
                if (extension.id == OrbitCompanionBridge.EXTENSION_ID) return
                val label = extension.metaData.name?.takeIf { it.isNotBlank() } ?: "extension"
                onInstalling(label)
            }

            override fun onInstalled(extension: WebExtension) {
                if (extension.id == OrbitCompanionBridge.EXTENSION_ID) return
                val label = extension.metaData.name?.takeIf { it.isNotBlank() } ?: extension.id
                onInstalled(label)
            }

            override fun onInstallationFailed(
                extension: WebExtension?,
                installException: WebExtension.InstallException
            ) {
                if (extension?.id == OrbitCompanionBridge.EXTENSION_ID) return
                onInstallFailed(installException)
            }

            override fun onReady(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onEnabled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onDisabled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onUninstalled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) {
                    onUninstalled(extension.id, extension.metaData.name)
                }
            }
        })

        controller.setExtensionProcessDelegate(object : WebExtensionController.ExtensionProcessDelegate {
            override fun onDisabledProcessSpawning() {
                mainHandler.post {
                    runCatching { controller.enableExtensionProcessSpawning() }
                    onRefreshExtensions()
                }
            }
        })
    }
}
