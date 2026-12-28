package com.example.feature.extensions.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetKicker
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSheetSwitchRow
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.extensions.engine.ExtensionPermissionCatalog
import com.example.feature.extensions.model.ExtensionPermissionPromptUi

@Composable
fun ExtensionPermissionDialog(
    prompt: ExtensionPermissionPromptUi,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onAllowWithPrivateOption: ((Boolean) -> Unit)? = null,
    onAllowWithOptions: ((allowPrivate: Boolean, allowTechnicalData: Boolean) -> Unit)? = null
) {
    var allowInPrivateTabs by remember(prompt.requestId) { mutableStateOf(false) }
    var allowTechnicalData by remember(prompt.requestId) { mutableStateOf(false) }

    val titleText = when {
        prompt.isUpdate -> stringResource(R.string.extensions_prompt_update_title)
        prompt.isOptionalPrompt -> stringResource(R.string.extensions_prompt_optional_title)
        else -> stringResource(R.string.extensions_prompt_title)
    }
    val allowButtonText = when {
        prompt.isUpdate -> stringResource(R.string.extensions_prompt_update_action)
        prompt.isOptionalPrompt -> stringResource(R.string.site_permissions_action_allow)
        else -> stringResource(R.string.extensions_prompt_allow)
    }
    val subtitleText = buildString {
        append(prompt.name)
        if (prompt.version.isNotBlank()) {
            append(" · v")
            append(prompt.version)
        }
    }

    val hasAnyItems = prompt.permissions.isNotEmpty() ||
        prompt.origins.isNotEmpty() ||
        prompt.dataCollectionPermissions.isNotEmpty()

    OrbitDialog(
        onDismissRequest = onDeny,
        title = titleText,
        subtitle = subtitleText,
        icon = Icons.Outlined.Extension,
        maxBodyHeight = 460.dp,
        modifier = Modifier.testTag("extension_permission_dialog"),
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDeny,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                    .testTag("extension_prompt_deny")
            )
            OrbitPrimaryButton(
                text = allowButtonText,
                onClick = {
                    when {
                        onAllowWithOptions != null ->
                            onAllowWithOptions(allowInPrivateTabs, allowTechnicalData)
                        onAllowWithPrivateOption != null ->
                            onAllowWithPrivateOption(allowInPrivateTabs)
                        else -> onAllow()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                    .testTag("extension_prompt_allow")
            )
        }
    ) { _ ->
        if (!prompt.creatorName.isNullOrBlank() || prompt.isRecommended || prompt.isVerifiedSigned) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!prompt.creatorName.isNullOrBlank()) {
                    Text(
                        text = prompt.creatorName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                if (prompt.isRecommended) {
                    OrbitBadgeChip(
                        text = stringResource(R.string.extensions_badge_recommended),
                        isSubtle = true
                    )
                } else if (prompt.isVerifiedSigned) {
                    OrbitBadgeChip(
                        text = stringResource(R.string.extensions_badge_verified),
                        isSubtle = true
                    )
                }
            }
        }

        if (!hasAnyItems) {
            OrbitSheetPanel {
                Text(
                    text = stringResource(R.string.extensions_prompt_no_special_perms),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        } else {
            if (prompt.permissions.isNotEmpty()) {
                OrbitSheetKicker(text = stringResource(R.string.extensions_prompt_permissions))
                OrbitSheetPanel {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        prompt.permissions.forEach { permission ->
                            PermissionDetailRow(
                                icon = Icons.Outlined.VerifiedUser,
                                description = ExtensionPermissionCatalog.describePermission(permission),
                                rawKey = permission
                            )
                        }
                    }
                }
            }
            if (prompt.origins.isNotEmpty()) {
                OrbitSheetKicker(text = stringResource(R.string.extensions_prompt_origins))
                OrbitSheetPanel {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        prompt.origins.forEach { origin ->
                            PermissionDetailRow(
                                icon = Icons.Outlined.Language,
                                description = ExtensionPermissionCatalog.describeOrigin(origin),
                                rawKey = origin
                            )
                        }
                    }
                }
            }
            if (prompt.dataCollectionPermissions.isNotEmpty()) {
                OrbitSheetKicker(text = stringResource(R.string.extensions_prompt_data_collection))
                OrbitSheetPanel {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        prompt.dataCollectionPermissions.forEach { dataPerm ->
                            PermissionDetailRow(
                                icon = Icons.Outlined.Analytics,
                                description = ExtensionPermissionCatalog.describeDataCollection(dataPerm),
                                rawKey = dataPerm
                            )
                        }
                    }
                }
            }
        }

        if (prompt.isInstallPrompt) {
            OrbitSheetPanel {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OrbitSheetSwitchRow(
                        icon = Icons.Outlined.Lock,
                        title = stringResource(R.string.extensions_private_toggle),
                        checked = allowInPrivateTabs,
                        onCheckedChange = { allowInPrivateTabs = it },
                        testTag = "extension_prompt_private_switch",
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                    if (prompt.requestsTechnicalDataConsent) {
                        OrbitSheetSwitchRow(
                            icon = Icons.Outlined.Analytics,
                            title = stringResource(R.string.extensions_technical_data_toggle),
                            checked = allowTechnicalData,
                            onCheckedChange = { allowTechnicalData = it },
                            testTag = "extension_prompt_technical_data_switch",
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionDetailRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    rawKey: String
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(14.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = rawKey,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
