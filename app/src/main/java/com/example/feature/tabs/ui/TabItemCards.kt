package com.example.feature.tabs.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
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
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.DEFAULT_NEUTRAL_FALLBACK_HEX
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.BrowserTabModel

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabGridCard(
    tab: BrowserTabModel,
    isActive: Boolean,
    previewEnabled: Boolean,
    previewBitmap: Bitmap?,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onGroupAction: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelection: () -> Unit = {},
    onLongPress: (() -> Unit)? = onGroupAction,
    modifier: Modifier = Modifier
) {
    val isStartPage = UrlUtils.isStartPage(tab.url)
    val cardHeight = if (previewEnabled) OrbitSizes.TabCardPreviewHeight else OrbitSizes.TabCardCompactHeight
    val hasSandbox = !tab.sandboxName.isNullOrBlank()
    val palette = rememberOrbitSurfacePalette()
    val haptics = LocalHapticFeedback.current
    val cardAccent = when {
        tab.isIncognito -> OrbitIncognitoPurple
        hasSandbox -> Color(tab.sandboxColorHex ?: DEFAULT_NEUTRAL_FALLBACK_HEX)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val effectiveSelected = if (selectionMode) isSelected else isActive
    val isHighlighted = if (selectionMode) isSelected else (isActive || hasSandbox)
    val containerColor by animateColorAsState(
        targetValue = if (effectiveSelected) palette.activeFill else palette.panel,
        animationSpec = tween(OrbitMotion.FastMs),
        label = "tab_card_bg"
    )
    val outerShape = OrbitShapeTokens.GroupCard
    val innerShape = OrbitShapeTokens.Tile

    TabSwipeToCloseContainer(
        itemKey = tab.id,
        shape = outerShape,
        enabled = !selectionMode,
        onDismiss = onClose,
        compactBackdrop = true,
        modifier = modifier
            .fillMaxWidth()
            .height(cardHeight)
    ) {
        Surface(
            shape = outerShape,
            color = containerColor,
            border = BorderStroke(
                width = if (effectiveSelected) OrbitBorders.HighlightedCard else if (!selectionMode && hasSandbox) OrbitBorders.SelectedCard else OrbitControlTokens.HairlineWidth,
                color = if (isHighlighted) cardAccent else palette.hairline
            ),
            shadowElevation = if (effectiveSelected) OrbitElevations.HighlightedCard else OrbitElevations.None,
            modifier = Modifier
                .fillMaxSize()
                .clip(outerShape)
                .combinedClickable(
                    onClick = if (selectionMode) onToggleSelection else onSelect,
                    onLongClick = if (selectionMode) {
                        null
                    } else {
                        onLongPress?.let { action ->
                            {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                action()
                            }
                        }
                    }
                )
                .testTag("tab_card_${tab.id}")
        ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .padding(start = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabFaviconAvatar(
                    tab = tab,
                    isStartPage = isStartPage,
                    accentColor = cardAccent,
                    size = 20.dp
                )
                if (hasSandbox) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(cardAccent)
                    )
                }
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = tab.title.ifBlank { stringResource(R.string.tabs_default_title) },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (selectionMode) {
                    TabSelectionIndicator(
                        selected = isSelected,
                        accentColor = cardAccent,
                        modifier = Modifier.testTag("select_tab_indicator_${tab.id}")
                    )
                } else {
                    TabCloseButton(
                        tabId = tab.id,
                        onClose = onClose,
                        borderless = true
                    )
                }
            }

            val showSleepBadge = tab.isSleeping && !isActive && !isStartPage
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
                    .clip(innerShape)
                    .background(palette.tile)
            ) {
                val previewContentAlpha = if (showSleepBadge) 0.72f else 1f
                if (previewEnabled) {
                    TabPreviewViewport(
                        tab = tab,
                        isStartPage = isStartPage,
                        previewBitmap = previewBitmap,
                        themeMode = themeMode,
                        startBackgroundMode = startBackgroundMode,
                        startWallpaperUri = startWallpaperUri,
                        compact = false,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(previewContentAlpha)
                    )
                } else {
                    val host = if (isStartPage) {
                        stringResource(R.string.tabs_start_host)
                    } else {
                        UrlUtils.extractHost(tab.url).ifBlank { "Web" }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(previewContentAlpha)
                            .padding(horizontal = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        TabFaviconAvatar(
                            tab = tab,
                            isStartPage = isStartPage,
                            accentColor = cardAccent,
                            size = 30.dp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = host,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (showSleepBadge) {
                    OrbitBadgeChip(
                        text = stringResource(R.string.tabs_badge_sleeping),
                        leadingIcon = Icons.Outlined.Bedtime,
                        isSubtle = true,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp)
                            .testTag("tab_sleeping_badge_${tab.id}")
                    )
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabListRow(
    tab: BrowserTabModel,
    isActive: Boolean,
    previewEnabled: Boolean,
    previewBitmap: Bitmap?,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onGroupAction: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelection: () -> Unit = {},
    onLongPress: (() -> Unit)? = onGroupAction,
    modifier: Modifier = Modifier
) {
    val isStartPage = UrlUtils.isStartPage(tab.url)
    val palette = rememberOrbitSurfacePalette()
    val haptics = LocalHapticFeedback.current
    val hasSandbox = !tab.sandboxName.isNullOrBlank()
    val rowAccent = when {
        tab.isIncognito -> OrbitIncognitoPurple
        hasSandbox -> Color(tab.sandboxColorHex ?: DEFAULT_NEUTRAL_FALLBACK_HEX)
        else -> MaterialTheme.colorScheme.onSurface
    }

    val listShape = OrbitShapeTokens.Card

    TabSwipeToCloseContainer(
        itemKey = tab.id,
        shape = listShape,
        enabled = !selectionMode,
        onDismiss = onClose,
        compactBackdrop = false,
        modifier = modifier.fillMaxWidth()
    ) {
        OrbitSurfaceCard(
            selected = if (selectionMode) isSelected else (isActive || hasSandbox),
            accentColor = rowAccent,
            onClick = null,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tab_list_row_${tab.id}")
        ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = if (selectionMode) onToggleSelection else onSelect,
                    onLongClick = if (selectionMode) {
                        null
                    } else {
                        onLongPress?.let { action ->
                            {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                action()
                            }
                        }
                    }
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = OrbitSpacing.sm, top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(OrbitSizes.TabRowThumb)
                        .clip(OrbitShapeTokens.Row)
                        .background(palette.tile),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        previewEnabled && isStartPage -> {
                            StartPageMiniPreview(
                                isIncognito = tab.isIncognito,
                                themeMode = themeMode,
                                backgroundMode = startBackgroundMode,
                                wallpaperUri = startWallpaperUri,
                                compact = true,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        previewEnabled && previewBitmap != null -> {
                            val imageBitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() }
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = tab.title,
                                alignment = Alignment.TopCenter,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        else -> {
                            TabFaviconAvatar(
                                tab = tab,
                                isStartPage = isStartPage,
                                accentColor = rowAccent,
                                size = 24.dp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(OrbitSpacing.sm))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tab.title.ifBlank { stringResource(R.string.tabs_default_title) },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (tab.isIncognito) {
                            OrbitBadgeChip(text = stringResource(R.string.tabs_badge_private))
                        } else if (!tab.sandboxName.isNullOrBlank()) {
                            OrbitBadgeChip(text = tab.sandboxName)
                        } else if (isActive) {
                            OrbitBadgeChip(text = stringResource(R.string.tabs_badge_active))
                        }
                        if (tab.isSleeping && !isActive && !isStartPage) {
                            OrbitBadgeChip(
                                text = stringResource(R.string.tabs_badge_sleeping),
                                leadingIcon = Icons.Outlined.Bedtime,
                                isSubtle = true,
                                modifier = Modifier.testTag("tab_sleeping_badge_${tab.id}")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isStartPage) {
                            stringResource(R.string.tabs_start_host)
                        } else {
                            UrlUtils.extractHost(tab.url)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (selectionMode) {
                    TabSelectionIndicator(
                        selected = isSelected,
                        accentColor = rowAccent,
                        modifier = Modifier.testTag("select_tab_indicator_${tab.id}")
                    )
                } else {
                    if (onGroupAction != null) {
                        TabGroupActionButton(
                            tabId = tab.id,
                            onClick = onGroupAction
                        )
                    }
                    TabCloseButton(
                        tabId = tab.id,
                        onClose = onClose,
                        borderless = true
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun TabGroupActionButton(
    tabId: String,
    onClick: () -> Unit
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(28.dp)
                .testTag("tab_group_btn_$tabId")
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = "Group tab",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
