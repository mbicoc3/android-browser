package com.example.feature.extensions.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitGroupDivider
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSheetSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitSwitch
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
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
        onToggleOptionalPermission = viewModel::setOptionalPermission,
        onToggleOptionalOrigin = viewModel::setOptionalOrigin,
        onToggleOptionalDataCollection = viewModel::setOptionalDataCollectionPermission,
        onUpdateExtension = viewModel::updateExtension,
        onOpenExtensionAction = viewModel::openExtensionAction,
        onOpenExtensionOptions = viewModel::openExtensionOptions,
        onOpenStoreListing = onBrowseAmo,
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
    onToggleOptionalPermission: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onToggleOptionalOrigin: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onToggleOptionalDataCollection: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onUpdateExtension: (String) -> Unit = {},
    onOpenExtensionAction: (String) -> Unit,
    onOpenExtensionOptions: (String) -> Unit = {},
    onOpenStoreListing: ((String) -> Unit)? = null,
    onUninstall: (String) -> Unit,
    onClearStatusMessage: () -> Unit,
    onBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingUninstall by remember { mutableStateOf<InstalledExtensionUi?>(null) }
    var permissionsTargetId by remember { mutableStateOf<String?>(null) }
    var showInstallUrlDialog by remember { mutableStateOf(false) }
    var installUrlInput by remember { mutableStateOf("") }
    val isBusy = uiState.isLoading || uiState.isInstalling
    val enabledCount = remember(uiState.extensions) { uiState.extensions.count { it.enabled } }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            onClearStatusMessage()
        }
    }

    Scaffold(
        containerColor = OrbitTheme.colors.background,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OrbitTopBar(
                    title = stringResource(R.string.extensions_title),
                    subtitle = null,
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
                if (isBusy) {
                    LinearProgressIndicator(
                        color = OrbitTheme.colors.primary,
                        trackColor = OrbitTheme.palette.tile,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .testTag("extensions_loading_indicator")
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .testTag("extensions_list"),
                contentPadding = PaddingValues(
                    horizontal = OrbitSpacing.md,
                    vertical = OrbitSpacing.medium
                ),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.medium)
            ) {
                item(key = "install_actions") {
                    ExtensionsStoreCard(
                        onBrowseAmo = onBrowseAmo,
                        onBrowseDesktopAmo = onBrowseDesktopAmo,
                        onPickXpi = onPickXpi,
                        onOpenInstallUrl = {
                            installUrlInput = ""
                            showInstallUrlDialog = true
                        }
                    )
                }

                when {
                    uiState.isLoading && uiState.extensions.isEmpty() -> {
                        item(key = "loading_state") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = OrbitSpacing.xl * 2)
                                    .testTag("extensions_loading_state"),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.medium)
                                ) {
                                    CircularProgressIndicator(
                                        strokeWidth = OrbitBorders.ProgressStroke,
                                        color = OrbitTheme.colors.primary,
                                        modifier = Modifier.size(OrbitSizes.IconLarge)
                                    )
                                    Text(
                                        text = stringResource(R.string.extensions_title),
                                        style = OrbitTheme.typography.bodyMedium,
                                        color = OrbitTheme.colors.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    uiState.extensions.isEmpty() -> {
                        item(key = "empty_state") {
                            OrbitEmptyState(
                                title = stringResource(R.string.extensions_empty_title),
                                subtitle = null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = OrbitSpacing.sm)
                                    .testTag("extensions_empty_state")
                            )
                        }
                    }

                    else -> {
                        item(key = "section_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = OrbitSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                OrbitSectionHeader(
                                    title = stringResource(
                                        R.string.extensions_installed_count,
                                        uiState.extensions.size
                                    )
                                )
                                OrbitBadgeChip(
                                    text = stringResource(
                                        R.string.extensions_active_count,
                                        enabledCount
                                    ),
                                    isSubtle = true
                                )
                            }
                        }

                        items(
                            items = uiState.extensions,
                            key = { it.id }
                        ) { extension ->
                            InstalledExtensionCard(
                                extension = extension,
                                onToggleEnabled = { enabled -> onToggleEnabled(extension.id, enabled) },
                                onTogglePrivate = { allowed -> onTogglePrivateBrowsing(extension.id, allowed) },
                                onOpenPermissions = { permissionsTargetId = extension.id },
                                onOpenAction = { onOpenExtensionAction(extension.id) },
                                onOpenOptions = { onOpenExtensionOptions(extension.id) },
                                onRequestUninstall = { pendingUninstall = extension }
                            )
                        }
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(OrbitSpacing.md))
                }
            }
        }
    }

    permissionsTargetId?.let { targetId ->
        val liveTarget = uiState.extensions.firstOrNull { it.id == targetId }
        if (liveTarget != null) {
            ExtensionPermissionsSheet(
                extension = liveTarget,
                onToggleOptionalPermission = { perm, grant ->
                    onToggleOptionalPermission(liveTarget.id, perm, grant)
                },
                onToggleOptionalOrigin = { origin, grant ->
                    onToggleOptionalOrigin(liveTarget.id, origin, grant)
                },
                onToggleOptionalDataCollection = { dataPerm, grant ->
                    onToggleOptionalDataCollection(liveTarget.id, dataPerm, grant)
                },
                onCheckForUpdates = { onUpdateExtension(liveTarget.id) },
                onOpenStoreListing = onOpenStoreListing?.let { opener ->
                    { listingUrl ->
                        permissionsTargetId = null
                        opener(listingUrl)
                    }
                },
                onDismiss = { permissionsTargetId = null }
            )
        } else {
            permissionsTargetId = null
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
                OrbitSecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = { showInstallUrlDialog = false },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                )
                OrbitPrimaryButton(
                    text = stringResource(R.string.extensions_install_url),
                    enabled = installUrlInput.isNotBlank(),
                    onClick = {
                        val trimmed = installUrlInput.trim()
                        showInstallUrlDialog = false
                        onInstallFromUrl(trimmed)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extensions_install_url_confirm")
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
private fun ExtensionsStoreCard(
    onBrowseAmo: () -> Unit,
    onBrowseDesktopAmo: () -> Unit,
    onPickXpi: () -> Unit,
    onOpenInstallUrl: () -> Unit
) {
    OrbitSurfaceCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.medium),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                OrbitPrimaryButton(
                    text = stringResource(R.string.extensions_browse_amo),
                    icon = Icons.Outlined.Explore,
                    onClick = onBrowseAmo,
                    contentPadding = PaddingValues(horizontal = OrbitSpacing.medium),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extensions_browse_amo_button")
                )
                OrbitSecondaryButton(
                    text = stringResource(R.string.extensions_browse_desktop_amo),
                    icon = Icons.Outlined.Language,
                    onClick = onBrowseDesktopAmo,
                    contentPadding = PaddingValues(horizontal = OrbitSpacing.medium),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extensions_browse_desktop_amo_button")
                )
            }

            OrbitGroupDivider(insetStart = false)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(OrbitSpacing.touchTargetMin),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactInstallSourceAction(
                    label = stringResource(R.string.extensions_install_xpi),
                    icon = Icons.Outlined.FileOpen,
                    onClick = onPickXpi,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("extensions_install_xpi_button")
                )
                VerticalDivider(
                    modifier = Modifier.height(OrbitSizes.IconBoxHeader),
                    thickness = OrbitBorders.Divider,
                    color = OrbitTheme.palette.hairline
                )
                CompactInstallSourceAction(
                    label = stringResource(R.string.extensions_install_url),
                    icon = Icons.Outlined.Link,
                    onClick = onOpenInstallUrl,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("extensions_install_url_button")
                )
            }
        }
    }
}

