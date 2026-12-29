package com.example.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitFontSizes
import com.example.core.ui.theme.OrbitRadii
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.theme.OrbitTheme

typealias OrbitSurfacePalette = com.example.core.ui.theme.OrbitSurfacePalette

object OrbitControlTokens {
    val ControlHeight = OrbitSizes.ControlHeight
    val InputMinHeight = OrbitSizes.InputMinHeight
    val CapsuleHeight = OrbitSizes.CapsuleHeight
    val OmniboxHeight = OrbitSizes.OmniboxHeight
    val StartSearchHeight = OrbitSizes.StartSearchHeight
    val ControlCornerRadius = OrbitRadii.Control
    val SegmentCornerRadius = OrbitRadii.Segment
    val CardCornerRadius = OrbitRadii.Card
    val PanelCornerRadius = OrbitRadii.Panel
    val DialogCornerRadius = OrbitRadii.Dialog
    val PopupCornerRadius = OrbitRadii.Popup
    val SheetCornerRadius = OrbitRadii.Sheet
    val FabCornerRadius = OrbitRadii.Fab
    val HairlineWidth = OrbitBorders.Hairline
}

@Composable
@ReadOnlyComposable
fun rememberOrbitSurfacePalette(): OrbitSurfacePalette = OrbitTheme.palette

@Composable
fun OrbitPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    isLoading: Boolean = false,
    icon: ImageVector? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = OrbitSpacing.edge, vertical = OrbitSpacing.xxs * 0)
) {
    val palette = OrbitTheme.palette
    val containerColor = if (isDestructive) OrbitTheme.colors.error else OrbitTheme.colors.primary
    val contentColor = if (isDestructive) OrbitTheme.colors.onError else OrbitTheme.colors.onPrimary

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Button(
            onClick = onClick,
            enabled = enabled && !isLoading,
            modifier = modifier.height(OrbitSizes.ControlHeight),
            shape = OrbitShapeTokens.Control,
            colors = ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = palette.tile,
                disabledContentColor = OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledButtonText)
            ),
            elevation = ButtonDefaults.buttonElevation(
                defaultElevation = OrbitElevations.None,
                pressedElevation = OrbitElevations.None,
                disabledElevation = OrbitElevations.None
            ),
            contentPadding = contentPadding
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    strokeWidth = OrbitBorders.ProgressStroke,
                    color = contentColor,
                    modifier = Modifier.size(OrbitSizes.ProgressMini)
                )
                Spacer(modifier = Modifier.width(OrbitSpacing.compact))
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(OrbitSizes.IconAction)
                )
                Spacer(modifier = Modifier.width(OrbitSpacing.compact))
            }
            Text(
                text = text,
                style = OrbitTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun OrbitSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    isLoading: Boolean = false,
    icon: ImageVector? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = OrbitSpacing.edge, vertical = OrbitSpacing.xxs * 0)
) {
    val palette = OrbitTheme.palette
    val borderColor = when {
        !enabled -> palette.hairline.copy(alpha = OrbitAlphas.DisabledBorder)
        isDestructive -> OrbitTheme.colors.error.copy(alpha = OrbitAlphas.SubtleBorder)
        else -> palette.hairline
    }
    val containerColor = when {
        !enabled -> palette.panel.copy(alpha = OrbitAlphas.DisabledContainer)
        isDestructive -> OrbitTheme.colors.error.copy(alpha = if (palette.isDark) OrbitAlphas.DestructiveDark else OrbitAlphas.DestructiveLight)
        else -> palette.panel
    }
    val contentColor = when {
        !enabled -> OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContent)
        isDestructive -> OrbitTheme.colors.error
        else -> OrbitTheme.colors.onSurface
    }
    val iconTint = when {
        !enabled -> OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContent)
        isDestructive -> OrbitTheme.colors.error
        else -> OrbitTheme.colors.onSurfaceVariant
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled && !isLoading,
            modifier = modifier.height(OrbitSizes.ControlHeight),
            shape = OrbitShapeTokens.Control,
            border = BorderStroke(OrbitBorders.Hairline, borderColor),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = palette.panel.copy(alpha = OrbitAlphas.DisabledContainer),
                disabledContentColor = OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContent)
            ),
            contentPadding = contentPadding
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    strokeWidth = OrbitBorders.ProgressStroke,
                    color = iconTint,
                    modifier = Modifier.size(OrbitSizes.ProgressMini)
                )
                Spacer(modifier = Modifier.width(OrbitSpacing.compact))
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(OrbitSizes.IconAction)
                )
                Spacer(modifier = Modifier.width(OrbitSpacing.compact))
            }
            Text(
                text = text,
                style = OrbitTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun OrbitGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    icon: ImageVector? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = OrbitSpacing.ten, vertical = OrbitSpacing.xxs * 0)
) {
    val palette = OrbitTheme.palette
    val tint = if (isDestructive) OrbitTheme.colors.error else OrbitTheme.colors.onSurface

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        TextButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.height(OrbitSizes.ControlHeight),
            shape = OrbitShapeTokens.Control,
            colors = ButtonDefaults.textButtonColors(
                containerColor = if (isDestructive) {
                    OrbitTheme.colors.error.copy(
                        alpha = if (palette.isDark) OrbitAlphas.GhostDestructiveDark else OrbitAlphas.GhostDestructiveLight
                    )
                } else {
                    Color.Transparent
                },
                contentColor = tint,
                disabledContentColor = OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledContent)
            ),
            contentPadding = contentPadding
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(OrbitSizes.IconAction)
                )
                Spacer(modifier = Modifier.width(OrbitSizes.DotIndicator))
            }
            Text(
                text = text,
                style = OrbitTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun OrbitFloatingActionButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary
) {
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        shape = OrbitShapeTokens.Fab,
        containerColor = containerColor,
        contentColor = contentColor,
        elevation = FloatingActionButtonDefaults.elevation(
            defaultElevation = OrbitElevations.FabDefault,
            pressedElevation = OrbitElevations.FabPressed
        )
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription)
    }
}

