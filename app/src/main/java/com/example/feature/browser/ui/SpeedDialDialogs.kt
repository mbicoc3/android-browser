package com.example.feature.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.OrbitClipboardHelper
import com.example.core.common.UrlUtils
import com.example.core.datastore.DEFAULT_SPEED_DIAL_COLLECTIONS
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitTextField
import com.example.feature.browser.model.SpeedDialShortcut

@Composable
fun AddSpeedDialDialog(
    collectionNames: List<String> = DEFAULT_SPEED_DIAL_COLLECTIONS,
    defaultCollectionIndex: Int = 0,
    onDismiss: () -> Unit,
    onConfirm: (title: String, url: String, collectionIndex: Int) -> Unit
) {
    SpeedDialEditorDialog(
        dialogTitle = stringResource(R.string.shortcut_add_title),
        confirmText = stringResource(R.string.action_add),
        icon = Icons.Outlined.Add,
        initialTitle = "",
        initialUrl = "",
        collectionNames = collectionNames,
        defaultCollectionIndex = defaultCollectionIndex,
        onDismiss = onDismiss,
        onConfirm = onConfirm
    )
}

@Composable
fun EditSpeedDialDialog(
    shortcut: SpeedDialShortcut,
    collectionNames: List<String> = DEFAULT_SPEED_DIAL_COLLECTIONS,
    onDismiss: () -> Unit,
    onConfirm: (title: String, url: String, collectionIndex: Int) -> Unit
) {
    SpeedDialEditorDialog(
        dialogTitle = stringResource(R.string.shortcut_edit_title),
        confirmText = stringResource(R.string.action_save),
        icon = Icons.Outlined.Edit,
        initialTitle = shortcut.title,
        initialUrl = shortcut.url,
        collectionNames = collectionNames,
        defaultCollectionIndex = shortcut.collectionIndex,
        onDismiss = onDismiss,
        onConfirm = onConfirm
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedDialEditorDialog(
    dialogTitle: String,
    confirmText: String,
    icon: ImageVector,
    initialTitle: String,
    initialUrl: String,
    collectionNames: List<String>,
    defaultCollectionIndex: Int,
    onDismiss: () -> Unit,
    onConfirm: (title: String, url: String, collectionIndex: Int) -> Unit
) {
    val collections = if (collectionNames.isNotEmpty()) collectionNames else DEFAULT_SPEED_DIAL_COLLECTIONS
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var selectedCollection by remember(defaultCollectionIndex, collections.size) {
        mutableIntStateOf(defaultCollectionIndex.coerceIn(0, (collections.size - 1).coerceAtLeast(0)))
    }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val hasClipboardText = if (url.isBlank()) {
        OrbitClipboardHelper.hasClipboardText(context, clipboardManager)
    } else {
        false
    }
    val normalizedUrl = remember(url) { UrlUtils.normalizeShortcutUrl(url) }
    val hasUrlError = url.isNotBlank() && normalizedUrl == null

    OrbitDialog(
        onDismissRequest = onDismiss,
        title = dialogTitle,
        icon = icon,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .testTag("speed_dial_editor_cancel")
            )
            OrbitPrimaryButton(
                text = confirmText,
                onClick = {
                    val validUrl = normalizedUrl ?: return@OrbitPrimaryButton
                    onConfirm(title.trim(), validUrl, selectedCollection)
                },
                enabled = normalizedUrl != null,
                modifier = Modifier
                    .weight(1f)
                    .testTag("speed_dial_editor_confirm")
            )
        }
    ) {
        OrbitTextField(
            value = title,
            onValueChange = { title = it },
            label = "Name",
            placeholder = "GitHub",
            singleLine = true,
            modifier = Modifier.testTag("speed_dial_name_input")
        )
        OrbitTextField(
            value = url,
            onValueChange = { url = it },
            label = "Website URL",
            placeholder = "https://github.com",
            singleLine = true,
            isError = hasUrlError,
            trailingIcon = if (url.isBlank() && hasClipboardText) {
                {
                    IconButton(
                        onClick = {
                            val rawClip = OrbitClipboardHelper.readClipboardText(context, clipboardManager)
                            if (rawClip.isNotBlank()) {
                                val normalized = UrlUtils.normalizeShortcutUrl(rawClip)
                                url = normalized ?: rawClip
                                if (normalized != null && title.isBlank()) {
                                    title = UrlUtils.extractHost(normalized).removePrefix("www.")
                                }
                            }
                        },
                        modifier = Modifier.testTag("speed_dial_paste_url_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentPasteGo,
                            contentDescription = stringResource(R.string.omnibox_action_paste_go),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                null
            },
            modifier = Modifier.testTag("speed_dial_url_input")
        )
        if (hasUrlError) {
            Text(
                text = stringResource(R.string.shortcut_invalid_url),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("speed_dial_url_error")
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            collections.forEachIndexed { idx, name ->
                OrbitSegmentPill(
                    label = name,
                    selected = selectedCollection == idx,
                    onClick = { selectedCollection = idx },
                    modifier = Modifier.testTag("speed_dial_collection_pill_$idx")
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeedDialShortcutActionsDialog(
    shortcut: SpeedDialShortcut,
    collectionNames: List<String>,
    onEdit: () -> Unit,
    onMoveToCollection: (Int) -> Unit,
    onRefreshIcon: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    OrbitDialog(
        onDismissRequest = onDismiss,
        title = shortcut.title,
        subtitle = shortcut.url,
        icon = Icons.Outlined.PushPin,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .testTag("speed_dial_action_cancel")
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.action_delete),
                icon = Icons.Outlined.DeleteOutline,
                isDestructive = true,
                onClick = onDelete,
                modifier = Modifier
                    .weight(1f)
                    .testTag("speed_dial_action_delete")
            )
        }
    ) { palette ->
        Text(
            text = stringResource(R.string.shortcut_actions_move_to),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            collectionNames.forEachIndexed { idx, name ->
                OrbitSegmentPill(
                    label = name,
                    selected = shortcut.collectionIndex == idx,
                    onClick = {
                        if (shortcut.collectionIndex != idx) {
                            onMoveToCollection(idx)
                        }
                    },
                    modifier = Modifier.testTag("speed_dial_move_collection_$idx")
                )
            }
        }
        HorizontalDivider(color = palette.innerDivider)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OrbitSecondaryButton(
                text = stringResource(R.string.shortcut_actions_edit),
                icon = Icons.Outlined.Edit,
                onClick = onEdit,
                modifier = Modifier
                    .weight(1f)
                    .testTag("speed_dial_action_edit")
            )
            OrbitSecondaryButton(
                text = stringResource(R.string.shortcut_actions_refresh_short),
                icon = Icons.Outlined.Refresh,
                onClick = onRefreshIcon,
                modifier = Modifier
                    .weight(1f)
                    .testTag("speed_dial_action_refresh")
            )
        }
    }
}

@Composable
internal fun RenameCollectionDialog(
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }

    OrbitDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.shortcut_rename_collection),
        icon = Icons.Outlined.Edit,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.action_save),
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("rename_collection_confirm")
            )
        }
    ) {
        OrbitTextField(
            value = name,
            onValueChange = { name = it },
            label = "Collection Name",
            singleLine = true,
            modifier = Modifier.testTag("rename_collection_input")
        )
    }
}
