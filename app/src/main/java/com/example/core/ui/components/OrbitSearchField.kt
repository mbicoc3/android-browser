package com.example.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import com.example.R
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitFilterField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    testTag: String,
    modifier: Modifier = Modifier,
    onSearchAction: (() -> Unit)? = null
) {
    OrbitTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.testTag(testTag),
        placeholder = placeholder,
        singleLine = true,
        leadingIcon = {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.size(OrbitSizes.IconSearch)
            )
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.size(OrbitSizes.CompactIconButton)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.action_clear),
                            modifier = Modifier.size(OrbitSizes.IconCompact)
                        )
                    }
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearchAction?.invoke() })
    )
}

@Composable
fun OrbitSearchPillSurface(
    focused: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = OrbitSizes.OmniboxHeight,
    shape: Shape = OrbitShapeTokens.Omnibox,
    containerColor: Color = OrbitTheme.colors.surfaceVariant,
    borderColor: Color = OrbitTheme.colors.outline.copy(alpha = OrbitAlphas.MutedOutline),
    focusedBorderColor: Color = OrbitTheme.colors.primary,
    shadowElevation: Dp = OrbitElevations.None,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.height(height),
        shape = shape,
        color = containerColor,
        border = BorderStroke(
            width = if (focused) OrbitBorders.Focused else OrbitBorders.Hairline,
            color = if (focused) focusedBorderColor else borderColor
        ),
        shadowElevation = shadowElevation
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            content()
        }
    }
}
