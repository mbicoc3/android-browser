package com.example.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitSpacing

/**
 * Renders a compact visual pill/button [Surface] inside a single clickable node whose
 * interactive hit area expands to at least [OrbitSpacing.touchTargetMin] (48.dp) whenever
 * parent constraints allow.
 *
 * The Material ripple is clipped to [shape] on the inner visual container while keeping
 * one merged semantics node for TalkBack and Compose UI tests.
 */
@Composable
internal fun OrbitTouchTargetSurface(
    onClick: () -> Unit,
    shape: Shape,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Button,
    isSelected: Boolean? = null,
    border: BorderStroke? = null,
    visualHeight: Dp? = null,
    contentPadding: PaddingValues = PaddingValues(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Center,
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val density = LocalDensity.current
    val minTouchPx = with(density) { OrbitSpacing.touchTargetMin.roundToPx() }
    val visualHeightPx = visualHeight?.let { with(density) { it.roundToPx() } }

    Layout(
        modifier = modifier
            .then(
                if (isSelected != null) {
                    Modifier.semantics { this.selected = isSelected }
                } else {
                    Modifier
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = role,
                onClick = onClick
            ),
        content = {
            Surface(
                shape = shape,
                color = containerColor,
                contentColor = contentColor,
                border = border,
                shadowElevation = OrbitElevations.None
            ) {
                Row(
                    modifier = Modifier
                        .indication(interactionSource, ripple())
                        .padding(contentPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = horizontalArrangement,
                    content = content
                )
            }
        }
    ) { measurables, constraints ->
        val child = measurables.first()
        val childMinHeight = visualHeightPx?.coerceIn(
            minimumValue = constraints.minHeight.coerceAtMost(visualHeightPx),
            maximumValue = constraints.maxHeight
        ) ?: constraints.minHeight
        val placeable = child.measure(
            constraints.copy(minHeight = childMinHeight)
        )
        val layoutWidth = maxOf(placeable.width, minTouchPx).coerceIn(
            constraints.minWidth,
            constraints.maxWidth
        )
        val layoutHeight = maxOf(placeable.height, minTouchPx).coerceIn(
            constraints.minHeight,
            constraints.maxHeight
        )
        layout(layoutWidth, layoutHeight) {
            placeable.placeRelative(
                x = (layoutWidth - placeable.width) / 2,
                y = (layoutHeight - placeable.height) / 2
            )
        }
    }
}
