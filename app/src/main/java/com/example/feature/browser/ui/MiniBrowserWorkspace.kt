package com.example.feature.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitSheetBentoTile
import com.example.core.ui.components.OrbitSheetKicker
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTextStyles
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.SpeedDialShortcut

@Composable
internal fun MiniBrowserStartWorkspace(
    miniState: MiniBrowserUiState,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    speedDialItems: List<SpeedDialShortcut>,
    onToggleIncognito: (Boolean) -> Unit,
    onPullActiveTab: () -> Unit,
    onLoadUrl: (String) -> Unit,
    onFocusSearch: () -> Unit
) {
    val activeTab = remember(tabs, activeTabId) { tabs.firstOrNull { it.id == activeTabId } }
    val activeHasWebUrl = activeTab != null && !UrlUtils.isStartPage(activeTab.url)
    val webTabs = remember(tabs) { tabs.filter { !UrlUtils.isStartPage(it.url) } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .testTag("mini_browser_start_workspace"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OrbitSheetPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PictureInPictureAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.mini_browser_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.mini_browser_start_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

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
                        label = stringResource(R.string.omnibox_action_go),
                        leadingIcon = Icons.Outlined.Search,
                        onClick = onFocusSearch,
                        modifier = Modifier.testTag("mini_start_focus_search")
                    )
                    if (activeHasWebUrl) {
                        OrbitActionPill(
                            label = stringResource(R.string.mini_browser_open_current),
                            leadingIcon = Icons.Outlined.ArrowDownward,
                            onClick = onPullActiveTab,
                            modifier = Modifier.testTag("mini_start_load_current")
                        )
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
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    webTabs.take(6).forEachIndexed { idx, tab ->
                        if (idx > 0) {
                            HorizontalDivider(thickness = OrbitBorders.Divider, color = rememberOrbitSurfacePalette().innerDivider)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onLoadUrl(tab.url) }
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                .testTag("mini_start_tab_${tab.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (tab.isIncognito) Icons.Outlined.Security else Icons.Outlined.Public,
                                contentDescription = null,
                                tint = if (tab.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(OrbitSizes.IconAction)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.title.ifBlank { UrlUtils.extractHost(tab.url) },
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = UrlUtils.extractHost(tab.url),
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
                                OrbitSheetBentoTile(
                                    label = shortcut.title.ifBlank { UrlUtils.extractHost(shortcut.url) },
                                    icon = Icons.Outlined.Public,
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
    }
}

@Composable
internal fun MiniBrowserBottomDock(
    canGoBack: Boolean,
    canGoForward: Boolean,
    canSwap: Boolean,
    canPromote: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSwap: () -> Unit,
    onPromoteToTab: () -> Unit,
    onMinimize: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()
    val enabledTint = MaterialTheme.colorScheme.onSurface
    val disabledTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 0.6.dp, color = palette.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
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
