package com.example.feature.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel

/**
 * Mobile-first single-layer tab-group strip docked seamlessly above [BrowserBottomBar]:
 * - Zero nested capsule track or double padding
 * - Full 48.dp vertical touch targets with sleek 32.dp inner visual pills
 * - Auto-scrolls the active tab into view when switched externally
 * - Pinned compact group anchor on the left and thumb-reachable `+` button on the right
 */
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
    val activeChipBg = accentColor.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
    val listState = rememberLazyListState()
    val activeIndex = groupTabs.indexOfFirst { it.id == activeTabId }

    LaunchedEffect(activeTabId, activeIndex) {
        if (activeIndex >= 0) {
            listState.animateScrollToItem(activeIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.canvas)
            .testTag("browser_group_bar")
    ) {
        HorizontalDivider(thickness = OrbitBorders.Divider, color = palette.hairline)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = 6.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Pinned compact group anchor with full 48.dp touch height
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 128.dp)
                    .clip(OrbitShapeTokens.Chip)
                    .clickable(onClick = onOpenTabs)
                    .padding(horizontal = 8.dp)
                    .testTag("browser_group_title_pill"),
                contentAlignment = Alignment.Center
            ) {
                Row(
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
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = groupTabs.size.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .width(1.dp)
                    .height(18.dp)
                    .background(palette.hairline)
            )

            // Auto-scrolling middle tab strip — full 48.dp touch target per item, clean 32.dp visual pill
            LazyRow(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(groupTabs, key = { it.id }) { tab ->
                    val isSelected = tab.id == activeTabId
                    val label = tab.title.takeIf { it.isNotBlank() && it != "Start Page" }
                        ?: UrlUtils.extractHost(tab.url).ifBlank { stringResource(R.string.tabs_new) }

                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(min = 48.dp, max = 140.dp)
                            .clip(OrbitShapeTokens.Chip)
                            .clickable { onSelectTab(tab.id) }
                            .padding(horizontal = 2.dp)
                            .testTag("browser_group_chip_${tab.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(OrbitShapeTokens.Chip)
                                .then(if (isSelected) Modifier.background(activeChipBg) else Modifier)
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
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
            }

            // Pinned thumb-reachable '+' IconButton (48.dp touch target)
            IconButton(
                onClick = onNewTabInGroup,
                modifier = Modifier.testTag("browser_group_add_tab")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = stringResource(R.string.tabs_new),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
