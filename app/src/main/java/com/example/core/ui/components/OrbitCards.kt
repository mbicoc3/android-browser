package com.example.core.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitSectionHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = title,
        style = OrbitTheme.typography.labelLarge.copy(
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.5.sp,
            letterSpacing = 0.25.sp
        ),
        color = OrbitTheme.colors.onSurfaceVariant,
        modifier = modifier.padding(
            start = OrbitSpacing.xs,
            end = OrbitSpacing.xs,
            top = OrbitSpacing.xs,
            bottom = OrbitSpacing.xxs
        )
    )
}

@Composable
fun OrbitIconBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    accentColor: Color = OrbitTheme.colors.primary
) {
    val palette = OrbitTheme.palette
    val bgColor = if (active) {
        accentColor.copy(alpha = if (palette.isDark) 0.16f else 0.10f)
    } else {
        palette.tile
    }
    val tintColor = if (active) accentColor else OrbitTheme.colors.onSurfaceVariant
    Box(
        modifier = modifier
            .size(OrbitSizes.SettingsIconBox)
            .clip(OrbitShapeTokens.Row)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tintColor,
            modifier = Modifier.size(OrbitSizes.IconMedium)
        )
    }
}

@Composable
fun OrbitGroupDivider(
    modifier: Modifier = Modifier,
    insetStart: Boolean = true
) {
    HorizontalDivider(
        modifier = modifier.padding(
            start = if (insetStart) 60.dp else OrbitSpacing.md,
            end = OrbitSpacing.md
        ),
        thickness = OrbitBorders.Divider,
        color = OrbitTheme.palette.hairline
    )
}

@Composable
fun OrbitSettingNavRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null,
    accentColor: Color = OrbitTheme.colors.primary,
    infoText: String? = null,
    infoTestTag: String? = null,
    testTag: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .clickable(onClick = onClick)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.ten),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OrbitIconBadge(
            icon = icon,
            active = true,
            accentColor = accentColor
        )
        Spacer(modifier = Modifier.width(OrbitSpacing.sm + 2.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = OrbitTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = OrbitTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = OrbitTheme.typography.bodySmall,
                    color = OrbitTheme.colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!infoText.isNullOrBlank()) {
            OrbitInfoIconButton(
                title = title,
                infoText = infoText,
                testTag = infoTestTag
            )
        }
        if (!trailingText.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(OrbitSpacing.xs))
            Text(
                text = trailingText,
                style = OrbitTheme.typography.labelSmall,
                color = OrbitTheme.colors.onSurfaceVariant,
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.width(OrbitSpacing.xxs))
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.MutedOutline),
            modifier = Modifier.size(OrbitSizes.IconStandard)
        )
    }
}

@Composable
fun OrbitGroupedSwitchRow(
    title: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    enabled: Boolean = true,
    activeTint: Color = OrbitTheme.colors.primary,
    infoText: String? = null,
    infoTestTag: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.ten),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitIconBadge(
                icon = icon,
                active = checked && enabled,
                accentColor = activeTint
            )
            Spacer(modifier = Modifier.width(OrbitSpacing.sm + 2.dp))
            Column {
                Text(
                    text = title,
                    style = OrbitTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = OrbitTheme.colors.onSurface
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = OrbitTheme.typography.bodySmall,
                        color = OrbitTheme.colors.onSurfaceVariant
                    )
                }
            }
        }
        if (!infoText.isNullOrBlank()) {
            OrbitInfoIconButton(
                title = title,
                infoText = infoText,
                testTag = infoTestTag
            )
        } else {
            Spacer(modifier = Modifier.width(OrbitSpacing.sm))
        }
        OrbitSwitch(
            checked = checked,
            enabled = enabled,
            activeTint = activeTint,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
fun OrbitSurfaceCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = OrbitTheme.palette
    val resolvedBg by animateColorAsState(
        targetValue = when {
            containerColor != null -> containerColor
            selected -> palette.activeFill
            else -> palette.panel
        },
        animationSpec = tween(OrbitMotion.FastMs),
        label = "surface_card_bg"
    )
    val resolvedBorder = BorderStroke(
        width = if (selected) OrbitBorders.SelectedCard else OrbitBorders.Hairline,
        color = if (selected) accentColor else palette.hairline
    )
    val colors = CardDefaults.cardColors(containerColor = resolvedBg)
    val shape = OrbitShapeTokens.Card

    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            colors = colors,
            border = resolvedBorder,
            elevation = CardDefaults.cardElevation(defaultElevation = OrbitElevations.None),
            content = content
        )
    } else {
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            colors = colors,
            border = resolvedBorder,
            elevation = CardDefaults.cardElevation(defaultElevation = OrbitElevations.None),
            content = content
        )
    }
}

@Composable
fun OrbitSelectableOptionCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingBadgeText: String? = null
) {
    OrbitSheetPanel(
        selected = selected,
        onClick = onClick,
        accentColor = accentColor,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = OrbitSizes.RowMinHeight)
                .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.ten),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.ten)
        ) {
            if (leadingContent != null) {
                leadingContent()
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) OrbitTheme.colors.onSurface else OrbitTheme.colors.onSurfaceVariant,
                    modifier = Modifier.size(OrbitSizes.IconMedium)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = OrbitTheme.typography.titleSmall.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = OrbitTheme.colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = OrbitTheme.typography.bodySmall,
                        color = OrbitTheme.colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!trailingBadgeText.isNullOrBlank()) {
                OrbitBadgeChip(
                    text = trailingBadgeText,
                    accentColor = if (selected) accentColor else null
                )
            } else if (selected) {
                Box(
                    modifier = Modifier
                        .size(OrbitSizes.IconStandard)
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "Selected",
                        tint = OrbitTheme.colors.onSurface,
                        modifier = Modifier.size(OrbitSizes.IconAction)
                    )
                }
            }
        }
    }
}

@Composable
fun OrbitNoticeBanner(
    text: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val palette = OrbitTheme.palette
    val bannerSurface = @Composable {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.ten),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.ten)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(OrbitSizes.IconStandard)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = text,
                    style = OrbitTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = OrbitTheme.colors.onSurface
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = OrbitTheme.typography.bodySmall,
                        color = OrbitTheme.colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailing != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    content = trailing
                )
            }
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = OrbitShapeTokens.Control,
            color = palette.panel,
            border = BorderStroke(OrbitBorders.Hairline, accentColor.copy(alpha = OrbitAlphas.SubtleBorder))
        ) {
            bannerSurface()
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = OrbitShapeTokens.Control,
            color = palette.panel,
            border = BorderStroke(OrbitBorders.Hairline, accentColor.copy(alpha = OrbitAlphas.SubtleBorder))
        ) {
            bannerSurface()
        }
    }
}