@Composable
private fun CompactInstallSourceAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
            .clickable(onClick = onClick)
            .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = OrbitTheme.colors.onSurfaceVariant,
            modifier = Modifier.size(OrbitSizes.IconMedium)
        )
        Spacer(modifier = Modifier.width(OrbitSpacing.sm))
        Text(
            text = label,
            style = OrbitTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = OrbitTheme.colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InstalledExtensionCard(
    extension: InstalledExtensionUi,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePrivate: (Boolean) -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenAction: () -> Unit,
    onOpenOptions: () -> Unit,
    onRequestUninstall: () -> Unit
) {
    val hasOptions = !extension.optionsPageUrl.isNullOrBlank()
    val hasPopupAction = extension.hasToolbarAction ||
        (extension.hasActionPopup && extension.optionsPageUrl.isNullOrBlank())

    OrbitSurfaceCard(
        modifier = Modifier.testTag("extension_card_${extension.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.medium),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.medium)
            ) {
                val extBitmap = remember(extension.iconBitmap) { extension.iconBitmap?.asImageBitmap() }
                Box(
                    modifier = Modifier
                        .size(OrbitSizes.SettingsIconBox)
                        .alpha(if (extension.enabled) 1f else OrbitAlphas.DisabledTextSoft),
                    contentAlignment = Alignment.Center
                ) {
                    if (extBitmap != null) {
                        Image(
                            bitmap = extBitmap,
                            contentDescription = null,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(OrbitShapeTokens.Chip)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Extension,
                            contentDescription = null,
                            tint = if (extension.enabled) {
                                OrbitTheme.colors.onSurface
                            } else {
                                OrbitTheme.colors.onSurfaceVariant
                            },
                            modifier = Modifier.size(OrbitSizes.IconLarge)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = OrbitSpacing.xxs),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xxs)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.compact)
                    ) {
                        Text(
                            text = extension.name,
                            style = OrbitTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (extension.enabled) {
                                OrbitTheme.colors.onSurface
                            } else {
                                OrbitTheme.colors.onSurfaceVariant
                            },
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
                        style = OrbitTheme.typography.bodySmall,
                        color = OrbitTheme.colors.onSurfaceVariant.copy(
                            alpha = if (extension.enabled) 1f else OrbitAlphas.Placeholder
                        ),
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

            OrbitGroupDivider(insetStart = false)

            OrbitSheetSwitchRow(
                title = stringResource(R.string.extensions_private_toggle),
                subtitle = if (!extension.allowsPrivateBrowsingToggle) {
                    stringResource(R.string.extensions_badge_no_private)
                } else null,
                icon = Icons.Outlined.Lock,
                checked = extension.allowedInPrivateBrowsing && extension.allowsPrivateBrowsingToggle,
                enabled = extension.allowsPrivateBrowsingToggle,
                onCheckedChange = onTogglePrivate,
                testTag = "extension_private_toggle_${extension.id}",
                modifier = Modifier.padding(horizontal = OrbitSpacing.xs, vertical = OrbitSpacing.xxs)
            )

            OrbitGroupDivider(insetStart = false)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OrbitSpacing.xs, vertical = OrbitSpacing.xxs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OrbitGhostButton(
                    text = stringResource(R.string.extensions_permissions_action),
                    icon = Icons.Outlined.Security,
                    onClick = onOpenPermissions,
                    modifier = Modifier
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extension_permissions_${extension.id}")
                )
                if (hasOptions) {
                    OrbitGhostButton(
                        text = stringResource(R.string.extensions_open_options),
                        icon = Icons.Outlined.Tune,
                        enabled = extension.enabled,
                        onClick = onOpenOptions,
                        modifier = Modifier
                            .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                            .testTag("extension_options_${extension.id}")
                    )
                }
                if (hasPopupAction) {
                    OrbitGhostButton(
                        text = stringResource(R.string.extensions_open_popup),
                        icon = Icons.AutoMirrored.Outlined.OpenInNew,
                        enabled = extension.enabled,
                        onClick = onOpenAction,
                        modifier = Modifier
                            .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                            .testTag("extension_action_${extension.id}")
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(
                    onClick = onRequestUninstall,
                    modifier = Modifier.testTag("extension_uninstall_${extension.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = OrbitTheme.colors.error,
                        modifier = Modifier.size(OrbitSizes.IconStandard)
                    )
                }
            }
        }
    }
}
