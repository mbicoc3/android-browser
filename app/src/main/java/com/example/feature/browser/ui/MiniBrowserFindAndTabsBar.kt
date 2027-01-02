package com.example.feature.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.components.rememberSynchronizedTextFieldState
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitTextStyles
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MINI_BROWSER_MAX_TABS
import com.example.feature.browser.model.MiniBrowserTabItem

@Composable
internal fun MiniBrowserFindBar(
    query: String,
    matchIndex: Int,
    totalMatches: Int,
    onQueryChange: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    val textSync = rememberSynchronizedTextFieldState(
        externalText = query,
        isFocused = true,
        onTextChange = onQueryChange,
        syncKey = "mini_find"
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.panel,
        border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .testTag("mini_browser_find_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp)
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (textSync.state.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.mini_browser_find_placeholder),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    state = textSync.state,
                    inputTransformation = textSync.inputTransformation,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = KeyboardActionHandler { onNext() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("mini_browser_find_input")
                )
            }
            if (query.isNotEmpty()) {
                Text(
                    text = "$matchIndex/$totalMatches",
                    style = OrbitTextStyles.MonoCaption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            IconButton(
                onClick = onPrevious,
                enabled = totalMatches > 0,
                modifier = Modifier.testTag("mini_browser_find_prev")
            ) {
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.action_back),
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onNext,
                enabled = totalMatches > 0,
                modifier = Modifier.testTag("mini_browser_find_next")
            ) {
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.action_forward),
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("mini_browser_find_close")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.action_close),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Single-row edge-to-edge tab strip for Mini Browser.
 * Defaults to lightweight single-engine Mini Tabs and lets users flip to Main Running Tabs
 * in-place without adding vertical height or extra horizontal box padding.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MiniRunningTabsStrip(
    miniTabs: List<MiniBrowserTabItem>,
    activeMiniTabId: String,
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    miniUrl: String,
    onSelectMiniTab: (String) -> Unit,
    onNewMiniTab: () -> Unit,
    onCloseMiniTab: (String) -> Unit,
    onSelectMainTab: (String) -> Unit,
    onNewMainTab: () -> Unit,
    onLoadTabInMini: (String) -> Unit,
    onPullActiveTabToMini: () -> Unit,
    showMainTabsInitially: Boolean = false
) {
    val palette = rememberOrbitSurfacePalette()
    var showMainTabs by remember(showMainTabsInitially) { mutableStateOf(showMainTabsInitially) }
    val listState = rememberLazyListState()
    val effectiveMiniTabs = remember(miniTabs, miniUrl) {
        if (miniTabs.isNotEmpty()) miniTabs
        else listOf(MiniBrowserTabItem(id = "mini-default", url = miniUrl, title = "New Tab"))
    }
    val effectiveActiveMiniId = activeMiniTabId.ifBlank { effectiveMiniTabs.first().id }
    val activeMainTab = remember(tabs, activeTabId) { tabs.firstOrNull { it.id == activeTabId } }
    val activeMainHasDiffWebUrl = activeMainTab != null &&
        !UrlUtils.isStartPage(activeMainTab.url) &&
        activeMainTab.url != miniUrl

    LaunchedEffect(effectiveActiveMiniId, showMainTabs) {
        if (!showMainTabs) {
            val idx = effectiveMiniTabs.indexOfFirst { it.id == effectiveActiveMiniId }
            if (idx >= 0) {
                runCatching { listState.animateScrollToItem(idx + 1) }
            }
        }
    }

    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mini_running_tabs_strip"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 12.dp)
    ) {
        item(key = "mini_strip_mode_toggle") {
            val modeLabel = if (showMainTabs) {
                stringResource(R.string.mini_browser_tabs_label)
            } else {
                stringResource(R.string.mini_browser_main_tabs_label)
            }
            val modeCount = if (showMainTabs) effectiveMiniTabs.size else tabs.size
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .clickable { showMainTabs = !showMainTabs }
                    .testTag("mini_strip_mode_toggle")
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (showMainTabs) palette.activeFill else palette.tile,
                    border = BorderStroke(
                        width = OrbitBorders.Hairline,
                        color = if (showMainTabs) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f) else palette.hairline
                    ),
                    modifier = Modifier.height(32.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (showMainTabs) Icons.Outlined.Public else Icons.Outlined.Tab,
                            contentDescription = null,
                            tint = if (showMainTabs) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = modeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (showMainTabs) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        Text(
                            text = modeCount.toString(),
                            style = OrbitTextStyles.MonoCaption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (!showMainTabs) {
            item(key = "mini_add_tab") {
                val atLimit = effectiveMiniTabs.size >= MINI_BROWSER_MAX_TABS
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !atLimit, onClick = onNewMiniTab)
                        .testTag("mini_browser_new_mini_tab_button")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = palette.panel,
                        border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.mini_browser_new_mini_tab),
                                tint = if (atLimit) {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (activeMainHasDiffWebUrl) {
                item(key = "mini_pull_active") {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onPullActiveTabToMini)
                            .testTag("mini_browser_pull_active_tab")
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = palette.panel,
                            border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.ArrowDownward,
                                    contentDescription = stringResource(R.string.mini_browser_pull_main),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }

            items(effectiveMiniTabs, key = { "mt_${it.id}" }) { miniTab ->
                val isSelected = miniTab.id == effectiveActiveMiniId
                val isStart = miniTab.url.isBlank() || UrlUtils.isStartPage(miniTab.url)
                val label = if (isStart) {
                    stringResource(R.string.mini_browser_tab_default)
                } else {
                    miniTab.title.takeIf { it.isNotBlank() && it != "New Tab" && it != "Mini Browser" }
                        ?: UrlUtils.extractHost(miniTab.url).ifBlank { stringResource(R.string.mini_browser_tab_default) }
                }
                val accent = if (miniTab.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary
                val showClose = effectiveMiniTabs.size > 1

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.height(48.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (isSelected) palette.activeFill else palette.panel,
                        border = BorderStroke(
                            width = if (isSelected) 1.dp else OrbitBorders.Hairline,
                            color = if (isSelected) accent.copy(alpha = 0.55f) else palette.hairline
                        ),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .widthIn(max = 160.dp)
                                .padding(
                                    start = 10.dp,
                                    end = if (showClose) 36.dp else 10.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            when {
                                miniTab.isIncognito -> Icon(
                                    imageVector = Icons.Outlined.Security,
                                    contentDescription = null,
                                    tint = OrbitIncognitoPurple,
                                    modifier = Modifier.size(12.dp)
                                )
                                isSelected -> Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                )
                                else -> Icon(
                                    imageVector = Icons.Outlined.Public,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.matchParentSize(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clickable { onSelectMiniTab(miniTab.id) }
                                .testTag("mini_tab_${miniTab.id}")
                        )
                        if (showClose) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable { onCloseMiniTab(miniTab.id) }
                                    .testTag("mini_tab_close_${miniTab.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.mini_browser_close_mini_tab),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(start = 12.dp)
                                        .size(13.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "mini_new_main_tab") {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onNewMainTab)
                        .testTag("mini_browser_new_tab_button")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = palette.panel,
                        border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.mini_browser_new_main_tab),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            items(tabs, key = { it.id }) { tab ->
                val isMainActive = tab.id == activeTabId
                val isStart = UrlUtils.isStartPage(tab.url)
                val label = if (isStart) {
                    stringResource(R.string.tabs_default_title)
                } else {
                    tab.title.takeIf { it.isNotBlank() && it != "New Tab" }
                        ?: UrlUtils.extractHost(tab.url).ifBlank { stringResource(R.string.tabs_default_title) }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = { onSelectMainTab(tab.id) },
                            onLongClick = { if (!isStart) onLoadTabInMini(tab.id) }
                        )
                        .testTag("mini_running_tab_${tab.id}")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (isMainActive) palette.activeFill else palette.panel,
                        border = BorderStroke(
                            width = if (isMainActive) 1.dp else OrbitBorders.Hairline,
                            color = if (isMainActive) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f) else palette.hairline
                        ),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .widthIn(max = 152.dp)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            when {
                                tab.isIncognito -> Icon(
                                    imageVector = Icons.Outlined.Security,
                                    contentDescription = null,
                                    tint = OrbitIncognitoPurple,
                                    modifier = Modifier.size(12.dp)
                                )
                                isMainActive -> Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                else -> Icon(
                                    imageVector = Icons.Outlined.Tab,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isMainActive) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (isMainActive) {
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
        }
    }
}