@Composable
fun OrbitExtendedFloatingActionButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary
) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        shape = OrbitShapeTokens.Fab,
        containerColor = containerColor,
        contentColor = contentColor,
        elevation = FloatingActionButtonDefaults.elevation(
            defaultElevation = OrbitElevations.FabDefault,
            pressedElevation = OrbitElevations.FabPressed
        ),
        icon = { Icon(imageVector = icon, contentDescription = null) },
        text = {
            Text(
                text = text,
                style = OrbitTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    readOnly: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    textStyle: TextStyle = LocalTextStyle.current,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val palette = OrbitTheme.palette
    val primary = OrbitTheme.colors.primary
    val unfocusedContainer = palette.panel
    val focusedContainer = if (palette.isDark) palette.tile else palette.canvas
    val interactionSource = remember { MutableInteractionSource() }
    val shape = OrbitShapeTokens.Control
    val effectiveTextStyle = textStyle.merge(
        TextStyle(
            color = if (enabled) {
                OrbitTheme.colors.onSurface
            } else {
                OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.DisabledInput)
            },
            fontSize = OrbitFontSizes.Input
        )
    )
    val colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = focusedContainer,
        unfocusedContainerColor = unfocusedContainer,
        disabledContainerColor = unfocusedContainer.copy(alpha = OrbitAlphas.DisabledContainer),
        errorContainerColor = unfocusedContainer,
        focusedBorderColor = OrbitTheme.colors.outline,
        unfocusedBorderColor = palette.hairline,
        disabledBorderColor = palette.hairline.copy(alpha = OrbitAlphas.DisabledContent),
        errorBorderColor = OrbitTheme.colors.error,
        focusedLabelColor = OrbitTheme.colors.onSurface,
        unfocusedLabelColor = OrbitTheme.colors.onSurfaceVariant,
        focusedLeadingIconColor = OrbitTheme.colors.onSurface,
        unfocusedLeadingIconColor = OrbitTheme.colors.onSurfaceVariant,
        focusedTrailingIconColor = OrbitTheme.colors.onSurface,
        unfocusedTrailingIconColor = OrbitTheme.colors.onSurfaceVariant,
        cursorColor = OrbitTheme.colors.onSurface
    )

    if (visualTransformation == VisualTransformation.None) {
        var isFocused by remember { mutableStateOf(false) }
        val textSync = rememberSynchronizedTextFieldState(
            externalText = value,
            isFocused = isFocused,
            onTextChange = onValueChange
        )
        val currentText = textSync.state.text.toString()
        BasicTextField(
            state = textSync.state,
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = OrbitSizes.InputMinHeight)
                .onFocusChanged { isFocused = it.isFocused },
            enabled = enabled,
            readOnly = readOnly,
            inputTransformation = textSync.inputTransformation,
            lineLimits = if (singleLine) {
                TextFieldLineLimits.SingleLine
            } else {
                TextFieldLineLimits.MultiLine(
                    minHeightInLines = minLines,
                    maxHeightInLines = maxLines
                )
            },
            textStyle = effectiveTextStyle,
            keyboardOptions = keyboardOptions,
            onKeyboardAction = keyboardActions.toKeyboardActionHandler(keyboardOptions.imeAction),
            interactionSource = interactionSource,
            cursorBrush = SolidColor(if (isError) OrbitTheme.colors.error else primary),
            decorator = TextFieldDecorator { innerTextField ->
                OrbitTextFieldDecorationBox(
                    value = currentText,
                    innerTextField = innerTextField,
                    enabled = enabled,
                    singleLine = singleLine,
                    visualTransformation = visualTransformation,
                    interactionSource = interactionSource,
                    isError = isError,
                    label = label,
                    placeholder = placeholder,
                    leadingIcon = leadingIcon,
                    trailingIcon = trailingIcon,
                    supportingText = supportingText,
                    colors = colors,
                    shape = shape
                )
            }
        )
    } else {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = OrbitSizes.InputMinHeight),
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = effectiveTextStyle,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            interactionSource = interactionSource,
            cursorBrush = SolidColor(if (isError) OrbitTheme.colors.error else primary),
            decorationBox = { innerTextField ->
                OrbitTextFieldDecorationBox(
                    value = value,
                    innerTextField = innerTextField,
                    enabled = enabled,
                    singleLine = singleLine,
                    visualTransformation = visualTransformation,
                    interactionSource = interactionSource,
                    isError = isError,
                    label = label,
                    placeholder = placeholder,
                    leadingIcon = leadingIcon,
                    trailingIcon = trailingIcon,
                    supportingText = supportingText,
                    colors = colors,
                    shape = shape
                )
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitTextFieldDecorationBox(
    value: String,
    innerTextField: @Composable () -> Unit,
    enabled: Boolean,
    singleLine: Boolean,
    visualTransformation: VisualTransformation,
    interactionSource: MutableInteractionSource,
    isError: Boolean,
    label: String?,
    placeholder: String?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    colors: androidx.compose.material3.TextFieldColors,
    shape: Shape
) {
    OutlinedTextFieldDefaults.DecorationBox(
        value = value,
        innerTextField = innerTextField,
        enabled = enabled,
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
        isError = isError,
        label = label?.let { text ->
            {
                Text(
                    text = text,
                    style = OrbitTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        placeholder = placeholder?.let { text ->
            {
                Text(
                    text = text,
                    style = OrbitTextStyles.Input,
                    color = OrbitTheme.colors.onSurfaceVariant.copy(alpha = OrbitAlphas.Placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        colors = colors,
        contentPadding = PaddingValues(horizontal = OrbitSpacing.medium, vertical = OrbitSpacing.sm),
                container = {
                    OutlinedTextFieldDefaults.Container(
                        enabled = enabled,
                        isError = isError,
                        interactionSource = interactionSource,
                        colors = colors,
                        shape = shape,
                        focusedBorderThickness = OrbitBorders.Focused,
                        unfocusedBorderThickness = OrbitBorders.Hairline
                    )
                }
    )
}
