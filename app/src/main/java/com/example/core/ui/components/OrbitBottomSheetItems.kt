package com.example.core.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitSheetBentoTile(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val palette = OrbitTheme.palette
    val wellBg = when {
        !enabled -> palette.tile.copy(alpha = OrbitAlphas.DisabledContainer)
        selected -> palette.activeFill
        else -> palette.tile
    }
    val wellBorder = when {
        !enabled -> null
        selected -> androidx.compose.foundation.BorderStroke(
            width = com.example.core.ui.theme.OrbitBorders.Hairline,
            color = accentColor.copy(alpha = OrbitAlphas.BadgeBorder)
        )
        else -> androidx.compose.foundation.BorderStroke(
            width = com.example.core.ui.theme.OrbitBorders.Subtle,
            color = palette.hairline
        )
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = OrbitSizes.BentoTileMinHeight),
        shape = OrbitShapeTokens.Tile,
        color = Color.Transparent,
        border = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.xxs, vertical = OrbitSpacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.compact)
        ) {
            Surface(
                modifier = Modifier.size(OrbitSizes.BentoIconWell),
                shape = OrbitShapeTokens.Control,
                color = wellBg,
                border = wellBorder
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = when {
                            !enabled -> OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledIcon)
                            selected -> accentColor
                            else -> OrbitTheme.colors.onSurface
                        },
                        modifier = Modifier.size(OrbitSizes.IconStandard)
                    )
                }
            }
            Text(
                text = label,
                style = OrbitTextStyles.BentoLabel.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (enabled) {
                    OrbitTheme.colors.onSurface
                } else {
                    OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledText)
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun OrbitSheetActionRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = OrbitSizes.RowMinHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.compact),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.medium)
    ) {
        Box(
            modifier = Modifier.size(OrbitSizes.IconBoxMedium),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(OrbitSizes.IconStandard)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = OrbitTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = OrbitTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = OrbitTheme.typography.labelSmall,
                    color = OrbitTheme.colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
fun OrbitSheetSwitchRow(
    title: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    activeTint: Color = MaterialTheme.colorScheme.primary
) {
    val iconTint = when {
        !enabled -> OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledBorder)
        checked -> OrbitTheme.colors.onSurface
        else -> OrbitTheme.colors.onSurfaceVariant
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = OrbitSizes.RowMinHeight)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.compact),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.medium)
        ) {
            Box(
                modifier = Modifier.size(OrbitSizes.IconBoxMedium),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(OrbitSizes.IconStandard)
                )
            }
            Column {
                Text(
                    text = title,
                    style = OrbitTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = if (enabled) {
                        OrbitTheme.colors.onSurface
                    } else {
                        OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContainer)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = OrbitTheme.typography.labelSmall,
                        color = OrbitTheme.colors.onSurfaceVariant.copy(
                            alpha = if (enabled) 1f else OrbitAlphas.DisabledContainer
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(OrbitSpacing.xs))
        OrbitSwitch(
            checked = checked,
            enabled = enabled,
            activeTint = activeTint,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
