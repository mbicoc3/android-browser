package com.example.feature.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitTextField
import com.example.core.webengine.EngineConfirmActionKind
import com.example.core.webengine.EngineWebPromptRequest

@Composable
internal fun BrowserWebPromptHost(
    request: EngineWebPromptRequest?,
    onDismissed: () -> Unit
) {
    if (request == null) return

    var responded by remember(request) { mutableStateOf(false) }

    val cancelPrompt: () -> Unit = {
        if (!responded) {
            responded = true
            when (request) {
                is EngineWebPromptRequest.Choice -> request.onCancel()
                is EngineWebPromptRequest.DateTime -> request.onCancel()
                is EngineWebPromptRequest.Color -> request.onCancel()
                is EngineWebPromptRequest.Auth -> request.onCancel()
                is EngineWebPromptRequest.ConfirmAction -> request.onCancel()
            }
            onDismissed()
        }
    }

    DisposableEffect(request) {
        onDispose {
            if (!responded) {
                responded = true
                when (request) {
                    is EngineWebPromptRequest.Choice -> request.onCancel()
                    is EngineWebPromptRequest.DateTime -> request.onCancel()
                    is EngineWebPromptRequest.Color -> request.onCancel()
                    is EngineWebPromptRequest.Auth -> request.onCancel()
                    is EngineWebPromptRequest.ConfirmAction -> request.onCancel()
                }
            }
        }
    }

    when (request) {
        is EngineWebPromptRequest.Choice -> ChoicePromptSheet(
            request = request,
            onConfirm = { pickedIds ->
                if (!responded) {
                    responded = true
                    request.onConfirm(pickedIds)
                    onDismissed()
                }
            },
            onCancel = cancelPrompt
        )
        is EngineWebPromptRequest.DateTime -> DateTimePromptDialog(
            request = request,
            onConfirm = { formatted ->
                if (!responded) {
                    responded = true
                    request.onConfirm(formatted)
                    onDismissed()
                }
            },
            onCancel = cancelPrompt
        )
        is EngineWebPromptRequest.Color -> ColorPromptDialog(
            request = request,
            onConfirm = { hex ->
                if (!responded) {
                    responded = true
                    request.onConfirm(hex)
                    onDismissed()
                }
            },
            onCancel = cancelPrompt
        )
        is EngineWebPromptRequest.Auth -> AuthPromptDialog(
            request = request,
            onConfirm = { user, pass ->
                if (!responded) {
                    responded = true
                    request.onConfirm(user, pass)
                    onDismissed()
                }
            },
            onCancel = cancelPrompt
        )
        is EngineWebPromptRequest.ConfirmAction -> ConfirmActionPromptDialog(
            request = request,
            onConfirm = {
                if (!responded) {
                    responded = true
                    request.onConfirm()
                    onDismissed()
                }
            },
            onCancel = cancelPrompt
        )
    }
}

