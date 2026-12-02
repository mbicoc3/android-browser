package com.example.feature.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitEmerald
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.browser.model.OmniboxSmartHelper

@Composable
internal fun DirectImageDetailCard(
    info: DirectImageInfo,
    onCollect: () -> Unit,
    onDownload: () -> Unit,
    onCopyUrl: () -> Unit
) {
    OrbitSurfaceCard(
        selected = true,
        accentColor = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(horizontal = OrbitSpacing.sm, vertical = 6.dp)
            .testTag("omnibox_direct_image_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = buildString {
                        append(
                            if (info.hasValidDimensions) {
                                "${info.width} × ${info.height} px"
                            } else {
                                "Direct Image"
                            }
                        )
                        info.fileSizeLabel?.let { size ->
                            append(" · ")
                            append(size)
                        }
                    },
                    style = OrbitMonoStyle.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = OmniboxSmartHelper.formatImageSummary(info),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OrbitGhostButton(
                text = stringResource(R.string.collections_collect_action),
                onClick = onCollect,
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.testTag("omnibox_direct_image_collect_button")
            )
            OrbitGhostButton(
                text = stringResource(R.string.omnibox_action_copy_url),
                onClick = onCopyUrl,
                contentPadding = PaddingValues(horizontal = 8.dp)
            )
            OrbitGhostButton(
                text = stringResource(R.string.omnibox_action_download),
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 8.dp)
            )
        }
    }
}

@Composable
internal fun CurrentPageQuickRow(
    currentUrl: String,
    onEditUrl: () -> Unit,
    onCopyUrl: () -> Unit,
    onShareUrl: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = OrbitSpacing.md, end = OrbitSpacing.xs, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Public,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = UrlUtils.extractHost(currentUrl),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = currentUrl,
                style = OrbitMonoStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onEditUrl,
            modifier = Modifier
                .size(36.dp)
                .testTag("omnibox_current_page_edit")
        ) {
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = stringResource(R.string.omnibox_action_edit_url),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onCopyUrl,
            modifier = Modifier
                .size(36.dp)
                .testTag("omnibox_current_page_copy")
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = stringResource(R.string.omnibox_action_copy_url),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onShareUrl,
            modifier = Modifier
                .size(36.dp)
                .testTag("omnibox_current_page_share")
        ) {
            Icon(
                imageVector = Icons.Rounded.Share,
                contentDescription = stringResource(R.string.omnibox_action_share),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun QuickActionChipStrip(
    isStartPage: Boolean,
    isDesktopMode: Boolean,
    hasClipboard: Boolean,
    clipboardIsUrl: Boolean,
    onPasteAndGo: () -> Unit,
    onShowCommands: () -> Unit,
    callbacks: OmniboxMultiPurposeCallbacks
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("omnibox_quick_action_strip"),
        contentPadding = PaddingValues(horizontal = OrbitSpacing.sm, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (hasClipboard) {
            item {
                QuickChip(
                    label = stringResource(
                        if (clipboardIsUrl) R.string.omnibox_action_paste_go
                        else R.string.omnibox_action_paste_search
                    ),
                    icon = Icons.Rounded.ContentPasteGo,
                    onClick = onPasteAndGo,
                    testTag = "omnibox_action_paste_go"
                )
            }
        }
        if (!isStartPage) {
            item {
                QuickChip(
                    label = stringResource(R.string.omnibox_action_copy_url),
                    icon = Icons.Rounded.ContentCopy,
                    onClick = callbacks.onCopyCurrentUrl,
                    testTag = "omnibox_action_copy_url"
                )
            }
            item {
                QuickChip(
                    label = stringResource(R.string.omnibox_action_download),
                    icon = Icons.Rounded.Download,
                    onClick = callbacks.onDownloadCurrentUrl,
                    testTag = "omnibox_action_download"
                )
            }
            item {
                QuickChip(
                    label = stringResource(R.string.omnibox_action_share),
                    icon = Icons.Rounded.Share,
                    onClick = callbacks.onShareCurrentUrl,
                    testTag = "omnibox_action_share"
                )
            }
            item {
                QuickChip(
                    label = stringResource(R.string.omnibox_action_site_data),
                    icon = Icons.Rounded.Storage,
                    onClick = callbacks.onInspectSiteData,
                    testTag = "omnibox_action_site_data"
                )
            }
            item {
                QuickChip(
                    label = stringResource(R.string.omnibox_action_find),
                    icon = Icons.Rounded.FindInPage,
                    onClick = { callbacks.onFindInPage("") },
                    testTag = "omnibox_action_find"
                )
            }
            item {
                OrbitSegmentPill(
                    label = stringResource(R.string.omnibox_action_desktop),
                    selected = isDesktopMode,
                    leadingIcon = Icons.Rounded.DesktopWindows,
                    onClick = callbacks.onToggleDesktopMode,
                    modifier = Modifier.testTag("omnibox_action_desktop")
                )
            }
            item {
                QuickChip(
                    label = stringResource(R.string.omnibox_action_pin),
                    icon = Icons.Rounded.PushPin,
                    onClick = callbacks.onPinToHome,
                    testTag = "omnibox_action_pin"
                )
            }
            item {
                QuickChip(
                    label = stringResource(R.string.omnibox_action_private),
                    icon = Icons.Rounded.Security,
                    onClick = callbacks.onOpenInPrivateTab,
                    testTag = "omnibox_action_private"
                )
            }
        }
        item {
            QuickChip(
                label = "/ Commands",
                icon = Icons.Rounded.Terminal,
                onClick = onShowCommands,
                testTag = "omnibox_action_commands"
            )
        }
    }
}

@Composable
private fun QuickChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String
) {
    OrbitActionPill(
        label = label,
        leadingIcon = icon,
        onClick = onClick,
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
internal fun OmniboxActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    badge: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tintPrimary: Boolean = false
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = OrbitSpacing.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (tintPrimary) OrbitEmerald else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        OrbitBadgeChip(text = badge)
    }
}
