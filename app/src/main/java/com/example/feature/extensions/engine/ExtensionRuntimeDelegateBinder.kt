package com.example.feature.extensions.engine

import android.os.Handler
import com.example.core.webengine.OrbitCompanionBridge
import com.example.feature.extensions.model.ExtensionPermissionPromptUi
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates GeckoView WebExtension permission prompts using a FIFO queue so concurrent
 * install/update/optional permission requests are never silently auto-denied.
 */
internal class ExtensionPermissionPromptCoordinator(
    private val onShowPrompt: (ExtensionPermissionPromptUi) -> Unit,
    private val onDismissPrompt: (String) -> Unit
) {
    private val pendingInstallPrompts = ConcurrentHashMap<String, GeckoResult<WebExtension.PermissionPromptResponse>>()
    private val pendingUpdatePrompts = ConcurrentHashMap<String, GeckoResult<AllowOrDeny>>()
    private val pendingOptionalPrompts = ConcurrentHashMap<String, GeckoResult<AllowOrDeny>>()
    private val promptQueue = ArrayDeque<ExtensionPermissionPromptUi>()
    private val queueLock = Any()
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
                enqueuePrompt(
                    requestId = requestId,
                    extension = extension,
                    permissions = permissions,
                    origins = origins,
                    dataCollectionPermissions = dataCollectionPermissions,
                    isUpdate = false,
                    isInstallPrompt = true,
                    isOptionalPrompt = false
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
                enqueuePrompt(
                    requestId = requestId,
                    extension = extension,
                    permissions = permissions,
                    origins = origins,
                    dataCollectionPermissions = dataCollectionPermissions,
                    isUpdate = true,
                    isInstallPrompt = false,
                    isOptionalPrompt = false
                )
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
                enqueuePrompt(
                    requestId = requestId,
                    extension = extension,
                    permissions = permissions,
                    origins = origins,
                    dataCollectionPermissions = dataCollectionPermissions,
                    isUpdate = false,
                    isInstallPrompt = false,
                    isOptionalPrompt = true
                )
                return result
            }
        }

    fun resolve(
        requestId: String,
        allow: Boolean,
        allowInPrivateBrowsing: Boolean = false,
        allowTechnicalData: Boolean = false
    ) {
        val nextPrompt: ExtensionPermissionPromptUi?
        val wasActive: Boolean
        synchronized(queueLock) {
            wasActive = (activeRequestId == requestId)
            if (wasActive) {
                activeRequestId = null
                nextPrompt = promptQueue.pollFirst()?.also { activeRequestId = it.requestId }
            } else {
                promptQueue.removeAll { it.requestId == requestId }
                nextPrompt = null
            }
        }
        if (wasActive) {
            onDismissPrompt(requestId)
        }
        pendingInstallPrompts.remove(requestId)?.complete(
            WebExtension.PermissionPromptResponse(
                allow,
                allow && allowInPrivateBrowsing,
                allow && allowTechnicalData
            )
        )
        val allowOrDeny = if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY
        pendingUpdatePrompts.remove(requestId)?.complete(allowOrDeny)
        pendingOptionalPrompts.remove(requestId)?.complete(allowOrDeny)
        if (nextPrompt != null) {
            onShowPrompt(nextPrompt)
        }
    }

    fun cancelAllForExtension(extensionId: String) {
        val idsToCancel: List<String>
        synchronized(queueLock) {
            idsToCancel = promptQueue.filter { it.extensionId == extensionId }.map { it.requestId }
        }
        idsToCancel.forEach { resolve(it, allow = false) }
    }

    private fun enqueuePrompt(
        requestId: String,
        extension: WebExtension,
        permissions: Array<String>,
        origins: Array<String>,
        dataCollectionPermissions: Array<String>,
        isUpdate: Boolean,
        isInstallPrompt: Boolean,
        isOptionalPrompt: Boolean
    ) {
        val prompt = ExtensionUiMapper.buildPermissionPromptUi(
            requestId = requestId,
            extension = extension,
            permissions = permissions,
            origins = origins,
            dataCollectionPermissions = dataCollectionPermissions,
            isUpdate = isUpdate,
            isInstallPrompt = isInstallPrompt,
            isOptionalPrompt = isOptionalPrompt
        )
        val showImmediately: Boolean
        synchronized(queueLock) {
            if (activeRequestId == null) {
                activeRequestId = requestId
                showImmediately = true
            } else {
                promptQueue.addLast(prompt)
                showImmediately = false
            }
        }
        if (showImmediately) {
            onShowPrompt(prompt)
        }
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

            override fun onEnabling(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onEnabled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onDisabling(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onDisabled(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onOptionalPermissionsChanged(extension: WebExtension) {
                if (extension.id != OrbitCompanionBridge.EXTENSION_ID) onRefreshExtensions()
            }

            override fun onUninstalling(extension: WebExtension) {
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
