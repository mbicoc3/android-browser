package com.example.feature.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitSheetKicker
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTextStyles
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MiniBrowserHeightMode
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.SpeedDialShortcut

@Composable
internal fun MiniBrowserStartWorkspace(
    miniState: MiniBrowserUiState,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    speedDialItems: List<SpeedDialShortcut>,
    clipboardPreview: String? = null,
    onPasteAndGo: (String) -> Unit = {},
    onToggleIncognito: (Boolean) -> Unit,
    onToggleDesktopMode: () -> Unit = {},
    onPullActiveTab: () -> Unit,
    onLoadUrl: (String) -> Unit,
    onFocusSearch: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()
    val activeTab = remember(tabs, activeTabId) { tabs.firstOrNull { it.id == activeTabId } }
    val activeHasWebUrl = activeTab != null && !UrlUtils.isStartPage(activeTab.url)
    val webTabs = remember(tabs) { tabs.filter { !UrlUtils.isStartPage(it.url) } }
    val accentColor = if (miniState.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("mini_browser_start_workspace"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OrbitSheetPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(accentColor.copy(alpha = 0.14f))
                    ) {
                        Icon(
                            imageVector = if (miniState.isIncognito) {
                                Icons.Outlined.Security
                            } else {
                                Icons.Outlined.PictureInPictureAlt
                            },
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.mini_browser_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (miniState.isPinned) {
                                OrbitBadgeChip(
                                    text = stringResource(R.string.mini_browser_badge_pinned),
                                    accentColor = accentColor
                                )
                            }
                            if (miniState.isIncognito) {
                                OrbitBadgeChip(
                                    text = stringResource(R.string.mini_browser_badge_private),
                                    accentColor = OrbitIncognitoPurple
                                )
                            }
                            if (miniState.isDesktopMode) {
                                OrbitBadgeChip(
                                    text = stringResource(R.string.mini_browser_badge_desktop),
                                    accentColor = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.mini_browser_start_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrbitActionPill(
                        label = stringResource(R.string.mini_browser_private_mode),
                        leadingIcon = Icons.Outlined.Security,
                        selected = miniState.isIncognito,
                        onClick = { onToggleIncognito(!miniState.isIncognito) },
                        modifier = Modifier.testTag("mini_start_incognito_toggle")
                    )
                    OrbitActionPill(
                        label = stringResource(R.string.mini_browser_desktop_site),
                        leadingIcon = Icons.Outlined.DesktopWindows,
                        selected = miniState.isDesktopMode,
                        onClick = onToggleDesktopMode,
                        modifier = Modifier.testTag("mini_start_desktop_toggle")
                    )
                    OrbitActionPill(
                        label = stringResource(R.string.omnibox_action_go),
                        leadingIcon = Icons.Outlined.Search,
                        onClick = onFocusSearch,
                        modifier = Modifier.testTag("mini_start_focus_search")
                    )
                }

                if (!clipboardPreview.isNullOrBlank()) {
                    Surface(
                        onClick = { onPasteAndGo(clipboardPreview) },
                        shape = RoundedCornerShape(10.dp),
                        color = palette.tile,
                        border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mini_start_paste_go")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentPasteGo,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.mini_browser_paste_go),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = clipboardPreview,
                                style = OrbitTextStyles.MonoCaption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        if (activeHasWebUrl) {
            Surface(
                onClick = onPullActiveTab,
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                border = BorderStroke(OrbitBorders.Hairline, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mini_start_load_current")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowDownward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.mini_browser_open_current),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = activeTab.title.ifBlank { UrlUtils.extractHost(activeTab.url) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (speedDialItems.isNotEmpty()) {
            OrbitSheetKicker(text = stringResource(R.string.mini_browser_speed_dial))
            OrbitSheetPanel {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    speedDialItems.take(8).chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowItems.forEach { shortcut ->
                                MiniSpeedDialBadgeTile(
                                    shortcut = shortcut,
                                    onClick = { onLoadUrl(shortcut.url) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("mini_speed_dial_${shortcut.id}")
                                )
                            }
                            repeat(4 - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        if (webTabs.isNotEmpty()) {
            OrbitSheetKicker(text = stringResource(R.string.mini_browser_running_tabs))
            OrbitSheetPanel {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    webTabs.take(6).forEachIndexed { idx, tab ->
                        if (idx > 0) {
                            HorizontalDivider(
                                thickness = OrbitBorders.Divider,
                                color = palette.innerDivider
                            )
                        }
                        val tabHost = UrlUtils.extractHost(tab.url)
                        val monogram = tabHost.firstOrNull()?.uppercaseChar()?.toString() ?: "W"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onLoadUrl(tab.url) }
                                .padding(horizontal = 6.dp, vertical = 9.dp)
                                .testTag("mini_start_tab_${tab.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (tab.isIncognito) OrbitIncognitoPurple.copy(alpha = 0.16f)
                                        else palette.tile
                                    )
                            ) {
                                if (tab.isIncognito) {
                                    Icon(
                                        imageVector = Icons.Outlined.Security,
                                        contentDescription = null,
                                        tint = OrbitIncognitoPurple,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Text(
                                        text = monogram,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.title.ifBlank { tabHost },
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tabHost,
                                    style = OrbitTextStyles.MonoCaption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Outlined.ArrowDownward,
                                contentDescription = stringResource(R.string.mini_browser_pull_main),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(OrbitSizes.IconAction)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniSpeedDialBadgeTile(
    shortcut: SpeedDialShortcut,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val badgeLabel = shortcut.shortBadge.ifBlank {
        shortcut.title.firstOrNull()?.uppercaseChar()?.toString() ?: "W"
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(shortcut.accentColor.copy(alpha = 0.16f))
        ) {
            Text(
                text = badgeLabel.take(2),
                style = OrbitTextStyles.SpeedDialBadge.copy(fontWeight = FontWeight.Bold),
                color = shortcut.accentColor,
                maxLines = 1
            )
        }
        Text(
            text = shortcut.title.ifBlank { UrlUtils.extractHost(shortcut.url) },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun MiniBrowserBottomDock(
    heightMode: MiniBrowserHeightMode = MiniBrowserHeightMode.COMPACT,
    canGoBack: Boolean,
    canGoForward: Boolean,
    canHome: Boolean = canGoBack,
    canSwap: Boolean,
    canPromote: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onHome: () -> Unit = {},
    onToggleHeight: () -> Unit = {},
    onSwap: () -> Unit,
    onPromoteToTab: () -> Unit,
    onMinimize: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()
    val enabledTint = MaterialTheme.colorScheme.onSurface
    val disabledTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.34f)

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = OrbitBorders.Hairline, color = palette.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.canvas)
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            IconButton(
                onClick = onBack,
                enabled = canGoBack,
                modifier = Modifier.testTag("mini_browser_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = if (canGoBack) enabledTint else disabledTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onForward,
                enabled = canGoForward,
                modifier = Modifier.testTag("mini_browser_forward_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = stringResource(R.string.action_forward),
                    tint = if (canGoForward) enabledTint else disabledTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onHome,
                enabled = canHome,
                modifier = Modifier.testTag("mini_browser_home_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Home,
                    contentDescription = stringResource(R.string.mini_browser_home),
                    tint = if (canHome) enabledTint else disabledTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onToggleHeight,
                modifier = Modifier.testTag("mini_browser_height_toggle")
            ) {
                Icon(
                    imageVector = when (heightMode) {
                        MiniBrowserHeightMode.COMPACT -> Icons.Outlined.OpenInFull
                        MiniBrowserHeightMode.TALL -> Icons.Outlined.ViewAgenda
                        MiniBrowserHeightMode.FULL -> Icons.Outlined.CloseFullscreen
                    },
                    contentDescription = stringResource(
                        when (heightMode) {
                            MiniBrowserHeightMode.COMPACT -> R.string.mini_browser_expand_tall
                            MiniBrowserHeightMode.TALL -> R.string.mini_browser_height_full
                            MiniBrowserHeightMode.FULL -> R.string.mini_browser_shrink_split
                        }
                    ),
                    tint = enabledTint,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onSwap,
                enabled = canSwap,
                modifier = Modifier.testTag("mini_browser_swap_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.SwapVert,
                    contentDescription = stringResource(R.string.mini_browser_swap_tabs),
                    tint = if (canSwap) enabledTint else disabledTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onPromoteToTab,
                enabled = canPromote,
                modifier = Modifier.testTag("mini_browser_promote_tab_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = stringResource(R.string.mini_browser_promote_tab),
                    tint = if (canPromote) enabledTint else disabledTint,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onMinimize,
                modifier = Modifier.testTag("mini_browser_minimize_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.mini_browser_minimize),
                    tint = enabledTint,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
