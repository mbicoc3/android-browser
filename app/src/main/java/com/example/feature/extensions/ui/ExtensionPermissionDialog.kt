package com.example.feature.extensions.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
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
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetKicker
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSheetSwitchRow
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.extensions.model.ExtensionPermissionPromptUi

@Composable
fun ExtensionPermissionDialog(
    prompt: ExtensionPermissionPromptUi,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onAllowWithPrivateOption: ((Boolean) -> Unit)? = null
) {
    var allowInPrivateTabs by remember(prompt.requestId) { mutableStateOf(false) }
    val titleText = if (prompt.isUpdate) {
        stringResource(R.string.extensions_prompt_update_title)
    } else {
        stringResource(R.string.extensions_prompt_title)
    }
    val subtitleText = if (prompt.version.isNotBlank()) {
        "${prompt.name} · v${prompt.version}"
    } else {
        prompt.name
    }

    OrbitDialog(
        onDismissRequest = onDeny,
        title = titleText,
        subtitle = subtitleText,
        icon = Icons.Outlined.Extension,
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
                text = stringResource(R.string.extensions_prompt_allow),
                onClick = {
                    if (onAllowWithPrivateOption != null) {
                        onAllowWithPrivateOption(allowInPrivateTabs)
                    } else {
                        onAllow()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                    .testTag("extension_prompt_allow")
            )
        }
    ) { _ ->
        if (prompt.permissions.isEmpty() && prompt.origins.isEmpty()) {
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
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        prompt.permissions.forEach { permission ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(15.dp)
                                )
                                Text(
                                    text = permission,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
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
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        prompt.origins.forEach { origin ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Language,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(15.dp)
                                )
                                Text(
                                    text = origin,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        if (prompt.isInstallPrompt) {
            OrbitSheetPanel {
                OrbitSheetSwitchRow(
                    icon = Icons.Outlined.Lock,
                    title = stringResource(R.string.extensions_private_toggle),
                    checked = allowInPrivateTabs,
                    onCheckedChange = { allowInPrivateTabs = it },
                    testTag = "extension_prompt_private_switch",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                )
            }
        }
    }
}
