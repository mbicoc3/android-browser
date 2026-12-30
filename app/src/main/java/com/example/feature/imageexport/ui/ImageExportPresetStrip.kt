package com.example.feature.imageexport.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.imageexport.model.ImageExportConfig
import com.example.feature.imageexport.model.ImageExportPreset

/**
 * Compact 1-click Convert & Resize preset bar embedded inside DownloadConfirmSheet
 * whenever the active download is an image.
 */
@Composable
fun ImageExportPresetStrip(
    presets: List<ImageExportPreset>,
    selectedConfig: ImageExportConfig,
    onSelectPreset: (ImageExportPreset) -> Unit,
    onOpenCustom: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = OrbitTheme.palette
    val activePreset = presets.firstOrNull { it.id == selectedConfig.selectedPresetId }
    val summaryText = activePreset?.shortSummary
        ?: buildString {
            append(selectedConfig.format.label)
            if (selectedConfig.format.supportsQuality) append(" · ${selectedConfig.quality}%")
            if (selectedConfig.targetWidth > 0) append(" · ${selectedConfig.targetWidth}px")
        }

    OrbitSheetPanel(modifier = modifier.testTag("image_export_preset_strip")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoFixHigh,
                        contentDescription = null,
                        tint = if (selectedConfig.requiresProcessing) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.image_export_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = summaryText,
                            style = OrbitTheme.typography.labelSmall,
                            color = if (selectedConfig.requiresProcessing) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                Surface(
                    shape = OrbitShapeTokens.Control,
                    color = palette.tile,
                    border = BorderStroke(OrbitBorders.Divider, palette.hairline),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(OrbitShapeTokens.Control)
                        .clickable(onClick = onOpenCustom)
                        .testTag("image_preset_custom_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = stringResource(R.string.image_export_custom_button),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.image_export_custom_button),
                            style = OrbitTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                presets.forEach { preset ->
                    val selected = selectedConfig.selectedPresetId == preset.id
                    Surface(
                        shape = OrbitShapeTokens.Control,
                        color = if (selected) palette.activeFill else palette.canvas,
                        border = BorderStroke(
                            width = if (selected) OrbitBorders.SelectedCard else OrbitBorders.Divider,
                            color = if (selected) MaterialTheme.colorScheme.primary else palette.hairline
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(OrbitShapeTokens.Control)
                            .clickable { onSelectPreset(preset) }
                            .testTag("image_preset_chip_${preset.id}")
                    ) {
                        Text(
                            text = preset.label,
                            style = OrbitTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xs)
                        )
                    }
                }
            }
        }
    }
}
