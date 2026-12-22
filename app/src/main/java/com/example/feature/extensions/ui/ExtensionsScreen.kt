package com.example.feature.extensions.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitConfirmDialog
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitSwitch
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.extensions.engine.GeckoExtensionManager
import com.example.feature.extensions.model.ExtensionsUiState
import com.example.feature.extensions.model.InstalledExtensionUi
import com.example.feature.extensions.viewmodel.ExtensionsViewModel

@Composable
fun ExtensionsScreen(
    viewModel: ExtensionsViewModel,
    onBrowseAmo: (String) -> Unit,
    onBrowseDesktopAmo: (String) -> Unit = onBrowseAmo,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val xpiPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.installFromContentUri(uri)
        }
    }

    ExtensionsScreenContent(
        uiState = uiState,
        onBrowseAmo = { onBrowseAmo(GeckoExtensionManager.AMO_ANDROID_HOME_URL) },
        onBrowseDesktopAmo = { onBrowseDesktopAmo(GeckoExtensionManager.AMO_DESKTOP_HOME_URL) },
        onPickXpi = {
            xpiPickerLauncher.launch(
                arrayOf(
                    "application/x-xpinstall",
                    "application/zip",
                    "application/octet-stream",
                    "*/*"
                )
            )
        },
        onInstallFromUrl = viewModel::installFromUrl,
        onRefresh = viewModel::refresh,
        onToggleEnabled = viewModel::setEnabled,
        onTogglePrivateBrowsing = viewModel::setAllowedInPrivateBrowsing,
        onOpenExtensionAction = viewModel::openExtensionAction,
        onOpenExtensionOptions = viewModel::openExtensionOptions,
        onUninstall = viewModel::uninstall,
        onClearStatusMessage = viewModel::clearStatusMessage,
        onBack = onBack
    )
}

@Composable
fun ExtensionsScreenContent(
    uiState: ExtensionsUiState,
    onBrowseAmo: () -> Unit,
    onBrowseDesktopAmo: () -> Unit = {},
    onPickXpi: () -> Unit,
    onInstallFromUrl: (String) -> Unit = {},
    onRefresh: () -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onTogglePrivateBrowsing: (String, Boolean) -> Unit,
    onOpenExtensionAction: (String) -> Unit,
    onOpenExtensionOptions: (String) -> Unit = {},
    onUninstall: (String) -> Unit,
    onClearStatusMessage: () -> Unit,
    onBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingUninstall by remember { mutableStateOf<InstalledExtensionUi?>(null) }
    var showInstallUrlDialog by remember { mutableStateOf(false) }
    var installUrlInput by remember { mutableStateOf("") }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            onClearStatusMessage()
        }
    }

    Scaffold(
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.extensions_title),
                subtitle = stringResource(R.string.extensions_subtitle),
                onBackClick = onBack,
                actions = {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("extensions_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.action_reload)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
            ) {
                ExtensionsInstallHeaderCard(
                    isBusy = uiState.isLoading || uiState.isInstalling,
                    onBrowseAmo = onBrowseAmo,
                    onBrowseDesktopAmo = onBrowseDesktopAmo,
                    onPickXpi = onPickXpi,
                    onOpenInstallUrl = {
                        installUrlInput = ""
                        showInstallUrlDialog = true
                    },
                    modifier = Modifier.padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm)
                )

                if (uiState.isLoading && uiState.extensions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("extensions_loading_state"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.extensions_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (uiState.extensions.isEmpty()) {
                    OrbitEmptyState(
                        title = stringResource(R.string.extensions_empty_title),
                        subtitle = stringResource(R.string.extensions_empty_subtitle),
                        actionLabel = stringResource(R.string.extensions_browse_amo),
                        onActionClick = onBrowseAmo,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("extensions_empty_state")
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("extensions_list"),
                        contentPadding = PaddingValues(
                            horizontal = OrbitSpacing.md,
                            vertical = OrbitSpacing.xs
                        ),
                        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                    ) {
                        item(key = "section_header") {
                            OrbitSectionHeader(
                                title = "Installed (${uiState.extensions.size})"
                            )
                        }
                        items(
                            items = uiState.extensions,
                            key = { it.id }
                        ) { extension ->
                            InstalledExtensionCard(
                                extension = extension,
                                onToggleEnabled = { enabled -> onToggleEnabled(extension.id, enabled) },
                                onTogglePrivate = { allowed -> onTogglePrivateBrowsing(extension.id, allowed) },
                                onOpenAction = { onOpenExtensionAction(extension.id) },
                                onOpenOptions = { onOpenExtensionOptions(extension.id) },
                                onRequestUninstall = { pendingUninstall = extension }
                            )
                        }
                        item(key = "bottom_spacer") {
                            Spacer(modifier = Modifier.height(OrbitSpacing.lg))
                        }
                    }
                }
            }
        }
    }

    pendingUninstall?.let { target ->
        OrbitConfirmDialog(
            title = stringResource(R.string.extensions_remove_title),
            message = stringResource(R.string.extensions_remove_message, target.name),
            confirmText = stringResource(R.string.action_delete),
            dismissText = stringResource(R.string.action_cancel),
            isDestructive = true,
            confirmTestTag = "extension_confirm_uninstall_button",
            onConfirm = {
                pendingUninstall = null
                onUninstall(target.id)
            },
            onDismiss = { pendingUninstall = null }
        )
    }
    if (showInstallUrlDialog) {
        OrbitDialog(
            onDismissRequest = { showInstallUrlDialog = false },
            title = stringResource(R.string.extensions_install_url_title),
            icon = Icons.Outlined.Link,
            actions = {
                OrbitGhostButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = { showInstallUrlDialog = false }
                )
                OrbitPrimaryButton(
                    text = stringResource(R.string.extensions_install_url),
                    enabled = installUrlInput.isNotBlank(),
                    onClick = {
                        val trimmed = installUrlInput.trim()
                        showInstallUrlDialog = false
                        onInstallFromUrl(trimmed)
                    },
                    modifier = Modifier.testTag("extensions_install_url_confirm")
                )
            }
        ) {
            OrbitTextField(
                value = installUrlInput,
                onValueChange = { installUrlInput = it },
                label = stringResource(R.string.extensions_install_url_hint),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("extensions_install_url_input")
            )
        }
    }
}

