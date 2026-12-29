package com.example.core.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.unit.Dp
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitMotion
import androidx.compose.ui.graphics.luminance
import com.example.core.ui.theme.OrbitOverlayWindowBarsEffect
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.theme.OrbitTheme

typealias OrbitSheetPalette = OrbitSurfacePalette

@Composable
fun rememberOrbitSheetPalette(): OrbitSheetPalette = rememberOrbitSurfacePalette()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    skipPartiallyExpanded: Boolean = true,
    scrollable: Boolean = true,
    applyImePadding: Boolean = true,
    horizontalPadding: Dp = OrbitSpacing.md,
    bottomPadding: Dp = OrbitSpacing.md,
    verticalSpacing: Dp = OrbitSpacing.ten,
    dragHandle: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.(OrbitSheetPalette) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
    val palette = OrbitTheme.palette
    val isDark = OrbitTheme.colors.surface.luminance() < 0.5f

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        modifier = modifier,
        shape = OrbitShapeTokens.SheetTop,
        containerColor = palette.canvas,
        contentColor = OrbitTheme.colors.onSurface,
        scrimColor = palette.scrim,
        tonalElevation = OrbitElevations.None,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = dragHandle ?: {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = OrbitSpacing.ten, bottom = OrbitSpacing.xs),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = OrbitSizes.DragHandleWidth, height = OrbitSizes.DragHandleHeight)
                        .clip(CircleShape)
                        .background(palette.handle)
                )
            }
        }
    ) {
        OrbitOverlayWindowBarsEffect(darkTheme = isDark)
        val scrollModifier = if (scrollable) {
            Modifier.verticalScroll(rememberScrollState())
        } else {
            Modifier
        }
        val imeModifier = if (applyImePadding) Modifier.imePadding() else Modifier
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(imeModifier)
                .then(scrollModifier)
                .navigationBarsPadding()
                .padding(horizontal = horizontalPadding)
                .padding(top = OrbitSpacing.xxs, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing)
        ) {
            content(palette)
        }
    }
}

@Composable
fun OrbitSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = OrbitSpacing.xxs, vertical = OrbitSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.ten)
    ) {
        if (leading != null) {
            Box(
                modifier = Modifier.size(OrbitSizes.IconBoxHeader),
                contentAlignment = Alignment.Center
            ) {
                leading()
            }
        } else if (icon != null) {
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.compact),
                content = trailing
            )
        }
    }
}

@Composable
fun OrbitSheetKicker(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text.uppercase(),
        style = OrbitTextStyles.SheetKicker,
        color = OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.Kicker),
        modifier = modifier.padding(horizontal = OrbitSpacing.xxs)
    )
}

@Composable
fun OrbitSheetPanel(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = OrbitTheme.palette
    val containerColor by animateColorAsState(
        targetValue = if (selected) palette.activeFill else palette.panel,
        animationSpec = tween(OrbitMotion.FastMs),
        label = "sheet_panel_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accentColor.copy(alpha = OrbitAlphas.ActiveBorder) else palette.hairline,
        animationSpec = tween(OrbitMotion.FastMs),
        label = "sheet_panel_border"
    )
    val shape = OrbitShapeTokens.Panel
    val border = BorderStroke(
        width = if (selected) OrbitBorders.Focused else OrbitBorders.Divider,
        color = borderColor
    )

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = border
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = border
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
fun OrbitSheetSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null
) = OrbitSegmentPill(
    label = label,
    selected = selected,
    onClick = onClick,
    modifier = modifier,
    leadingIcon = leadingIcon
)

@Composable
fun OrbitSheetPagerTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "sheet_tab"
) {
    val palette = OrbitTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = OrbitShapeTokens.Control,
        color = palette.panel
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, label ->
                val isSelected = selectedIndex == index
                val tabBg by animateColorAsState(
                    targetValue = if (isSelected) palette.activeFill else Color.Transparent,
                    animationSpec = tween(OrbitMotion.FastMs),
                    label = "pager_tab_bg"
                )
                Surface(
                    onClick = { onSelectTab(index) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${testTagPrefix}_${label.lowercase()}"),
                    shape = OrbitShapeTokens.TabIndicator,
                    color = tabBg,
                    border = if (isSelected) BorderStroke(OrbitBorders.Divider, palette.hairline) else null
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = OrbitSpacing.compact, horizontal = OrbitSpacing.compact),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = OrbitTextStyles.PillLabel.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (isSelected) {
                                OrbitTheme.colors.onSurface
                            } else {
                                OrbitTheme.colors.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun OrbitSheetHairlineDivider(
    modifier: Modifier = Modifier,
    insetStart: Boolean = true
) {
    val palette = OrbitTheme.palette
    HorizontalDivider(
        modifier = modifier.padding(
            start = if (insetStart) OrbitSizes.DividerInsetStart else OrbitSizes.DividerInsetEdge,
            end = OrbitSizes.DividerInsetEdge
        ),
        thickness = OrbitBorders.Divider,
        color = palette.innerDivider
    )
}

@Composable
fun OrbitSheetPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null
) = OrbitPrimaryButton(
    text = text,
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    icon = icon
)

@Composable
fun OrbitSheetSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) = OrbitSecondaryButton(
    text = text,
    onClick = onClick,
    modifier = modifier,
    icon = icon,
    contentPadding = PaddingValues(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.xxs * 0)
)
