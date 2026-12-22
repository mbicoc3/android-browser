package com.example.feature.extensions.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import com.example.feature.extensions.engine.GeckoExtensionManager
import com.example.feature.extensions.model.ExtensionsUiState
import kotlinx.coroutines.flow.StateFlow

class ExtensionsViewModel(
    private val manager: GeckoExtensionManager
) : ViewModel() {

    val uiState: StateFlow<ExtensionsUiState> = manager.uiState

    init {
        manager.refreshExtensionsDeferred()
    }

    fun refresh() = manager.refreshExtensions()

    fun installFromUrl(url: String) = manager.installFromUrl(url)

    fun installFromContentUri(uri: Uri) = manager.installFromContentUri(uri)

    fun setEnabled(extensionId: String, enabled: Boolean) = manager.setEnabled(extensionId, enabled)

    fun setAllowedInPrivateBrowsing(extensionId: String, allowed: Boolean) =
        manager.setAllowedInPrivateBrowsing(extensionId, allowed)

    fun uninstall(extensionId: String) = manager.uninstall(extensionId)

    fun openExtensionAction(extensionId: String) = manager.openExtensionAction(extensionId)

    fun openExtensionOptions(extensionId: String) = manager.openExtensionOptions(extensionId)

    fun resolvePermissionPrompt(requestId: String, allow: Boolean) =
        manager.resolvePermissionPrompt(requestId, allow)

    fun reloadPopup() = manager.reloadPopup()

    fun closePopup() = manager.closePopup()

    fun clearStatusMessage() = manager.clearStatusMessage()
}
