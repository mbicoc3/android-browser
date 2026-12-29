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
    onLoadUrl: (String) -> Unit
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
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("mini_browser_start_workspace"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
        }

        if (!clipboardPreview.isNullOrBlank()) {
            Surface(
                onClick = { onPasteAndGo(clipboardPreview) },
                shape = RoundedCornerShape(12.dp),
                color = palette.panel,
                border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mini_start_paste_go")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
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

        if (activeHasWebUrl) {
            val activeHost = UrlUtils.extractHost(activeTab.url)
            val monogram = activeHost.firstOrNull()?.uppercaseChar()?.toString() ?: "W"
            OrbitSheetPanel(
                onClick = onPullActiveTab,
                modifier = Modifier.testTag("mini_start_load_current")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.tile)
                    ) {
                        Text(
                            text = monogram,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeTab.title.ifBlank { activeHost },
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = activeHost,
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

        if (speedDialItems.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                speedDialItems.take(8).chunked(4).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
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

        if (webTabs.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                            if (tab.isIncognito) OrbitIncognitoPurple.copy(alpha = 0.14f)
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
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(shortcut.accentColor.copy(alpha = 0.14f))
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
    val disabledTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)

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
