package com.example.core.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitPopupMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, OrbitSpacing.xs),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = OrbitTheme.palette
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        modifier = modifier.widthIn(min = OrbitSizes.PopupMinWidth, max = OrbitSizes.PopupMaxWidth),
        shape = OrbitShapeTokens.Popup,
        containerColor = palette.canvas,
        tonalElevation = OrbitElevations.None,
        shadowElevation = OrbitElevations.Popup,
        border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
        content = content
    )
}

@Composable
fun OrbitPopupMenuItem(
    text: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    iconBitmap: Bitmap? = null,
    iconPainter: Painter? = null,
    iconTint: Color = if (active) OrbitTheme.colors.onSurface else OrbitTheme.colors.onSurfaceVariant,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val effectiveTint = if (enabled) {
        iconTint
    } else {
        OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledMenuIcon)
    }
    val imageBitmap = remember(iconBitmap) { iconBitmap?.asImageBitmap() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = OrbitSizes.MenuRowMinHeight)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.compact),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.ten)
    ) {
        Box(
            modifier = Modifier.size(OrbitSizes.IconBoxSmall),
            contentAlignment = Alignment.Center
        ) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    modifier = Modifier
                        .size(OrbitSizes.IconMedium)
                        .clip(OrbitShapeTokens.Tiny)
                )
            } else if (iconPainter != null) {
                Icon(
                    painter = iconPainter,
                    contentDescription = null,
                    tint = effectiveTint,
                    modifier = Modifier.size(OrbitSizes.IconMedium)
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = effectiveTint,
                    modifier = Modifier.size(OrbitSizes.IconMenu)
                )
            }
        }
        Text(
            text = text,
            style = OrbitTheme.typography.bodySmall.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (enabled) {
                OrbitTheme.colors.onSurface
            } else {
                OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledText)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                content = trailing
            )
        }
    }
}

@Composable
fun OrbitPopupMenuDivider(modifier: Modifier = Modifier) {
    val palette = OrbitTheme.palette
    HorizontalDivider(
        modifier = modifier.padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.xs),
        thickness = OrbitBorders.Divider,
        color = palette.innerDivider
    )
}
