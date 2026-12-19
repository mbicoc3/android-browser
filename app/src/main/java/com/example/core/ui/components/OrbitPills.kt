package com.example.core.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.Dp
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    leadingBitmap: Bitmap? = null,
    leadingPainter: Painter? = null
) {
    val palette = OrbitTheme.palette
    val primary = OrbitTheme.colors.primary
    val imageBitmap = remember(leadingBitmap) { leadingBitmap?.asImageBitmap() }
    val bgColor by animateColorAsState(
        targetValue = when {
            !enabled -> palette.panel.copy(alpha = OrbitAlphas.DisabledContent)
            selected -> palette.activeFill
            else -> palette.panel
        },
        animationSpec = tween(OrbitMotion.FastMs),
        label = "orbit_segment_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color.Transparent
            selected -> primary.copy(alpha = OrbitAlphas.ActiveBorder)
            else -> palette.hairline
        },
        animationSpec = tween(OrbitMotion.FastMs),
        label = "orbit_segment_border"
    )
    val textColor = when {
        !enabled -> OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContent)
        selected -> OrbitTheme.colors.onSurface
        else -> OrbitTheme.colors.onSurfaceVariant
    }
    val iconColor = when {
        !enabled -> OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContent)
        selected -> OrbitTheme.colors.onSurface
        else -> OrbitTheme.colors.onSurfaceVariant
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.height(OrbitSizes.CapsuleHeight),
            shape = CircleShape,
            color = bgColor,
            border = BorderStroke(
                width = if (selected && enabled) OrbitBorders.ActivePill else OrbitBorders.Hairline,
                color = borderColor
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (imageBitmap != null) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        modifier = Modifier
                            .size(OrbitSizes.IconCompact)
                            .clip(OrbitShapeTokens.Micro)
                    )
                    Spacer(modifier = Modifier.width(OrbitSpacing.compact))
                } else if (leadingPainter != null) {
                    Icon(
                        painter = leadingPainter,
                        contentDescription = null,
                        tint = iconColor,
                        modifier = Modifier.size(OrbitSizes.IconSmall)
                    )
                    Spacer(modifier = Modifier.width(OrbitSizes.DotIndicator))
                } else if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = iconColor,
                        modifier = Modifier.size(OrbitSizes.IconSmall)
                    )
                    Spacer(modifier = Modifier.width(OrbitSizes.DotIndicator))
                }
                Text(
                    text = label,
                    style = OrbitTextStyles.PillLabel.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun OrbitActionPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    leadingBitmap: Bitmap? = null
) {
    OrbitSegmentPill(
        label = label,
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        leadingIcon = leadingIcon,
        leadingBitmap = leadingBitmap
    )
}

@Composable
fun OrbitBadgeChip(
    text: String,
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
    leadingIcon: ImageVector? = null,
    leadingDot: Boolean = false,
    isSubtle: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val palette = OrbitTheme.palette
    val containerColor = when {
        accentColor != null -> accentColor.copy(
            alpha = if (palette.isDark) OrbitAlphas.TintDark else OrbitAlphas.BadgeLight
        )
        isSubtle -> palette.panel
        else -> palette.tile
    }
    val contentColor = accentColor ?: if (isSubtle) {
        OrbitTheme.colors.onSurfaceVariant
    } else {
        OrbitTheme.colors.onSurface
    }
    val border = if (accentColor != null) {
        BorderStroke(OrbitBorders.Hairline, accentColor.copy(alpha = OrbitAlphas.BadgeBorder))
    } else {
        BorderStroke(OrbitBorders.Divider, palette.hairline)
    }

    val chipContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
        ) {
            if (leadingDot) {
                Box(
                    modifier = Modifier
                        .size(OrbitSizes.DotIndicator)
                        .clip(CircleShape)
                        .background(accentColor ?: OrbitTheme.colors.onSurfaceVariant)
                )
            } else if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(OrbitSizes.IconTiny)
                )
            }
            Text(
                text = text,
                style = OrbitTextStyles.Badge,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (onClick != null) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Surface(
                onClick = onClick,
                modifier = modifier,
                shape = OrbitShapeTokens.Chip,
                color = containerColor,
                border = border,
                content = chipContent
            )
        }
    } else {
        Surface(
            modifier = modifier,
            shape = OrbitShapeTokens.Chip,
            color = containerColor,
            border = border,
            content = chipContent
        )
    }
}

@Composable
fun OrbitSheetStatusPill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    val palette = OrbitTheme.palette
    val isNeutral = color == OrbitTheme.colors.onSurfaceVariant || color == OrbitTheme.colors.onSurface
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = if (isNeutral) {
            palette.panel
        } else {
            color.copy(alpha = if (palette.isDark) OrbitAlphas.TintDark else OrbitAlphas.StatusPillLight)
        },
        border = BorderStroke(
            OrbitBorders.Hairline,
            if (isNeutral) palette.hairline else color.copy(alpha = OrbitAlphas.StatusBorder)
        )
    ) {
        Text(
            text = text,
            style = OrbitTextStyles.Badge,
            color = color,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xxs)
        )
    }
}
