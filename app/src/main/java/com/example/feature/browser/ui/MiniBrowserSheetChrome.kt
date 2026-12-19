package com.example.feature.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitSearchEngineIcon
import com.example.core.ui.components.OrbitSearchPillSurface
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.components.rememberSynchronizedTextFieldState
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MiniBrowserUiState

@Composable
internal fun MiniBrowserTopBar(
    miniState: MiniBrowserUiState,
    searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    omniboxFocusRequester: FocusRequester,
    onSubmitOmnibox: (String) -> Unit,
    onReloadOrStop: () -> Unit,
    onToggleHeight: () -> Unit,
    onClose: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val hasWebPage = miniState.hasActiveSession && !UrlUtils.isStartPage(miniState.url)
    var isFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
    }
    val unfocusedText = if (hasWebPage) UrlUtils.extractHost(miniState.url) else ""
    val syncKey = "${miniState.hasActiveSession}_${miniState.url}_${miniState.isIncognito}"
    val textSync = rememberSynchronizedTextFieldState(
        externalText = if (isFocused) miniState.url else unfocusedText,
        isFocused = isFocused,
        onTextChange = {},
        selectAllOnFocusGain = true,
        syncKey = syncKey
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OrbitSearchPillSurface(
            focused = isFocused,
            height = 40.dp,
            shape = CircleShape,
            modifier = Modifier.weight(1f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!hasWebPage || isFocused) {
                    OrbitSearchEngineIcon(
                        searchEngine = searchEngine,
                        tint = if (miniState.isIncognito) {
                            OrbitIncognitoPurple
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        contentDescription = stringResource(
                            R.string.search_engine_selector_desc,
                            searchEngine.displayName
                        ),
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(
                        imageVector = when {
                            miniState.isIncognito -> Icons.Outlined.Security
                            UrlUtils.isSecureHttps(miniState.url) -> Icons.Outlined.Lock
                            else -> Icons.Outlined.Public
                        },
                        contentDescription = null,
                        tint = if (miniState.isIncognito) {
                            OrbitIncognitoPurple
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(com.example.core.ui.theme.OrbitSizes.IconCompact)
                    )
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (textSync.state.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.mini_browser_omnibox_placeholder),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        state = textSync.state,
                        inputTransformation = textSync.inputTransformation,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = com.example.core.ui.theme.OrbitTextStyles.MonoCompact.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Go
                        ),
                        onKeyboardAction = KeyboardActionHandler {
                            val raw = textSync.state.text.toString().trim()
                            if (raw.isNotBlank()) {
                                focusManager.clearFocus()
                                onSubmitOmnibox(raw)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(omniboxFocusRequester)
                            .onFocusChanged { isFocused = it.isFocused }
                            .testTag("mini_browser_omnibox_input")
                    )
                }

                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    if (isFocused && textSync.state.text.isNotEmpty()) {
                        IconButton(
                            onClick = { textSync.clear() },
                            modifier = Modifier
                                .size(com.example.core.ui.theme.OrbitSizes.CompactIconButton)
                                .clip(CircleShape)
                                .testTag("mini_browser_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(com.example.core.ui.theme.OrbitSizes.IconCompact)
                            )
                        }
                        IconButton(
                            onClick = {
                                val raw = textSync.state.text.toString().trim()
                                if (raw.isNotBlank()) {
                                    focusManager.clearFocus()
                                    onSubmitOmnibox(raw)
                                }
                            },
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .testTag("mini_browser_go_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = stringResource(R.string.omnibox_action_go),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            if (hasWebPage) {
                IconButton(
                    onClick = onReloadOrStop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .testTag("mini_browser_reload_button")
                ) {
                    Icon(
                        imageVector = if (miniState.isLoading) Icons.Outlined.Close else Icons.Outlined.Refresh,
                        contentDescription = stringResource(
                            if (miniState.isLoading) R.string.action_stop else R.string.action_reload
                        ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            IconButton(
                onClick = onToggleHeight,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .testTag("mini_browser_height_toggle")
            ) {
                Icon(
                    imageVector = if (miniState.isExpandedHeight) {
                        Icons.Outlined.CloseFullscreen
                    } else {
                        Icons.Outlined.OpenInFull
                    },
                    contentDescription = stringResource(
                        if (miniState.isExpandedHeight) {
                            R.string.mini_browser_shrink_split
                        } else {
                            R.string.mini_browser_expand_tall
                        }
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .testTag("mini_browser_close_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.mini_browser_close_end),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MiniRunningTabsStrip(
    tabs: List<BrowserTabModel>,
    activeTabId: String,
    miniUrl: String,
    onSelectMainTab: (String) -> Unit,
    onNewMainTab: () -> Unit,
    onLoadTabInMini: (String) -> Unit,
    onPullActiveTabToMini: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()
    val activeMainTab = remember(tabs, activeTabId) { tabs.firstOrNull { it.id == activeTabId } }
    val activeMainHasDiffWebUrl = activeMainTab != null &&
        !UrlUtils.isStartPage(activeMainTab.url) &&
        activeMainTab.url != miniUrl

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mini_running_tabs_strip"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 2.dp)
    ) {
        item(key = "mini_new_main_tab") {
            Surface(
                onClick = onNewMainTab,
                shape = CircleShape,
                color = palette.panel,
                border = BorderStroke(0.6.dp, palette.hairline),
                modifier = Modifier
                    .height(30.dp)
                    .testTag("mini_browser_new_tab_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.mini_browser_new_main_tab),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "${tabs.size}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (activeMainHasDiffWebUrl) {
            item(key = "mini_pull_active") {
                Surface(
                    onClick = onPullActiveTabToMini,
                    shape = CircleShape,
                    color = palette.panel,
                    border = BorderStroke(0.6.dp, palette.hairline),
                    modifier = Modifier
                        .height(30.dp)
                        .testTag("mini_browser_pull_active_tab")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowDownward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = stringResource(R.string.mini_browser_pull_main),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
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

            Surface(
                shape = CircleShape,
                color = if (isMainActive) palette.activeFill else palette.panel,
                border = BorderStroke(
                    width = if (isMainActive) 1.dp else 0.6.dp,
                    color = if (isMainActive) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f) else palette.hairline
                ),
                modifier = Modifier
                    .height(30.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        onClick = { onSelectMainTab(tab.id) },
                        onLongClick = { if (!isStart) onLoadTabInMini(tab.id) }
                    )
                    .testTag("mini_running_tab_${tab.id}")
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 152.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    when {
                        tab.isIncognito -> {
                            Icon(
                                imageVector = Icons.Outlined.Security,
                                contentDescription = null,
                                tint = OrbitIncognitoPurple,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        isMainActive -> {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface)
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Outlined.Tab,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                        }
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
