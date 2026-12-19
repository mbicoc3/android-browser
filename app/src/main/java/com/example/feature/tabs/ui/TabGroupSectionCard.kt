package com.example.feature.tabs.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.TabViewMode
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.components.OrbitPopupMenu
import com.example.core.ui.components.OrbitPopupMenuDivider
import com.example.core.ui.components.OrbitPopupMenuItem
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitLightOnSurface
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TabGroupGridCard(
    group: TabGroupModel,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    tabPreviewEnabled: Boolean,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    previewProvider: (tabId: String, url: String) -> Bitmap?,
    onOpenGroup: () -> Unit,
    onEditGroup: () -> Unit,
    onCloseGroup: () -> Unit,
    selectionMode: Boolean = false,
    selectedTabIds: Set<String> = emptySet(),
    onToggleGroupSelection: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = rememberOrbitSurfacePalette()
    val accentColor = Color(group.colorHex)
    val containsActive = tabs.any { it.id == activeTabId }
    val allSelected = selectionMode && tabs.isNotEmpty() && tabs.all { it.id in selectedTabIds }
    val anySelected = selectionMode && tabs.any { it.id in selectedTabIds }
    val highlightCard = if (selectionMode) anySelected else containsActive
    val fillCard = if (selectionMode) allSelected else containsActive
    val cardHeight = if (tabPreviewEnabled) OrbitSizes.TabCardPreviewHeight else OrbitSizes.TabCardCompactHeight
    val haptics = LocalHapticFeedback.current
    val containerColor by animateColorAsState(
        targetValue = if (fillCard) palette.activeFill else palette.panel,
        animationSpec = tween(OrbitMotion.FastMs),
        label = "tab_group_card_bg"
    )
    val badgeInk = if (accentColor.luminance() > 0.56f) OrbitLightOnSurface else Color.White
    val outerShape = OrbitShapeTokens.GroupCard
    val slotShape = OrbitShapeTokens.Row

    Surface(
        shape = outerShape,
        color = containerColor,
        border = BorderStroke(
            width = if (highlightCard) OrbitBorders.HighlightedCard else OrbitControlTokens.HairlineWidth,
            color = if (highlightCard) accentColor else palette.hairline
        ),
        shadowElevation = if (highlightCard) OrbitElevations.HighlightedCard else OrbitElevations.None,
        modifier = modifier
            .fillMaxWidth()
            .height(cardHeight)
            .clip(outerShape)
            .combinedClickable(
                onClick = if (selectionMode) onToggleGroupSelection else onOpenGroup,
                onLongClick = if (selectionMode) {
                    null
                } else {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onEditGroup()
                    }
                }
            )
            .testTag("tab_group_section_${group.id}")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(OrbitSizes.GroupHeaderHeight)
                    .padding(start = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(OrbitSizes.GroupBadgeSize)
                        .clip(CircleShape)
                        .background(accentColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tabs.size.toString(),
                        style = OrbitTextStyles.MonoCaption.copy(fontWeight = FontWeight.Bold),
                        color = badgeInk,
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (selectionMode) {
                    TabSelectionIndicator(
                        selected = allSelected,
                        accentColor = accentColor,
                        modifier = Modifier.testTag("select_group_indicator_${group.id}")
                    )
                } else {
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                        IconButton(
                            onClick = onCloseGroup,
                            modifier = Modifier
                                .size(OrbitSizes.CompactIconButton)
                                .testTag("tab_group_close_${group.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(OrbitSizes.IconAction)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (rowIdx in 0..1) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (colIdx in 0..1) {
                            val slotIdx = rowIdx * 2 + colIdx
                            val slotTab = tabs.getOrNull(slotIdx)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(slotShape)
                                    .background(palette.tile.copy(alpha = if (palette.isDark) 0.72f else 0.88f))
                            ) {
                                if (slotTab != null) {
                                    val isSlotStart = UrlUtils.isStartPage(slotTab.url)
                                    if (tabPreviewEnabled) {
                                        TabPreviewViewport(
                                            tab = slotTab,
                                            isStartPage = isSlotStart,
                                            previewBitmap = previewProvider(slotTab.id, slotTab.url),
                                            themeMode = themeMode,
                                            startBackgroundMode = startBackgroundMode,
                                            startWallpaperUri = startWallpaperUri,
                                            compact = true,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            TabFaviconAvatar(
                                                tab = slotTab,
                                                isStartPage = isSlotStart,
                                                accentColor = accentColor,
                                                size = 20.dp
                                            )
                                        }
                                    }
                                    if (slotIdx == 3 && tabs.size > 4) {
                                        Surface(
                                            shape = OrbitShapeTokens.Chip,
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = OrbitAlphas.OverlayBadge),
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(4.dp)
                                        ) {
                                            Text(
                                                text = "+${tabs.size - 3}",
                                                style = OrbitTextStyles.MicroBadge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TabGroupSectionCard(
    group: TabGroupModel,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    tabViewMode: TabViewMode,
    tabPreviewEnabled: Boolean,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    previewProvider: (tabId: String, url: String) -> Bitmap?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onOpenGroupPickerForTab: (BrowserTabModel) -> Unit,
    onToggleCollapsed: () -> Unit,
    onNewTabInGroup: () -> Unit,
    onEditGroup: () -> Unit,
    onUngroup: () -> Unit,
    onCloseGroup: () -> Unit,
    selectionMode: Boolean = false,
    selectedTabIds: Set<String> = emptySet(),
    onToggleTabSelection: (String) -> Unit = {},
    onToggleGroupSelection: () -> Unit = {},
    onLongPressTab: (BrowserTabModel) -> Unit = onOpenGroupPickerForTab,
    modifier: Modifier = Modifier
) {
    val palette = rememberOrbitSurfacePalette()
    val accentColor = Color(group.colorHex)
    var menuExpanded by remember { mutableStateOf(false) }
    val allSelected = selectionMode && tabs.isNotEmpty() && tabs.all { it.id in selectedTabIds }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tab_group_section_${group.id}"),
        shape = OrbitShapeTokens.Card,
        color = palette.panel.copy(alpha = OrbitAlphas.ActiveBorderSoft),
        border = BorderStroke(
            width = if (allSelected) OrbitBorders.ProgressStroke else OrbitBorders.Focused,
            color = accentColor.copy(alpha = if (allSelected) 0.9f else 0.48f)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(accentColor.copy(alpha = if (palette.isDark) 0.16f else 0.10f))
                    .clickable(onClick = if (selectionMode) onToggleGroupSelection else onToggleCollapsed)
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                OrbitBadgeChip(text = "${tabs.size}")
                IconButton(
                    onClick = onToggleCollapsed,
                    modifier = Modifier.testTag("tab_group_toggle_${group.id}")
                ) {
                    Icon(
                        imageVector = if (group.isCollapsed) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                        contentDescription = if (group.isCollapsed) "Expand" else "Collapse",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (selectionMode) {
                    TabSelectionIndicator(
                        selected = allSelected,
                        accentColor = accentColor,
                        modifier = Modifier
                            .clickable(onClick = onToggleGroupSelection)
                            .testTag("select_group_indicator_${group.id}")
                    )
                } else {
                    IconButton(
                        onClick = onNewTabInGroup,
                        modifier = Modifier.testTag("tab_group_add_${group.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "New tab in group",
                            tint = accentColor
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("tab_group_menu_${group.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "Group options",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OrbitPopupMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            OrbitPopupMenuItem(
                                text = "Rename & Color",
                                icon = Icons.Outlined.Palette,
                                onClick = {
                                    menuExpanded = false
                                    onEditGroup()
                                },
                                modifier = Modifier.testTag("tab_group_edit_${group.id}")
                            )
                            OrbitPopupMenuItem(
                                text = "Ungroup",
                                icon = Icons.Outlined.LinkOff,
                                onClick = {
                                    menuExpanded = false
                                    onUngroup()
                                },
                                modifier = Modifier.testTag("tab_group_ungroup_${group.id}")
                            )
                            OrbitPopupMenuDivider()
                            OrbitPopupMenuItem(
                                text = "Close Group",
                                icon = Icons.Outlined.Close,
                                iconTint = MaterialTheme.colorScheme.error,
                                onClick = {
                                    menuExpanded = false
                                    onCloseGroup()
                                },
                                modifier = Modifier.testTag("tab_group_close_${group.id}")
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = !group.isCollapsed) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(OrbitSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    if (tabViewMode == TabViewMode.CARD) {
                        tabs.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                            ) {
                                pair.forEach { tab ->
                                    TabGridCard(
                                        tab = tab,
                                        isActive = tab.id == activeTabId,
                                        previewEnabled = tabPreviewEnabled,
                                        previewBitmap = if (tabPreviewEnabled) previewProvider(tab.id, tab.url) else null,
                                        themeMode = themeMode,
                                        startBackgroundMode = startBackgroundMode,
                                        startWallpaperUri = startWallpaperUri,
                                        onSelect = { onSelectTab(tab.id) },
                                        onClose = { onCloseTab(tab.id) },
                                        onGroupAction = { onOpenGroupPickerForTab(tab) },
                                        selectionMode = selectionMode,
                                        isSelected = tab.id in selectedTabIds,
                                        onToggleSelection = { onToggleTabSelection(tab.id) },
                                        onLongPress = { onLongPressTab(tab) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        tabs.forEach { tab ->
                            TabListRow(
                                tab = tab,
                                isActive = tab.id == activeTabId,
                                previewEnabled = tabPreviewEnabled,
                                previewBitmap = if (tabPreviewEnabled) previewProvider(tab.id, tab.url) else null,
                                themeMode = themeMode,
                                startBackgroundMode = startBackgroundMode,
                                startWallpaperUri = startWallpaperUri,
                                onSelect = { onSelectTab(tab.id) },
                                onClose = { onCloseTab(tab.id) },
                                onGroupAction = { onOpenGroupPickerForTab(tab) },
                                selectionMode = selectionMode,
                                isSelected = tab.id in selectedTabIds,
                                onToggleSelection = { onToggleTabSelection(tab.id) },
                                onLongPress = { onLongPressTab(tab) }
                            )
                        }
                    }
                }
            }
        }
    }
}