@Composable
private fun ExtensionsInstallHeaderCard(
    isBusy: Boolean,
    onBrowseAmo: () -> Unit,
    onBrowseDesktopAmo: () -> Unit,
    onPickXpi: () -> Unit,
    onOpenInstallUrl: () -> Unit,
    modifier: Modifier = Modifier
) {
    OrbitSurfaceCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                OrbitPrimaryButton(
                    text = stringResource(R.string.extensions_browse_amo),
                    icon = Icons.Outlined.Explore,
                    onClick = onBrowseAmo,
                    modifier = Modifier
                        .weight(1.3f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extensions_browse_amo_button")
                )
                OrbitSecondaryButton(
                    text = stringResource(R.string.extensions_install_xpi),
                    icon = Icons.Outlined.FileOpen,
                    onClick = onPickXpi,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extensions_install_xpi_button")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                OrbitSecondaryButton(
                    text = stringResource(R.string.extensions_browse_desktop_amo),
                    icon = Icons.Outlined.Language,
                    onClick = onBrowseDesktopAmo,
                    modifier = Modifier
                        .weight(1.3f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extensions_browse_desktop_amo_button")
                )
                OrbitSecondaryButton(
                    text = stringResource(R.string.extensions_install_url),
                    icon = Icons.Outlined.Link,
                    onClick = onOpenInstallUrl,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extensions_install_url_button")
                )
            }
            if (isBusy) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("extensions_loading_indicator")
                )
            }
        }
    }
}

@Composable
private fun InstalledExtensionCard(
    extension: InstalledExtensionUi,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePrivate: (Boolean) -> Unit,
    onOpenAction: () -> Unit,
    onOpenOptions: () -> Unit,
    onRequestUninstall: () -> Unit
) {
    OrbitSurfaceCard(
        modifier = Modifier.testTag("extension_card_${extension.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                val extBitmap = remember(extension.iconBitmap) { extension.iconBitmap?.asImageBitmap() }
                Box(
                    modifier = Modifier.size(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (extBitmap != null) {
                        Image(
                            bitmap = extBitmap,
                            contentDescription = null,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(OrbitShapeTokens.Compact)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Extension,
                            contentDescription = null,
                            tint = if (extension.enabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = extension.name,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (extension.version.isNotBlank()) {
                            OrbitBadgeChip(
                                text = "v${extension.version}",
                                isSubtle = true
                            )
                        }
                    }
                    val subtitleText = extension.description.takeIf { it.isNotBlank() }
                        ?: extension.creatorName
                        ?: extension.id
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OrbitSwitch(
                    checked = extension.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("extension_toggle_${extension.id}")
                )
            }

            OrbitSettingSwitchRow(
                title = stringResource(R.string.extensions_private_toggle),
                icon = Icons.Outlined.Lock,
                checked = extension.allowedInPrivateBrowsing,
                onCheckedChange = onTogglePrivate,
                testTag = "extension_private_toggle_${extension.id}"
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
            ) {
                if (!extension.optionsPageUrl.isNullOrBlank()) {
                    OrbitSecondaryButton(
                        text = stringResource(R.string.extensions_open_options),
                        icon = Icons.Outlined.Tune,
                        enabled = extension.enabled,
                        onClick = onOpenOptions,
                        modifier = Modifier
                            .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                            .testTag("extension_options_${extension.id}")
                    )
                }
                if (extension.hasToolbarAction || (extension.hasActionPopup && extension.optionsPageUrl.isNullOrBlank())) {
                    OrbitSecondaryButton(
                        text = stringResource(R.string.extensions_open_popup),
                        icon = Icons.AutoMirrored.Outlined.OpenInNew,
                        enabled = extension.enabled,
                        onClick = onOpenAction,
                        modifier = Modifier
                            .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                            .testTag("extension_action_${extension.id}")
                    )
                }
                OrbitGhostButton(
                    text = stringResource(R.string.action_delete),
                    icon = Icons.Outlined.DeleteOutline,
                    isDestructive = true,
                    onClick = onRequestUninstall,
                    modifier = Modifier
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extension_uninstall_${extension.id}")
                )
            }
        }
    }
}
