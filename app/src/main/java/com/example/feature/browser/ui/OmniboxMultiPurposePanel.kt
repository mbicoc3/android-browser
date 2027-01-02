package com.example.feature.browser.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.OrbitClipboardHelper
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.iconResId
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.OmniboxLocalMatch
import com.example.feature.browser.model.OmniboxSlashCommand
import com.example.feature.browser.model.OmniboxSmartHelper

data class OmniboxMultiPurposeCallbacks(
    val onPasteAndGo: (String) -> Unit,
    val onEditCurrentUrl: () -> Unit = {},
    val onCopyCurrentUrl: () -> Unit,
    val onDownloadCurrentUrl: () -> Unit,
    val onCollectCurrentImageUrl: () -> Unit = {},
    val onShareCurrentUrl: () -> Unit,
    val onInspectSiteData: () -> Unit,
    val onFindInPage: (String) -> Unit,
    val onToggleDesktopMode: () -> Unit,
    val onPinToHome: () -> Unit,
    val onOpenInPrivateTab: () -> Unit,
    val onSearchWithEngine: (String, SearchEngine) -> Unit,
    val onLocalMatchClick: (String) -> Unit,
    val onSuggestionClick: (String) -> Unit,
    val onFillOmniboxText: (String) -> Unit,
    val onCopyText: (String) -> Unit,
    val onExecuteSlashCommand: (OmniboxSlashCommand) -> Unit
)

