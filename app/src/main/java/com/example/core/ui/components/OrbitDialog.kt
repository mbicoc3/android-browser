package com.example.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import androidx.compose.ui.graphics.luminance
import com.example.core.ui.theme.OrbitOverlayWindowBarsEffect
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    isDestructive: Boolean = false,
    iconTint: Color = if (isDestructive) OrbitTheme.colors.error else OrbitTheme.colors.onSurfaceVariant,
    showCloseButton: Boolean = false,
    scrollable: Boolean = true,
    maxWidth: Dp = OrbitSizes.DialogMaxWidth,
    maxBodyHeight: Dp = OrbitSizes.DialogMaxBodyHeight,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.(OrbitSurfacePalette) -> Unit
) {
    val palette = OrbitTheme.palette
    val isDark = OrbitTheme.colors.surface.luminance() < 0.5f

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        OrbitOverlayWindowBarsEffect(darkTheme = isDark)
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .imePadding()
                .padding(horizontal = OrbitSpacing.section, vertical = OrbitSpacing.md)
                .widthIn(max = maxWidth),
            shape = OrbitShapeTokens.Dialog,
            color = palette.canvas,
            contentColor = OrbitTheme.colors.onSurface,
            tonalElevation = OrbitElevations.None,
            shadowElevation = OrbitElevations.Dialog,
            border = BorderStroke(OrbitBorders.Hairline, palette.hairline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.md),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.ten)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.ten)
                ) {
                    if (icon != null) {
                        Box(
                            modifier = Modifier.size(OrbitSizes.IconBoxHeader),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(OrbitSizes.IconStandard)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = OrbitTextStyles.SheetTitle,
                            color = OrbitTheme.colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = OrbitTheme.typography.labelSmall,
                                color = OrbitTheme.colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (showCloseButton) {
                        IconButton(
                            onClick = onDismissRequest,
                            modifier = Modifier.size(OrbitSizes.DialogCloseButton)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = OrbitTheme.colors.onSurfaceVariant,
                                modifier = Modifier.size(OrbitSizes.IconMedium)
                            )
                        }
                    }
                }

                val bodyModifier = if (scrollable) {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = maxBodyHeight)
                        .verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxWidth()
                }
                Column(
                    modifier = bodyModifier,
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    content(palette)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }
    }
}

@Composable
fun OrbitConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissText: String = stringResource(R.string.action_cancel),
    icon: ImageVector? = Icons.Outlined.WarningAmber,
    isDestructive: Boolean = true,
    confirmEnabled: Boolean = true,
    confirmTestTag: String? = null,
    acknowledgeText: String? = null,
    acknowledged: Boolean = false,
    onAcknowledgedChange: ((Boolean) -> Unit)? = null
) {
    OrbitDialog(
        onDismissRequest = onDismiss,
        title = title,
        icon = icon,
        isDestructive = isDestructive,
        modifier = modifier,
        actions = {
            OrbitSecondaryButton(
                text = dismissText,
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = confirmText,
                onClick = onConfirm,
                enabled = confirmEnabled && (acknowledgeText == null || acknowledged),
                isDestructive = isDestructive,
                modifier = Modifier
                    .weight(1f)
                    .then(if (confirmTestTag != null) Modifier.testTag(confirmTestTag) else Modifier)
            )
        }
    ) { _ ->
        Text(
            text = message,
            style = OrbitTheme.typography.bodyMedium,
            color = OrbitTheme.colors.onSurfaceVariant
        )
        if (!acknowledgeText.isNullOrBlank() && onAcknowledgedChange != null) {
            OrbitSheetPanel {
                OrbitCheckboxRow(
                    title = acknowledgeText,
                    checked = acknowledged,
                    onCheckedChange = onAcknowledgedChange,
                    modifier = Modifier.padding(horizontal = OrbitSpacing.xs, vertical = OrbitSpacing.xxs)
                )
            }
        }
    }
}
