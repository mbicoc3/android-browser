package com.example.feature.browser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.example.core.ui.theme.DEFAULT_SANDBOX_COLOR_HEX
import com.example.core.ui.theme.OrbitSizes
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.OrbitClipboardHelper
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.components.OrbitSearchEngineIcon
import com.example.core.ui.components.OrbitSearchEngineMenu
import com.example.core.ui.components.OrbitSearchPillSurface
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.components.rememberSynchronizedTextFieldState
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.webengine.HttpsFirstPolicy
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.OmniboxLocalMatch
import com.example.feature.extensions.model.InstalledExtensionUi

@Composable
fun BrowserOmniboxBar(
    activeTab: BrowserTabModel?,
    omniboxText: String,
    isOmniboxFocused: Boolean,
    cursorEndRequestId: Int = 0,
    omniboxPanelMaxHeight: Dp = 420.dp,
    isQuickPanelOpen: Boolean,
    isBookmarked: Boolean,
    lastShareComponent: String,
    lastShareAppLabel: String,
    activeSearchEngine: SearchEngine,
    suggestions: List<String>,
    localMatches: List<OmniboxLocalMatch>,
    focusRequester: FocusRequester,
    onTextChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onToggleQuickPanel: () -> Unit,
    onSubmit: () -> Unit,
    onSubmitInput: (String) -> Unit = { _ -> onSubmit() },
    onReloadOrStop: () -> Unit,
    onHardReload: (() -> Unit)? = null,
    onOpenTabs: () -> Unit = {},
    onSwitchTab: (Int) -> Unit = {},
    tabsCount: Int = 2,
    onInspectSiteData: (() -> Unit)? = null,
    onDirectImageDownload: () -> Unit = {},
    multiPurposeCallbacks: OmniboxMultiPurposeCallbacks,
    pageMenuCallbacks: BrowserPageMenuCallbacks,
    enabledExtensions: List<InstalledExtensionUi> = emptyList(),
    miniResumeHost: String? = null,
    applyStatusBarPadding: Boolean = true,
    showProgressBar: Boolean = true,
    showSystemAutofillAction: Boolean = false,
    onSelectSearchEngine: ((SearchEngine) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val currentUrl = activeTab?.url.orEmpty()
    val isStartPage = UrlUtils.isStartPage(currentUrl)
    val isSecure = UrlUtils.isSecureHttps(currentUrl)
    val isInsecureHttp = !isStartPage && HttpsFirstPolicy.isInsecureHttpPage(currentUrl)
    val isIncognito = activeTab?.isIncognito == true
    val directImage = activeTab?.directImage
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val palette = rememberOrbitSurfacePalette()
    val hasClipboardText = if (isOmniboxFocused && omniboxText.isEmpty()) {
        OrbitClipboardHelper.hasClipboardText(context, clipboardManager)
    } else {
        false
    }
    val haptic = LocalHapticFeedback.current
    val currentFocused by rememberUpdatedState(isOmniboxFocused)
    val currentQuickOpen by rememberUpdatedState(isQuickPanelOpen)
    val currentTabsCount by rememberUpdatedState(tabsCount)
    val currentOnOpenTabs by rememberUpdatedState(onOpenTabs)
    val currentOnSwitchTab by rememberUpdatedState(onSwitchTab)
    var showMoreMenu by remember { mutableStateOf(false) }
    var showEngineMenu by remember { mutableStateOf(false) }
    val pillScope = rememberCoroutineScope()
    val pillOffsetX = remember { Animatable(0f) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (applyStatusBarPadding) {
                        Modifier.windowInsetsPadding(WindowInsets.statusBars)
                    } else {
                        Modifier
                    }
                )
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = OrbitSpacing.sm, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                OrbitSearchPillSurface(
                    focused = isOmniboxFocused || isQuickPanelOpen,
                    height = OrbitControlTokens.OmniboxHeight,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .omniboxPillSwipeGestures(
                            pillOffsetX = pillOffsetX,
                            pillScope = pillScope,
                            haptic = haptic,
                            isBlockedProvider = { currentFocused || currentQuickOpen },
                            canSwitchTabProvider = { currentTabsCount > 1 },
                            onOpenTabs = { currentOnOpenTabs() },
                            onSwitchTab = { offset -> currentOnSwitchTab(offset) }
                        )
                        .graphicsLayer { translationX = pillOffsetX.value }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val unfocusedDisplay = if (isStartPage) "" else UrlUtils.extractHost(currentUrl)
                        val externalOmniboxText = if (isOmniboxFocused) omniboxText else unfocusedDisplay
                        var hasComposeFocus by remember(activeTab?.id) { mutableStateOf(false) }
                        val textSync = rememberSynchronizedTextFieldState(
                            externalText = externalOmniboxText,
                            isFocused = isOmniboxFocused,
                            onTextChange = { updated ->
                                if (isOmniboxFocused || hasComposeFocus) {
                                    onTextChange(updated)
                                }
                            },
                            cursorEndRequestId = cursorEndRequestId,
                            selectAllOnFocusGain = true,
                            syncKey = activeTab?.id
                        )
                        val showSearchEngineIcon = isOmniboxFocused || isStartPage
                        val inspectAction = if (!isStartPage && !isOmniboxFocused) onInspectSiteData else null
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(width = 34.dp, height = 40.dp)
                                    .clip(CircleShape)
                                    .then(
                                        when {
                                            showSearchEngineIcon && onSelectSearchEngine != null -> Modifier
                                                .clickable { showEngineMenu = true }
                                                .testTag("omnibox_search_engine_button")
                                            inspectAction != null -> Modifier
                                                .clickable(onClick = inspectAction)
                                                .testTag("omnibox_site_data_button")
                                            else -> Modifier
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (showSearchEngineIcon) {
                                    OrbitSearchEngineIcon(
                                        searchEngine = activeSearchEngine,
                                        tint = if (isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.onSurfaceVariant,
                                        contentDescription = stringResource(
                                            R.string.search_engine_selector_desc,
                                            activeSearchEngine.displayName
                                        ),
                                        modifier = Modifier
                                            .size(17.dp)
                                            .testTag("omnibox_search_engine_icon")
                                    )
                                } else {
                                    Icon(
                                        imageVector = when {
                                            isInsecureHttp -> Icons.Outlined.LockOpen
                                            isIncognito -> Icons.Outlined.Security
                                            isSecure -> Icons.Outlined.Lock
                                            else -> Icons.Outlined.Public
                                        },
                                        contentDescription = when {
                                            isInsecureHttp -> stringResource(R.string.https_insecure_icon_desc)
                                            inspectAction != null -> stringResource(R.string.site_data_inspect_icon_desc)
                                            else -> null
                                        },
                                        tint = when {
                                            isInsecureHttp -> MaterialTheme.colorScheme.error
                                            isIncognito -> OrbitIncognitoPurple
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (showSearchEngineIcon && onSelectSearchEngine != null) {
                                OrbitSearchEngineMenu(
                                    expanded = showEngineMenu,
                                    activeEngine = activeSearchEngine,
                                    onDismissRequest = { showEngineMenu = false },
                                    onSelectEngine = onSelectSearchEngine,
                                    menuTestTag = "omnibox_search_engine_menu",
                                    optionTagPrefix = "omnibox_search_engine_option_"
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))

                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if ((isOmniboxFocused && textSync.state.text.isEmpty()) ||
                                (!isOmniboxFocused && isStartPage)
                            ) {
                                Text(
                                    text = stringResource(R.string.omnibox_placeholder),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                state = textSync.state,
                                inputTransformation = textSync.inputTransformation,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                textStyle = OrbitMonoStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Text,
                                    imeAction = ImeAction.Go
                                ),
                                onKeyboardAction = KeyboardActionHandler {
                                    val queryToSubmit = if (isOmniboxFocused) {
                                        textSync.state.text.toString()
                                    } else {
                                        omniboxText
                                    }
                                    onSubmitInput(queryToSubmit)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .onFocusChanged {
                                        hasComposeFocus = it.isFocused
                                        onFocusChange(it.isFocused)
                                    }
                                    .testTag("omnibox_input")
                            )
                        }

                        if (!isOmniboxFocused && !isStartPage && !activeTab?.sandboxName.isNullOrBlank()) {
                            val sbColor = Color(activeTab.sandboxColorHex ?: DEFAULT_SANDBOX_COLOR_HEX)
                            OrbitBadgeChip(
                                text = activeTab.sandboxName,
                                accentColor = sbColor,
                                leadingDot = true,
                                onClick = pageMenuCallbacks.onOpenSandboxPicker,
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .testTag("omnibox_sandbox_badge")
                            )
                        } else if (!isOmniboxFocused && !isStartPage && directImage != null) {
                            OrbitBadgeChip(
                                text = directImage.compactBadgeLabel,
                                leadingIcon = Icons.Outlined.Image,
                                onClick = onToggleQuickPanel,
                                modifier = Modifier
                                    .widthIn(max = OrbitSizes.BadgeMaxWidth)
                                    .padding(horizontal = 3.dp)
                                    .testTag("omnibox_image_dimension_badge")
                            )
                            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                                IconButton(
                                    onClick = onDirectImageDownload,
                                    modifier = Modifier
                                        .size(OrbitSizes.CompactIconButton)
                                        .testTag("omnibox_direct_image_download_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = stringResource(R.string.omnibox_action_download),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else if (!isOmniboxFocused && !isStartPage && (activeTab?.blockedTrackersCount ?: 0) > 0) {
                            Text(
                                text = "${activeTab?.blockedTrackersCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 2.dp)
                            )
                        }

                        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                            if (isOmniboxFocused) {
                                if (omniboxText.isNotEmpty() || textSync.state.text.isNotEmpty()) {
                                    IconButton(
                                        onClick = { textSync.clear() },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .testTag("omnibox_clear_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = stringResource(R.string.action_clear),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val queryToSubmit = if (isOmniboxFocused) {
                                                textSync.state.text.toString()
                                            } else {
                                                omniboxText
                                            }
                                            onSubmitInput(queryToSubmit)
                                        },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .testTag("omnibox_go_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                            contentDescription = stringResource(R.string.omnibox_action_go),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                } else if (hasClipboardText) {
                                    IconButton(
                                        onClick = {
                                            val clipText = OrbitClipboardHelper.readClipboardText(context, clipboardManager)
                                            if (clipText.isNotBlank()) {
                                                multiPurposeCallbacks.onPasteAndGo(clipText)
                                            }
                                        },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .testTag("omnibox_paste_go_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentPasteGo,
                                            contentDescription = stringResource(R.string.omnibox_action_paste_go),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            } else if (!isStartPage) {
                                IconButton(
                                    onClick = onToggleQuickPanel,
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .testTag("omnibox_quick_actions_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.AutoAwesome,
                                        contentDescription = stringResource(R.string.omnibox_url_actions_desc),
                                        tint = if (isQuickPanelOpen) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                                val isLoading = activeTab?.isLoading == true
                                val currentOnReloadOrStop by rememberUpdatedState(onReloadOrStop)
                                val currentOnHardReload by rememberUpdatedState(onHardReload)
                                val reloadDesc = stringResource(
                                    if (isLoading) R.string.action_stop else R.string.action_reload
                                )
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .combinedClickable(
                                            onClick = { currentOnReloadOrStop() },
                                            onLongClick = if (!isLoading && currentOnHardReload != null) {
                                                {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    currentOnHardReload?.invoke()
                                                }
                                            } else {
                                                null
                                            }
                                        )
                                        .testTag("omnibox_reload_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isLoading) Icons.Outlined.Close else Icons.Outlined.Refresh,
                                        contentDescription = reloadDesc,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isStartPage) {
                    Box {
                        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .testTag("omnibox_more_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = stringResource(R.string.action_more_options),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        BrowserPageMoreMenu(
                            expanded = showMoreMenu,
                            onDismiss = { showMoreMenu = false },
                            currentUrl = currentUrl,
                            isBookmarked = isBookmarked,
                            isDesktopMode = activeTab?.isDesktopMode == true,
                            isDirectImage = directImage != null,
                            activeSandboxName = activeTab?.sandboxName,
                            miniResumeHost = miniResumeHost,
                            lastShareComponent = lastShareComponent,
                            lastShareAppLabel = lastShareAppLabel,
                            callbacks = pageMenuCallbacks,
                            enabledExtensions = enabledExtensions,
                            showSystemAutofillAction = showSystemAutofillAction
                        )
                    }
                }
            }

                if (showProgressBar && !isStartPage && activeTab != null) {
                    BrowserPageProgressBar(
                        tabId = activeTab.id,
                        isLoading = activeTab.isLoading,
                        progress = activeTab.progress,
                        accentColor = if (isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
            if (!isStartPage && !isOmniboxFocused && !isQuickPanelOpen) {
                HorizontalDivider(thickness = 0.6.dp, color = palette.hairline)
            }

            if (isOmniboxFocused || isQuickPanelOpen) {
                OmniboxMultiPurposePanel(
                    query = omniboxText,
                    currentUrl = currentUrl,
                    isStartPage = isStartPage,
                    isDesktopMode = activeTab?.isDesktopMode == true,
                    activeSearchEngine = activeSearchEngine,
                    directImage = directImage,
                    localMatches = localMatches,
                    suggestions = suggestions,
                    isInputFocused = isOmniboxFocused,
                    maxPanelHeight = omniboxPanelMaxHeight,
                    callbacks = multiPurposeCallbacks
                )
            }
        }
    }
}
