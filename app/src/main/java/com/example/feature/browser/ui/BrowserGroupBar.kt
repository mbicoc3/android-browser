package com.example.feature.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.UrlUtils
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel

@Composable
internal fun BrowserGroupBar(
    group: TabGroupModel,
    groupTabs: List<BrowserTabModel>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    onNewTabInGroup: () -> Unit,
    onOpenTabs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberOrbitSurfacePalette()
    val accentColor = Color(group.colorHex)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("browser_group_bar"),
        color = palette.canvas,
        tonalElevation = 0.dp
    ) {
        ColumnModifierWrapper(palette.hairline) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = accentColor.copy(alpha = if (palette.isDark) 0.22f else 0.14f),
                    border = BorderStroke(0.8.dp, accentColor.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .height(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenTabs)
                        .testTag("browser_group_title_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accentColor)
                        )
                        Text(
                            text = group.title,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                groupTabs.forEach { tab ->
                    val isSelected = tab.id == activeTabId
                    val label = tab.title.takeIf { it.isNotBlank() && it != "Start Page" }
                        ?: UrlUtils.extractHost(tab.url).ifBlank { "Start" }
                    Surface(
                        shape = OrbitShapeTokens.Tile,
                        color = if (isSelected) palette.activeFill else palette.panel,
                        border = BorderStroke(
                            width = if (isSelected) OrbitBorders.Standard else OrbitBorders.Divider,
                            color = if (isSelected) accentColor else palette.hairline
                        ),
                        modifier = Modifier
                            .height(30.dp)
                            .widthIn(min = 56.dp, max = 148.dp)
                            .clip(OrbitShapeTokens.Tile)
                            .clickable { onSelectTab(tab.id) }
                            .testTag("browser_group_chip_${tab.id}")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = palette.tile,
                    border = BorderStroke(0.6.dp, palette.hairline),
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onNewTabInGroup)
                        .testTag("browser_group_add_tab")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "New tab in group",
                            tint = accentColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnModifierWrapper(
    dividerColor: Color,
    content: @Composable () -> Unit
) {
    androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 0.6.dp, color = dividerColor)
        content()
    }
}
