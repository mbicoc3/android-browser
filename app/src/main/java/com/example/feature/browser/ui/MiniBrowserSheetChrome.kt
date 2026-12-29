package com.example.feature.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitPopupMenu
import com.example.core.ui.components.OrbitPopupMenuDivider
import com.example.core.ui.components.OrbitPopupMenuItem
import com.example.core.ui.components.OrbitSearchEngineIcon
import com.example.core.ui.components.OrbitSearchPillSurface
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.components.rememberSynchronizedTextFieldState
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTextStyles
import com.example.feature.browser.model.MINI_BROWSER_SESSION_ID
import com.example.feature.browser.model.MiniBrowserHeightMode
import com.example.feature.browser.model.MiniBrowserUiState

@Composable
internal fun MiniBrowserTopBar(
    miniState: MiniBrowserUiState,
    searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    omniboxFocusRequester: FocusRequester,
    clipboardPreview: String? = null,
    onPasteAndGo: (String) -> Unit = {},
    onSubmitOmnibox: (String) -> Unit,
    onReloadOrStop: () -> Unit,
    onTogglePin: () -> Unit = {},
    onNewMiniTab: () -> Unit = {},
    onSelectHeightMode: (MiniBrowserHeightMode) -> Unit = {},
    onToggleIncognito: (Boolean) -> Unit = {},
    onToggleDesktopMode: () -> Unit = {},
    onOpenFind: () -> Unit = {},
    onToggleBookmark: () -> Unit = {},
    onCopyLink: () -> Unit = {},
    onSharePage: () -> Unit = {},
    onPromoteToTab: () -> Unit = {},
    onGoHome: () -> Unit = {},
    onClose: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val hasWebPage = miniState.hasActiveSession && !UrlUtils.isStartPage(miniState.url)
    var isFocused by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
    }
    val unfocusedText = if (hasWebPage) UrlUtils.extractHost(miniState.url) else ""
    val syncKey = "${miniState.activeMiniTabId}_${miniState.isIncognito}"
    val focusedBaseUrl = remember(syncKey, isFocused) { miniState.url }
    val textSync = rememberSynchronizedTextFieldState(
        externalText = if (isFocused) focusedBaseUrl else unfocusedText,
        isFocused = isFocused,
        onTextChange = {},
        selectAllOnFocusGain = true,
        syncKey = syncKey
    )
    val accentColor = if (miniState.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary
    val palette = rememberOrbitSurfacePalette()

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                OrbitSearchPillSurface(
                    focused = isFocused,
                    height = 40.dp,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                        miniState.isDesktopMode -> Icons.Outlined.DesktopWindows
                                        UrlUtils.isSecureHttps(miniState.url) -> Icons.Outlined.Lock
                                        else -> Icons.Outlined.Public
                                    },
                                    contentDescription = null,
                                    tint = if (miniState.isIncognito) {
                                        OrbitIncognitoPurple
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(OrbitSizes.IconCompact)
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
                                    textStyle = OrbitTextStyles.MonoCompact.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(accentColor),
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

                            if (isFocused && textSync.state.text.isNotEmpty()) {
                                IconButton(
                                    onClick = { textSync.clear() },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .testTag("mini_browser_clear_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.action_clear),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(OrbitSizes.IconCompact)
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
                                        .minimumInteractiveComponentSize()
                                        .size(32.dp)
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
                            } else if (hasWebPage) {
                                IconButton(
                                    onClick = onReloadOrStop,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(32.dp)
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
                        }

                        BrowserPageProgressBar(
                            tabId = MINI_BROWSER_SESSION_ID,
                            isLoading = miniState.isLoading,
                            progress = miniState.progress,
                            accentColor = accentColor,
                            height = 2.dp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(visible = !isFocused) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier.testTag("mini_browser_pin_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (miniState.isPinned) accentColor.copy(alpha = 0.14f)
                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                                )
                        ) {
                            Icon(
                                imageVector = if (miniState.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                contentDescription = stringResource(
                                    if (miniState.isPinned) R.string.mini_browser_unpin else R.string.mini_browser_pin
                                ),
                                tint = if (miniState.isPinned) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier.testTag("mini_browser_more_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.mini_browser_more_actions),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        OrbitPopupMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false }
                        ) {
                            OrbitPopupMenuItem(
                                text = stringResource(R.string.mini_browser_new_mini_tab),
                                icon = Icons.Outlined.Add,
                                onClick = { showMoreMenu = false; onNewMiniTab() },
                                modifier = Modifier.testTag("mini_menu_new_mini_tab")
                            )
                            if (hasWebPage) {
                                OrbitPopupMenuItem(
                                    text = stringResource(R.string.mini_browser_find_in_page),
                                    icon = Icons.Outlined.Search,
                                    onClick = { showMoreMenu = false; onOpenFind() },
                                    modifier = Modifier.testTag("mini_menu_find")
                                )
                                OrbitPopupMenuItem(
                                    text = stringResource(R.string.mini_browser_desktop_site),
                                    icon = Icons.Outlined.DesktopWindows,
                                    active = miniState.isDesktopMode,
                                    onClick = { showMoreMenu = false; onToggleDesktopMode() },
                                    modifier = Modifier.testTag("mini_menu_desktop")
                                )
                                OrbitPopupMenuItem(
                                    text = stringResource(
                                        if (miniState.isBookmarked) R.string.mini_browser_remove_bookmark
                                        else R.string.mini_browser_save_bookmark
                                    ),
                                    icon = if (miniState.isBookmarked) Icons.Outlined.BookmarkAdded else Icons.Outlined.BookmarkBorder,
                                    active = miniState.isBookmarked,
                                    onClick = { showMoreMenu = false; onToggleBookmark() },
                                    modifier = Modifier.testTag("mini_menu_bookmark")
                                )
                                OrbitPopupMenuItem(
                                    text = stringResource(R.string.mini_browser_copy_link),
                                    icon = Icons.Outlined.ContentCopy,
                                    onClick = { showMoreMenu = false; onCopyLink() },
                                    modifier = Modifier.testTag("mini_menu_copy")
                                )
                                OrbitPopupMenuItem(
                                    text = stringResource(R.string.mini_browser_share),
                                    icon = Icons.Outlined.Share,
                                    onClick = { showMoreMenu = false; onSharePage() },
                                    modifier = Modifier.testTag("mini_menu_share")
                                )
                                OrbitPopupMenuDivider()
                            }
                            OrbitPopupMenuItem(
                                text = stringResource(R.string.mini_browser_private_mode),
                                icon = Icons.Outlined.Security,
                                active = miniState.isIncognito,
                                onClick = { showMoreMenu = false; onToggleIncognito(!miniState.isIncognito) },
                                modifier = Modifier.testTag("mini_menu_private")
                            )
                            if (hasWebPage) {
                                OrbitPopupMenuItem(
                                    text = stringResource(R.string.mini_browser_promote_tab),
                                    icon = Icons.AutoMirrored.Outlined.OpenInNew,
                                    onClick = { showMoreMenu = false; onPromoteToTab() },
                                    modifier = Modifier.testTag("mini_menu_promote")
                                )
                                OrbitPopupMenuItem(
                                    text = stringResource(R.string.mini_browser_home),
                                    icon = Icons.Outlined.Home,
                                    onClick = { showMoreMenu = false; onGoHome() },
                                    modifier = Modifier.testTag("mini_menu_home")
                                )
                            }
                            OrbitPopupMenuDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                listOf(
                                    Triple(
                                        MiniBrowserHeightMode.COMPACT,
                                        R.string.mini_browser_height_compact,
                                        "mini_menu_height_compact"
                                    ),
                                    Triple(
                                        MiniBrowserHeightMode.TALL,
                                        R.string.mini_browser_height_tall,
                                        "mini_menu_height_tall"
                                    ),
                                    Triple(
                                        MiniBrowserHeightMode.FULL,
                                        R.string.mini_browser_height_full,
                                        "mini_menu_height_full"
                                    )
                                ).forEach { (mode, labelRes, tag) ->
                                    val selected = miniState.heightMode == mode
                                    Surface(
                                        onClick = { showMoreMenu = false; onSelectHeightMode(mode) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) palette.activeFill else palette.panel,
                                        border = BorderStroke(
                                            width = if (selected) 1.dp else OrbitBorders.Divider,
                                            color = if (selected) accentColor.copy(alpha = 0.55f) else palette.hairline
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag(tag)
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = stringResource(labelRes),
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                                ),
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("mini_browser_close_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.mini_browser_close_end),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        AnimatedVisibility(visible = isFocused && !clipboardPreview.isNullOrBlank()) {
            val clip = clipboardPreview.orEmpty()
            Surface(
                onClick = {
                    focusManager.clearFocus()
                    onPasteAndGo(clip)
                },
                shape = RoundedCornerShape(12.dp),
                color = palette.panel,
                border = BorderStroke(OrbitBorders.Hairline, palette.hairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp)
                    .testTag("mini_browser_paste_go")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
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
                        text = clip,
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
