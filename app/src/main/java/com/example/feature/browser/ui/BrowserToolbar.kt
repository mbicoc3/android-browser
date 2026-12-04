package com.example.feature.browser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.OrbitClipboardHelper
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.components.OrbitSearchPillSurface
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitEmerald
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.OmniboxLocalMatch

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
    onOpenTabs: () -> Unit = {},
    onSwitchTab: (Int) -> Unit = {},
    onInspectSiteData: (() -> Unit)? = null,
    onDirectImageDownload: () -> Unit = {},
    multiPurposeCallbacks: OmniboxMultiPurposeCallbacks,
    pageMenuCallbacks: BrowserPageMenuCallbacks,
    applyStatusBarPadding: Boolean = true,
    showProgressBar: Boolean = true,
    modifier: Modifier = Modifier
) {
    val currentUrl = activeTab?.url.orEmpty()
    val isStartPage = UrlUtils.isStartPage(currentUrl)
    val isSecure = UrlUtils.isSecureHttps(currentUrl)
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
    val currentOnOpenTabs by rememberUpdatedState(onOpenTabs)
    val currentOnSwitchTab by rememberUpdatedState(onSwitchTab)
    var showMoreMenu by remember { mutableStateOf(false) }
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
                        .graphicsLayer { translationX = pillOffsetX.value }
                        .omniboxPillSwipeGestures(
                            pillOffsetX = pillOffsetX,
                            pillScope = pillScope,
                            haptic = haptic,
                            isBlockedProvider = { currentFocused || currentQuickOpen },
                            onOpenTabs = { currentOnOpenTabs() },
                            onSwitchTab = { offset -> currentOnSwitchTab(offset) }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        var wasFocused by remember { mutableStateOf(false) }
                        var lastCursorEndRequestId by remember { mutableStateOf(cursorEndRequestId) }
                        var focusedFieldValue by remember(activeTab?.id) {
                            mutableStateOf(
                                TextFieldValue(
                                    text = omniboxText,
                                    selection = TextRange(omniboxText.length)
                                )
                            )
                        }
                        val inspectAction = if (!isStartPage) onInspectSiteData else null
                        Box(
                            modifier = Modifier
                                .size(width = 34.dp, height = 40.dp)
                                .clip(CircleShape)
                                .then(
                                    if (inspectAction != null) {
                                        Modifier
                                            .clickable(onClick = inspectAction)
                                            .testTag("omnibox_site_data_button")
                                    } else {
                                        Modifier
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when {
                                    isIncognito -> Icons.Rounded.Security
                                    isStartPage -> Icons.Rounded.Search
                                    isSecure -> Icons.Rounded.Lock
                                    else -> Icons.Rounded.Public
                                },
                                contentDescription = if (inspectAction != null) {
                                    stringResource(R.string.site_data_inspect_icon_desc)
                                } else {
                                    null
                                },
                                tint = when {
                                    isIncognito -> OrbitIncognitoPurple
                                    isSecure -> OrbitEmerald
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))

                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            LaunchedEffect(isOmniboxFocused, omniboxText, activeTab?.id, cursorEndRequestId) {
                                val forceCursorEnd = cursorEndRequestId != lastCursorEndRequestId
                                if (forceCursorEnd) {
                                    lastCursorEndRequestId = cursorEndRequestId
                                    focusedFieldValue = TextFieldValue(
                                        text = omniboxText,
                                        selection = TextRange(omniboxText.length)
                                    )
                                } else if (isOmniboxFocused) {
                                    if (!wasFocused) {
                                        focusedFieldValue = TextFieldValue(
                                            text = omniboxText,
                                            selection = if (omniboxText.isNotEmpty()) {
                                                TextRange(0, omniboxText.length)
                                            } else {
                                                TextRange.Zero
                                            }
                                        )
                                    } else if (focusedFieldValue.text != omniboxText) {
                                        focusedFieldValue = TextFieldValue(
                                            text = omniboxText,
                                            selection = TextRange(omniboxText.length)
                                        )
                                    }
                                } else if (focusedFieldValue.text != omniboxText) {
                                    focusedFieldValue = TextFieldValue(
                                        text = omniboxText,
                                        selection = TextRange(omniboxText.length)
                                    )
                                }
                                wasFocused = isOmniboxFocused
                            }
                            val unfocusedDisplay = if (isStartPage) "" else UrlUtils.extractHost(currentUrl)
                            val activeFieldValue = if (isOmniboxFocused) {
                                focusedFieldValue
                            } else {
                                TextFieldValue(unfocusedDisplay, TextRange(unfocusedDisplay.length))
                            }

                            if ((isOmniboxFocused && focusedFieldValue.text.isEmpty()) ||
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
                                value = activeFieldValue,
                                onValueChange = { updated ->
                                    focusedFieldValue = updated
                                    if (updated.text != omniboxText) {
                                        onTextChange(updated.text)
                                    }
                                },
                                singleLine = true,
                                textStyle = OrbitMonoStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        val queryToSubmit = if (isOmniboxFocused) {
                                            focusedFieldValue.text
                                        } else {
                                            omniboxText
                                        }
                                        onSubmitInput(queryToSubmit)
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .onFocusChanged { onFocusChange(it.isFocused) }
                                    .testTag("omnibox_input")
                            )
                        }

                        if (!isOmniboxFocused && !isStartPage && !activeTab?.sandboxName.isNullOrBlank()) {
                            val sbColor = Color(activeTab.sandboxColorHex ?: 0xFF38BDF8)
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
                                accentColor = MaterialTheme.colorScheme.primary,
                                leadingIcon = Icons.Rounded.Image,
                                onClick = onToggleQuickPanel,
                                modifier = Modifier
                                    .widthIn(max = 160.dp)
                                    .padding(horizontal = 3.dp)
                                    .testTag("omnibox_image_dimension_badge")
                            )
                            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                                IconButton(
                                    onClick = onDirectImageDownload,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .testTag("omnibox_direct_image_download_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = stringResource(R.string.omnibox_action_download),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else if (!isOmniboxFocused && !isStartPage && (activeTab?.blockedTrackersCount ?: 0) > 0) {
                            Text(
                                text = "${activeTab?.blockedTrackersCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = OrbitEmerald,
                                modifier = Modifier.padding(end = 2.dp)
                            )
                        }

                        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                            if (isOmniboxFocused) {
                                if (omniboxText.isNotEmpty() || focusedFieldValue.text.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            focusedFieldValue = TextFieldValue("")
                                            onTextChange("")
                                        },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .testTag("omnibox_clear_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.action_clear),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val queryToSubmit = if (isOmniboxFocused) {
                                                focusedFieldValue.text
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
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = stringResource(R.string.omnibox_action_go),
                                            tint = MaterialTheme.colorScheme.primary,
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
                                            imageVector = Icons.Rounded.ContentPasteGo,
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
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = stringResource(R.string.omnibox_url_actions_desc),
                                        tint = if (isQuickPanelOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                                IconButton(
                                    onClick = onReloadOrStop,
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .testTag("omnibox_reload_button")
                                ) {
                                    Icon(
                                        imageVector = if (activeTab?.isLoading == true) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                        contentDescription = stringResource(
                                            if (activeTab?.isLoading == true) R.string.action_stop else R.string.action_reload
                                        ),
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
                                    imageVector = Icons.Rounded.MoreVert,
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
                            lastShareComponent = lastShareComponent,
                            lastShareAppLabel = lastShareAppLabel,
                            callbacks = pageMenuCallbacks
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
