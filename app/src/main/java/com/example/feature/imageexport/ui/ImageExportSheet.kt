package com.example.feature.imageexport.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSheetPrimaryButton
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.imageexport.engine.ImageTransformEngine
import com.example.feature.imageexport.model.ImageExportConfig
import com.example.feature.imageexport.model.ImageExportPreset
import com.example.feature.imageexport.model.ImageOutputFormat
import com.example.feature.imageexport.model.ImageResizeMode
import kotlin.math.roundToInt

/**
 * Full modal bottom sheet for Orbit's Image Convert & Resize plugin.
 * Lets users apply curated 1-click presets OR customize format (JPG/PNG/WebP/BMP),
 * compression quality, resize mode, dimensions, and output filename before downloading.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageExportSheet(
    imageUrl: String,
    initialFileName: String,
    sourceMimeType: String?,
    presets: List<ImageExportPreset>,
    initialConfig: ImageExportConfig = ImageExportConfig(),
    isPrivateTab: Boolean = false,
    isProcessing: Boolean = false,
    errorMessage: String? = null,
    onExportDownload: (fileName: String, config: ImageExportConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var config by remember(imageUrl, initialConfig) { mutableStateOf(initialConfig) }
    var fileNameStem by remember(imageUrl, initialFileName) {
        val stripped = ImageTransformEngine.stripKnownImageExtension(initialFileName)
        mutableStateOf(stripped.ifBlank { "orbit_image" })
    }
    var widthInput by remember(imageUrl, initialConfig) {
        mutableStateOf(if (initialConfig.targetWidth > 0) initialConfig.targetWidth.toString() else "1080")
    }
    var heightInput by remember(imageUrl, initialConfig) {
        mutableStateOf(if (initialConfig.targetHeight > 0) initialConfig.targetHeight.toString() else "1080")
    }

    val previewOutputName = remember(fileNameStem, sourceMimeType, config.format, config.resizeMode) {
        ImageTransformEngine.buildOutputFileName(
            baseFileName = fileNameStem,
            sourceMimeType = sourceMimeType,
            format = config.format,
            willReencode = config.requiresProcessing
        )
    }

    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("image_export_sheet")
    ) {
        OrbitSheetHeader(
            title = stringResource(R.string.image_export_title),
            subtitle = stringResource(R.string.image_export_subtitle),
            icon = Icons.Outlined.AutoFixHigh,
            trailing = {
                OrbitBadgeChip(
                    text = if (config.format == ImageOutputFormat.ORIGINAL) {
                        ImageTransformEngine.resolveOutputExtension(
                            sourceMimeType = sourceMimeType,
                            format = config.format,
                            willReencode = config.requiresProcessing
                        ).uppercase()
                    } else {
                        config.format.label
                    },
                    accentColor = MaterialTheme.colorScheme.primary
                )
            }
        )

        // Compact preview + output name summary
        OrbitSheetPanel {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 68.dp, height = 52.dp)
                        .clip(OrbitShapeTokens.Control)
                        .background(OrbitTheme.palette.tile),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageUrl.isNotBlank()) {
                        val previewModel = remember(imageUrl, isPrivateTab, context) {
                            if (isPrivateTab) {
                                ImageRequest.Builder(context)
                                    .data(imageUrl)
                                    .diskCachePolicy(CachePolicy.DISABLED)
                                    .memoryCachePolicy(CachePolicy.DISABLED)
                                    .build()
                            } else {
                                imageUrl
                            }
                        }
                        AsyncImage(
                            model = previewModel,
                            contentDescription = stringResource(R.string.image_export_preview_desc),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Image,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = previewOutputName,
                        style = OrbitTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val wLabel = if (config.targetWidth > 0) "${config.targetWidth}" else "Auto"
                    val hLabel = if (config.targetHeight > 0) "${config.targetHeight}" else "Auto"
                    val dimHint = when (config.resizeMode) {
                        ImageResizeMode.ORIGINAL -> "Original dimensions"
                        ImageResizeMode.MAX_WIDTH -> if (config.targetWidth > 0) "Max width ${config.targetWidth} px" else "Original width"
                        ImageResizeMode.FIT_BOX -> "Fit ${wLabel}×${hLabel}"
                        ImageResizeMode.CENTER_CROP -> "Crop ${wLabel}×${hLabel}"
                        ImageResizeMode.SCALE_PERCENT -> "Scale ${config.scalePercent}%"
                    }
                    Text(
                        text = if (config.format.supportsQuality) "$dimHint · ${config.quality}% quality" else dimHint,
                        style = OrbitTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Quick 1-click presets row
        Text(
            text = stringResource(R.string.image_export_presets_label),
            style = OrbitTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
        ) {
            presets.forEach { preset ->
                val selected = config.selectedPresetId == preset.id
                ExportOptionChip(
                    label = preset.label,
                    selected = selected,
                    onClick = {
                        config = preset.toConfig()
                        if (preset.targetWidth > 0) widthInput = preset.targetWidth.toString()
                        if (preset.targetHeight > 0) heightInput = preset.targetHeight.toString()
                    },
                    modifier = Modifier.testTag("export_sheet_preset_${preset.id}")
                )
            }
        }

        // Output format selector
        OrbitSheetPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                Text(
                    text = stringResource(R.string.image_export_format_label),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium)
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                ) {
                    ImageOutputFormat.entries.forEach { fmt ->
                        ExportOptionChip(
                            label = fmt.label,
                            selected = config.format == fmt,
                            onClick = { config = config.copy(selectedPresetId = "custom", format = fmt) },
                            modifier = Modifier.testTag("export_format_${fmt.name.lowercase()}")
                        )
                    }
                }
                if (config.format.supportsQuality) {
                    Column {
                        Text(
                            text = stringResource(R.string.image_export_quality_label, config.quality),
                            style = OrbitTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = config.quality.toFloat(),
                            onValueChange = { v ->
                                config = config.copy(selectedPresetId = "custom", quality = v.roundToInt().coerceIn(10, 100))
                            },
                            valueRange = 10f..100f,
                            modifier = Modifier.fillMaxWidth().testTag("export_quality_slider")
                        )
                    }
                }
            }
        }

        // Resize mode & dimension inputs
        OrbitSheetPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                Text(
                    text = stringResource(R.string.image_export_resize_label),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium)
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                ) {
                    ImageResizeMode.entries.forEach { mode ->
                        ExportOptionChip(
                            label = mode.label,
                            selected = config.resizeMode == mode,
                            onClick = {
                                val nextW = widthInput.toIntOrNull()?.coerceIn(1, ImageTransformEngine.MAX_DIMENSION_PX) ?: 1080
                                val nextH = heightInput.toIntOrNull()?.coerceIn(1, ImageTransformEngine.MAX_DIMENSION_PX) ?: 1080
                                config = config.copy(
                                    selectedPresetId = "custom",
                                    resizeMode = mode,
                                    targetWidth = nextW,
                                    targetHeight = nextH
                                )
                            },
                            modifier = Modifier.testTag("export_resize_${mode.name.lowercase()}")
                        )
                    }
                }

                when (config.resizeMode) {
                    ImageResizeMode.MAX_WIDTH -> {
                        OrbitTextField(
                            value = widthInput,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(4)
                                widthInput = digits
                                config = config.copy(
                                    selectedPresetId = "custom",
                                    targetWidth = digits.toIntOrNull()?.coerceIn(1, ImageTransformEngine.MAX_DIMENSION_PX) ?: 0
                                )
                            },
                            label = stringResource(R.string.image_export_width_label),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("export_width_input")
                        )
                    }
                    ImageResizeMode.FIT_BOX,
                    ImageResizeMode.CENTER_CROP -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                        ) {
                            OrbitTextField(
                                value = widthInput,
                                onValueChange = { raw ->
                                    val digits = raw.filter { it.isDigit() }.take(4)
                                    widthInput = digits
                                    config = config.copy(
                                        selectedPresetId = "custom",
                                        targetWidth = digits.toIntOrNull()?.coerceIn(1, ImageTransformEngine.MAX_DIMENSION_PX) ?: 0
                                    )
                                },
                                label = stringResource(R.string.image_export_width_label),
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("export_width_input")
                            )
                            OrbitTextField(
                                value = heightInput,
                                onValueChange = { raw ->
                                    val digits = raw.filter { it.isDigit() }.take(4)
                                    heightInput = digits
                                    config = config.copy(
                                        selectedPresetId = "custom",
                                        targetHeight = digits.toIntOrNull()?.coerceIn(1, ImageTransformEngine.MAX_DIMENSION_PX) ?: 0
                                    )
                                },
                                label = stringResource(R.string.image_export_height_label),
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("export_height_input")
                            )
                        }
                    }
                    ImageResizeMode.SCALE_PERCENT -> {
                        Column {
                            Text(
                                text = stringResource(R.string.image_export_scale_label, config.scalePercent),
                                style = OrbitTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = config.scalePercent.toFloat(),
                                onValueChange = { v ->
                                    config = config.copy(
                                        selectedPresetId = "custom",
                                        scalePercent = v.roundToInt().coerceIn(10, 200)
                                    )
                                },
                                valueRange = 10f..200f,
                                modifier = Modifier.fillMaxWidth().testTag("export_scale_slider")
                            )
                        }
                    }
                    ImageResizeMode.ORIGINAL -> Unit
                }
            }
        }

        OrbitTextField(
            value = fileNameStem,
            onValueChange = { fileNameStem = it },
            label = stringResource(R.string.image_export_filename_label),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("export_filename_input")
        )

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = OrbitTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                enabled = !isProcessing,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(2.dp))
            OrbitSheetPrimaryButton(
                text = if (isProcessing) {
                    stringResource(R.string.image_export_converting)
                } else if (config.requiresProcessing) {
                    stringResource(R.string.image_export_action_download)
                } else {
                    stringResource(R.string.image_export_action_download_original)
                },
                icon = Icons.Outlined.Download,
                enabled = !isProcessing,
                onClick = { onExportDownload(previewOutputName, config) },
                modifier = Modifier
                    .weight(2f)
                    .testTag("export_confirm_download_button")
            )
        }
    }
}

@Composable
private fun ExportOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = OrbitTheme.palette
    Surface(
        shape = OrbitShapeTokens.Control,
        color = if (selected) palette.activeFill else palette.canvas,
        border = BorderStroke(
            width = if (selected) OrbitBorders.SelectedCard else OrbitBorders.Divider,
            color = if (selected) MaterialTheme.colorScheme.primary else palette.hairline
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(OrbitShapeTokens.Control)
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = OrbitTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xs)
        )
    }
}