@Composable
private fun ChoicePromptSheet(
    request: EngineWebPromptRequest.Choice,
    onConfirm: (List<String>) -> Unit,
    onCancel: () -> Unit
) {
    val selectedIds = remember(request) {
        mutableStateListOf<String>().apply {
            addAll(request.items.filter { !it.isGroupHeader && !it.separator && it.selected }.map { it.id })
        }
    }
    val sheetTitle = request.title.ifBlank {
        stringResource(if (request.isMultiple) R.string.web_prompt_choice_multiple_title else R.string.web_prompt_choice_title)
    }
    val hostSubtitle = UrlUtils.extractHost(request.url).takeIf { it.isNotBlank() && it != "Start Page" }

    OrbitModalBottomSheet(
        onDismissRequest = onCancel,
        scrollable = false,
        modifier = Modifier.testTag("web_choice_prompt_sheet")
    ) { palette ->
        OrbitSheetHeader(
            title = sheetTitle,
            subtitle = hostSubtitle,
            icon = Icons.AutoMirrored.Outlined.ListAlt
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = OrbitSizes.ChoiceListMaxHeight)
                .clip(OrbitShapeTokens.Tile)
                .background(palette.tile)
        ) {
            itemsIndexed(
                items = request.items,
                key = { index, option -> "${index}_${option.id}" }
            ) { _, option ->
                when {
                    option.separator -> HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        color = palette.hairline
                    )
                    option.isGroupHeader -> Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    else -> {
                        val isSelected = selectedIds.contains(option.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .alpha(if (option.disabled) OrbitAlphas.DisabledContent else 1f)
                                .clickable(enabled = !option.disabled) {
                                    if (request.isMultiple) {
                                        if (isSelected) selectedIds.remove(option.id)
                                        else selectedIds.add(option.id)
                                    } else {
                                        onConfirm(listOf(option.id))
                                    }
                                }
                                .padding(
                                    start = if (option.isIndented) 28.dp else 14.dp,
                                    end = 14.dp,
                                    top = 8.dp,
                                    bottom = 8.dp
                                )
                                .testTag("choice_option_${option.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (request.isMultiple) {
                                Checkbox(checked = isSelected, onCheckedChange = null, enabled = !option.disabled)
                            } else {
                                RadioButton(selected = isSelected, onClick = null, enabled = !option.disabled)
                            }
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
        if (request.isMultiple) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OrbitSecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                )
                OrbitPrimaryButton(
                    text = stringResource(R.string.web_prompt_done),
                    onClick = { onConfirm(selectedIds.toList()) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("choice_prompt_done")
                )
            }
        }
    }
}

@Composable
private fun AuthPromptDialog(
    request: EngineWebPromptRequest.Auth,
    onConfirm: (username: String?, password: String) -> Unit,
    onCancel: () -> Unit
) {
    var username by remember(request) { mutableStateOf(request.defaultUsername) }
    var password by remember(request) { mutableStateOf("") }
    val hostLabel = UrlUtils.extractHost(request.url).ifBlank { request.url }

    OrbitDialog(
        onDismissRequest = onCancel,
        title = stringResource(if (request.isProxy) R.string.web_prompt_auth_proxy_title else R.string.web_prompt_auth_title),
        subtitle = hostLabel,
        icon = Icons.Outlined.Lock,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onCancel,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.js_dialog_ok),
                onClick = { onConfirm(if (request.onlyPassword) null else username, password) },
                modifier = Modifier.weight(1f)
            )
        }
    ) {
        if (request.message.isNotBlank()) {
            Text(text = request.message, style = MaterialTheme.typography.bodyMedium)
        }
        if (request.previousFailed) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = OrbitShapeTokens.Row,
                border = BorderStroke(OrbitBorders.Subtle, MaterialTheme.colorScheme.error.copy(alpha = OrbitAlphas.DisabledBorder))
            ) {
                Text(
                    text = stringResource(R.string.web_prompt_auth_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
        if (!request.onlyPassword) {
            OrbitTextField(
                value = username,
                onValueChange = { username = it },
                placeholder = stringResource(R.string.web_prompt_auth_username)
            )
        }
        OrbitTextField(
            value = password,
            onValueChange = { password = it },
            placeholder = stringResource(R.string.web_prompt_auth_password),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
    }
}

@Composable
private fun ConfirmActionPromptDialog(
    request: EngineWebPromptRequest.ConfirmAction,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val hostLabel = UrlUtils.extractHost(request.url).ifBlank { request.url }
    val meta = when (request.kind) {
        EngineConfirmActionKind.REPOST -> ConfirmUiMeta(
            R.string.web_prompt_repost_title,
            R.string.web_prompt_repost_message,
            R.string.web_prompt_repost_confirm,
            R.string.action_cancel,
            Icons.Outlined.Refresh
        )
        EngineConfirmActionKind.BEFORE_UNLOAD -> ConfirmUiMeta(
            R.string.web_prompt_before_unload_title,
            R.string.web_prompt_before_unload_message,
            R.string.web_prompt_before_unload_confirm,
            R.string.action_cancel,
            Icons.Outlined.WarningAmber
        )
        EngineConfirmActionKind.POPUP -> ConfirmUiMeta(
            R.string.web_prompt_popup_title,
            R.string.web_prompt_popup_message,
            R.string.web_prompt_popup_allow,
            R.string.action_cancel,
            Icons.AutoMirrored.Outlined.OpenInNew
        )
        EngineConfirmActionKind.FOLDER_UPLOAD -> ConfirmUiMeta(
            R.string.web_prompt_folder_title,
            R.string.web_prompt_folder_message,
            R.string.web_prompt_folder_confirm,
            R.string.action_cancel,
            Icons.Outlined.FolderOpen
        )
        EngineConfirmActionKind.SLOW_SCRIPT -> ConfirmUiMeta(
            R.string.web_prompt_slow_script_title,
            R.string.web_prompt_slow_script_message,
            R.string.web_prompt_slow_script_stop,
            R.string.web_prompt_slow_script_wait,
            Icons.Outlined.Speed
        )
        EngineConfirmActionKind.REDIRECT -> ConfirmUiMeta(
            R.string.web_prompt_redirect_title,
            R.string.web_prompt_redirect_message,
            R.string.web_prompt_redirect_allow,
            R.string.action_cancel,
            Icons.AutoMirrored.Outlined.OpenInNew
        )
    }

    OrbitDialog(
        onDismissRequest = onCancel,
        title = stringResource(meta.titleRes),
        subtitle = hostLabel,
        icon = meta.icon,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(meta.cancelRes),
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .testTag("confirm_prompt_cancel")
            )
            OrbitPrimaryButton(
                text = stringResource(meta.actionRes),
                onClick = onConfirm,
                modifier = Modifier
                    .weight(1f)
                    .testTag("confirm_prompt_allow")
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = stringResource(meta.msgRes), style = MaterialTheme.typography.bodyMedium)
            if (request.targetUrl.isNotBlank()) {
                Text(
                    text = request.targetUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.size(2.dp))
        }
    }
}

private data class ConfirmUiMeta(
    val titleRes: Int,
    val msgRes: Int,
    val actionRes: Int,
    val cancelRes: Int,
    val icon: ImageVector
)
