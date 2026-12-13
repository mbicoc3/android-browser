package com.example.feature.browser.ui

import android.content.ComponentName
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.example.R
import com.example.core.common.OrbitShareHelper
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.components.OrbitPopupMenu
import com.example.core.ui.components.OrbitPopupMenuDivider
import com.example.core.ui.components.OrbitPopupMenuItem
import com.example.core.ui.components.OrbitSwitch
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.feature.extensions.model.InstalledExtensionUi

data class BrowserPageMenuCallbacks(
    val onToggleBookmark: () -> Unit,
    val onCollectImage: () -> Unit = {},
    val onScrapeImages: () -> Unit = {},
    val onShare: () -> Unit,
    val onQuickShare: () -> Unit,
    val onToggleDesktopMode: () -> Unit,
    val onAddToSpeedDial: () -> Unit,
    val onFindInPage: () -> Unit,
    val onSaveOffline: () -> Unit,
    val onOpenSiteData: () -> Unit,
    val onOpenSandboxPicker: () -> Unit = {},
    val onOpenExtensions: () -> Unit = {},
    val onOpenExtensionAction: (String) -> Unit = {},
    val onOpenExtensionOptions: (String) -> Unit = {}
)

@Composable
fun BrowserPageMoreMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    currentUrl: String,
    isBookmarked: Boolean,
    isDesktopMode: Boolean,
    isDirectImage: Boolean = false,
    activeSandboxName: String? = null,
    lastShareComponent: String,
    lastShareAppLabel: String,
    callbacks: BrowserPageMenuCallbacks,
    enabledExtensions: List<InstalledExtensionUi> = emptyList()
) {
    val context = LocalContext.current
    val palette = rememberOrbitSurfacePalette()
    val isOfflineArchive = UrlUtils.isOfflineArchiveUrl(currentUrl)
    val hasQuickTarget = remember(lastShareComponent) {
        val comp = ComponentName.unflattenFromString(lastShareComponent)
        comp != null && OrbitShareHelper.isComponentAvailable(context, comp)
    }
    val quickAppIcon = remember(lastShareComponent, hasQuickTarget) {
        if (!hasQuickTarget) null
        else OrbitShareHelper.resolveComponentIcon(context, lastShareComponent)
            ?.let { drawable -> runCatching { drawable.toBitmap(64, 64).asImageBitmap() }.getOrNull() }
    }

    OrbitPopupMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("browser_page_more_menu")
    ) {
        OrbitPopupMenuItem(
            text = if (isBookmarked) {
                stringResource(R.string.more_menu_bookmarked)
            } else {
                stringResource(R.string.more_menu_add_bookmark)
            },
            icon = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
            active = isBookmarked,
            onClick = {
                onDismiss()
                callbacks.onToggleBookmark()
            },
            modifier = Modifier.testTag("more_menu_bookmark")
        )

        if (isDirectImage) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.collections_collect_image),
                icon = Icons.Rounded.CollectionsBookmark,
                onClick = {
                    onDismiss()
                    callbacks.onCollectImage()
                },
                modifier = Modifier.testTag("more_menu_collect_image")
            )
        } else if (!isOfflineArchive) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.collections_scrape_page),
                icon = Icons.Rounded.AutoAwesome,
                onClick = {
                    onDismiss()
                    callbacks.onScrapeImages()
                },
                modifier = Modifier.testTag("more_menu_scrape_images")
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = OrbitControlTokens.ControlHeight)
                .testTag("more_menu_share_row"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = OrbitControlTokens.ControlHeight)
                    .clickable {
                        onDismiss()
                        callbacks.onShare()
                    }
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                    .testTag("more_menu_share_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(palette.tile.copy(alpha = 0.9f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.more_menu_share),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            val quickShareDesc = if (hasQuickTarget && lastShareAppLabel.isNotBlank()) {
                stringResource(R.string.more_menu_quick_share_app, lastShareAppLabel)
            } else {
                stringResource(R.string.more_menu_quick_share)
            }
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable {
                        onDismiss()
                        callbacks.onQuickShare()
                    }
                    .testTag("more_menu_quick_share_button"),
                contentAlignment = Alignment.Center
            ) {
                if (quickAppIcon != null) {
                    Image(
                        bitmap = quickAppIcon,
                        contentDescription = quickShareDesc,
                        modifier = Modifier.size(22.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = quickShareDesc,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        OrbitPopupMenuDivider()

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_desktop_agent),
            icon = Icons.Rounded.DesktopWindows,
            active = isDesktopMode,
            trailing = {
                OrbitSwitch(
                    checked = isDesktopMode,
                    onCheckedChange = null
                )
            },
            onClick = {
                onDismiss()
                callbacks.onToggleDesktopMode()
            },
            modifier = Modifier.testTag("more_menu_desktop_agent")
        )

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_add_speed_dial),
            icon = Icons.Rounded.PushPin,
            enabled = !isOfflineArchive,
            onClick = {
                onDismiss()
                callbacks.onAddToSpeedDial()
            },
            modifier = Modifier.testTag("more_menu_speed_dial")
        )

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_find_page),
            icon = Icons.Rounded.FindInPage,
            onClick = {
                onDismiss()
                callbacks.onFindInPage()
            },
            modifier = Modifier.testTag("more_menu_find_in_page")
        )

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_save_offline),
            icon = Icons.Rounded.OfflinePin,
            enabled = !isOfflineArchive,
            onClick = {
                onDismiss()
                callbacks.onSaveOffline()
            },
            modifier = Modifier.testTag("more_menu_save_offline")
        )

        OrbitPopupMenuDivider()

        enabledExtensions.take(6).forEach { ext ->
            OrbitPopupMenuItem(
                text = ext.name,
                icon = Icons.Rounded.Extension,
                iconBitmap = ext.iconBitmap,
                active = !ext.badgeText.isNullOrBlank(),
                trailing = if (!ext.badgeText.isNullOrBlank() || !ext.optionsPageUrl.isNullOrBlank()) {
                    {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!ext.badgeText.isNullOrBlank()) {
                                OrbitBadgeChip(
                                    text = ext.badgeText,
                                    isSubtle = true
                                )
                            }
                            if (!ext.optionsPageUrl.isNullOrBlank()) {
                                IconButton(
                                    onClick = {
                                        onDismiss()
                                        callbacks.onOpenExtensionOptions(ext.id)
                                    },
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("more_menu_extension_options_${ext.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = stringResource(R.string.extensions_open_options),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    null
                },
                onClick = {
                    onDismiss()
                    callbacks.onOpenExtensionAction(ext.id)
                },
                modifier = Modifier.testTag("more_menu_extension_${ext.id}")
            )
        }

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_extensions),
            icon = Icons.Rounded.Extension,
            onClick = {
                onDismiss()
                callbacks.onOpenExtensions()
            },
            modifier = Modifier.testTag("more_menu_extensions")
        )

        OrbitPopupMenuItem(
            text = if (!activeSandboxName.isNullOrBlank()) {
                stringResource(R.string.more_menu_sandbox_active, activeSandboxName)
            } else {
                stringResource(R.string.more_menu_sandbox)
            },
            icon = Icons.Rounded.Layers,
            active = !activeSandboxName.isNullOrBlank(),
            enabled = !isOfflineArchive,
            onClick = {
                onDismiss()
                callbacks.onOpenSandboxPicker()
            },
            modifier = Modifier.testTag("more_menu_sandbox")
        )

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_site_data),
            icon = Icons.Rounded.Storage,
            enabled = !isOfflineArchive,
            onClick = {
                onDismiss()
                callbacks.onOpenSiteData()
            },
            modifier = Modifier.testTag("more_menu_site_data")
        )
    }
}