@Composable
fun OmniboxMultiPurposePanel(
    query: String,
    currentUrl: String,
    isStartPage: Boolean,
    isDesktopMode: Boolean,
    activeSearchEngine: SearchEngine,
    directImage: DirectImageInfo?,
    localMatches: List<OmniboxLocalMatch>,
    suggestions: List<String>,
    isInputFocused: Boolean,
    callbacks: OmniboxMultiPurposeCallbacks,
    modifier: Modifier = Modifier,
    maxPanelHeight: Dp = 420.dp
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val hasClipboardText = remember(isInputFocused, isStartPage, currentUrl) {
        OrbitClipboardHelper.hasClipboardText(context, clipboardManager)
    }
    val trimmedQuery = query.trim()
    val queryIsDirectUrl = remember(trimmedQuery) { UrlUtils.looksLikeDirectUrl(trimmedQuery) }

    val smartAnswer = remember(trimmedQuery) {
        if (isInputFocused) OmniboxSmartHelper.evaluateSmartQuery(trimmedQuery) else null
    }
    val slashCommands = remember(trimmedQuery, isStartPage) {
        if (isInputFocused) OmniboxSmartHelper.matchCommands(trimmedQuery, isPageActive = !isStartPage) else emptyList()
    }
    val showEngineSwitcher = isInputFocused &&
        trimmedQuery.isNotBlank() &&
        !trimmedQuery.startsWith("/") &&
        !queryIsDirectUrl &&
        trimmedQuery != currentUrl

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxPanelHeight)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .verticalScroll(rememberScrollState())
            .padding(bottom = OrbitSpacing.xs)
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        if (!isStartPage && directImage != null) {
            DirectImageDetailCard(
                info = directImage,
                onCollect = callbacks.onCollectCurrentImageUrl,
                onDownload = callbacks.onDownloadCurrentUrl,
                onCopyUrl = callbacks.onCopyCurrentUrl
            )
        } else if (isInputFocused && !isStartPage && currentUrl.isNotBlank()) {
            CurrentPageQuickRow(
                currentUrl = currentUrl,
                onEditUrl = callbacks.onEditCurrentUrl,
                onCopyUrl = callbacks.onCopyCurrentUrl,
                onShareUrl = callbacks.onShareCurrentUrl
            )
        }

        if (smartAnswer != null) {
            OrbitSurfaceCard(
                selected = true,
                accentColor = MaterialTheme.colorScheme.onSurface,
                onClick = { callbacks.onCopyText(smartAnswer.value) },
                modifier = Modifier
                    .padding(horizontal = OrbitSpacing.sm, vertical = 6.dp)
                    .testTag("omnibox_smart_answer_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Calculate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = smartAnswer.value,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = smartAnswer.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.omnibox_action_copy_url),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        QuickActionChipStrip(
            isStartPage = isStartPage,
            isDesktopMode = isDesktopMode,
            hasClipboard = hasClipboardText,
            onPasteAndGo = {
                val clip = OrbitClipboardHelper.readClipboardText(context, clipboardManager)
                if (clip.isNotBlank()) {
                    callbacks.onPasteAndGo(clip)
                }
            },
            onShowCommands = { callbacks.onFillOmniboxText("/") },
            callbacks = callbacks
        )

        if (showEngineSwitcher) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = OrbitSpacing.sm, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(
                    items = SearchEngine.entries,
                    key = { it.id },
                    contentType = { "engine_pill" }
                ) { engine ->
                    OrbitSegmentPill(
                        label = engine.displayName,
                        selected = engine == activeSearchEngine,
                        leadingPainter = painterResource(id = engine.iconResId()),
                        onClick = { callbacks.onSearchWithEngine(trimmedQuery, engine) },
                        modifier = Modifier.testTag("omnibox_engine_${engine.id}")
                    )
                }
            }
        }

        if (isInputFocused &&
            trimmedQuery.isNotBlank() &&
            !trimmedQuery.startsWith("/") &&
            trimmedQuery != currentUrl &&
            queryIsDirectUrl
        ) {
            val resolvedDirect = UrlUtils.resolveInputToUrl(trimmedQuery, activeSearchEngine)
            OmniboxActionRow(
                icon = Icons.AutoMirrored.Outlined.ArrowForward,
                title = UrlUtils.extractHost(resolvedDirect),
                subtitle = resolvedDirect,
                badge = "Open",
                onClick = { callbacks.onLocalMatchClick(resolvedDirect) },
                modifier = Modifier.testTag("omnibox_direct_go_row")
            )
        }

        slashCommands.forEach { command ->
            OmniboxActionRow(
                icon = Icons.Outlined.Terminal,
                title = "${command.trigger}  ·  ${command.label}",
                subtitle = null,
                badge = "CMD",
                onClick = { callbacks.onExecuteSlashCommand(command) },
                modifier = Modifier.testTag("omnibox_cmd_${command.trigger.removePrefix("/")}")
            )
        }

        if (isInputFocused) {
            localMatches.forEach { match ->
                OmniboxActionRow(
                    icon = when {
                        match.isShortcut -> Icons.Outlined.PushPin
                        match.isBookmark -> Icons.Outlined.BookmarkBorder
                        else -> Icons.Outlined.History
                    },
                    title = match.title,
                    subtitle = match.url,
                    badge = when {
                        match.isShortcut -> "Shortcut"
                        match.isBookmark -> "Saved"
                        else -> "History"
                    },
                    onClick = { callbacks.onLocalMatchClick(match.url) },
                    tintPrimary = match.isBookmark || match.isShortcut
                )
            }

            suggestions.forEach { suggestion ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { callbacks.onSuggestionClick(suggestion) }
                        .padding(start = OrbitSpacing.md, end = OrbitSpacing.xs, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = suggestion,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { callbacks.onFillOmniboxText(suggestion) }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.NorthWest,
                            contentDescription = "Edit suggestion",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (!isStartPage &&
                trimmedQuery.length >= 2 &&
                !trimmedQuery.startsWith("/") &&
                trimmedQuery != currentUrl
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                OmniboxActionRow(
                    icon = Icons.Outlined.FindInPage,
                    title = "Find \"$trimmedQuery\" on this page",
                    subtitle = UrlUtils.extractHost(currentUrl),
                    badge = "Page",
                    onClick = { callbacks.onFindInPage(trimmedQuery) },
                    modifier = Modifier.testTag("omnibox_find_on_page_row")
                )
            }
        }
    }
}
