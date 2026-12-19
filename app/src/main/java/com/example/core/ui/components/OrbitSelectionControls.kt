package com.example.core.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    activeTint: Color = OrbitTheme.colors.primary
) {
    val palette = OrbitTheme.palette
    Switch(
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = OrbitTheme.colors.onPrimary,
            checkedTrackColor = activeTint,
            uncheckedThumbColor = OrbitTheme.colors.onSurfaceVariant,
            uncheckedTrackColor = palette.tile,
            uncheckedBorderColor = palette.hairline
        ),
        modifier = modifier.scale(OrbitSizes.SwitchScale)
    )
}

@Composable
fun OrbitCompactSwitchTile(
    label: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    activeTint: Color = OrbitTheme.colors.primary
) {
    val tint = when {
        !enabled -> OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledBorder)
        checked -> OrbitTheme.colors.onSurface
        else -> OrbitTheme.colors.onSurfaceVariant
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        OrbitSheetPanel(
            modifier = modifier,
            selected = false,
            onClick = if (enabled) {
                { onCheckedChange(!checked) }
            } else {
                null
            }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(OrbitSizes.CompactTileHeight)
                    .padding(horizontal = OrbitSpacing.ten),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(OrbitSizes.IconAction)
                    )
                    Text(
                        text = label,
                        style = OrbitTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (enabled) {
                            OrbitTheme.colors.onSurface
                        } else {
                            OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContainer)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
    }
}

@Composable
fun OrbitSettingSwitchRow(
    title: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    enabled: Boolean = true,
    activeTint: Color = OrbitTheme.colors.primary
) {
    OrbitSurfaceCard(
        modifier = modifier,
        onClick = if (enabled) {
            { onCheckedChange(!checked) }
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.ten),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(OrbitSizes.IconBoxMedium),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (checked) OrbitTheme.colors.onSurface else OrbitTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(OrbitSizes.IconMenu)
                    )
                }
                Spacer(modifier = Modifier.width(OrbitSpacing.sm))
                Column {
                    Text(
                        text = title,
                        style = OrbitTheme.typography.titleSmall,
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
            Spacer(modifier = Modifier.width(OrbitSpacing.sm))
            OrbitSwitch(
                checked = checked,
                enabled = enabled,
                activeTint = activeTint,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag)
            )
        }
    }
}

@Composable
fun OrbitCheckboxRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    checkboxTestTag: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = OrbitSizes.MenuRowMinHeight)
            .clip(OrbitShapeTokens.Row)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = OrbitSpacing.xs, vertical = OrbitSpacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = CheckboxDefaults.colors(
                checkedColor = OrbitTheme.colors.primary,
                checkmarkColor = OrbitTheme.colors.onPrimary
            ),
            modifier = if (checkboxTestTag != null) Modifier.testTag(checkboxTestTag) else Modifier
        )
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (enabled) {
                    OrbitTheme.colors.onSurfaceVariant
                } else {
                    OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContainer)
                },
                modifier = Modifier.size(OrbitSizes.IconMedium)
            )
            Spacer(modifier = Modifier.width(OrbitSpacing.ten))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = OrbitTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) {
                    OrbitTheme.colors.onSurface
                } else {
                    OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledTextSoft)
                },
                maxLines = 2,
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
        if (trailing != null) {
            Spacer(modifier = Modifier.width(OrbitSpacing.compact))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                content = trailing
            )
        }
    }
}

@Composable
fun OrbitRadioOptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    radioTestTag: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
            .clip(OrbitShapeTokens.Row)
            .clickable(onClick = onClick)
            .padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.compact),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(
                selectedColor = OrbitTheme.colors.primary,
                unselectedColor = OrbitTheme.colors.onSurfaceVariant
            ),
            modifier = if (radioTestTag != null) Modifier.testTag(radioTestTag) else Modifier
        )
        Spacer(modifier = Modifier.width(OrbitSpacing.compact))
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (selected) OrbitTheme.colors.onSurface else OrbitTheme.colors.onSurfaceVariant,
                modifier = Modifier.size(OrbitSizes.IconMedium)
            )
            Spacer(modifier = Modifier.width(OrbitSpacing.ten))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = OrbitTheme.typography.bodyLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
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
    }
}

@Composable
fun OrbitSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val palette = OrbitTheme.palette
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        enabled = enabled,
        colors = SliderDefaults.colors(
            thumbColor = OrbitTheme.colors.primary,
            activeTrackColor = OrbitTheme.colors.primary,
            inactiveTrackColor = palette.tile
        ),
        modifier = modifier
    )
}
