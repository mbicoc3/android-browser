package com.example.feature.browser.ui

import android.content.ComponentName
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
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
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.extensions.model.InstalledExtensionUi

data class BrowserPageMenuCallbacks(
    val onToggleBookmark: () -> Unit,
    val onCollectImage: () -> Unit = {},
    val onScrapeImages: () -> Unit = {},
    val onDetectMedia: (() -> Unit)? = null,
    val onShare: () -> Unit,
    val onQuickShare: () -> Unit,
    val onToggleDesktopMode: () -> Unit,
    val onAddToSpeedDial: () -> Unit,
    val onFindInPage: () -> Unit,
    val onSaveOffline: () -> Unit,
    val onOpenSiteData: () -> Unit,
    val onOpenSandboxPicker: () -> Unit = {},
    val onOpenMiniBrowser: () -> Unit = {},
    val onOpenExtensions: () -> Unit = {},
    val onOpenExtensionAction: (String) -> Unit = {},
    val onOpenExtensionOptions: (String) -> Unit = {},
    val onTriggerSystemAutofill: () -> Unit = {},
    val onHardReload: () -> Unit = {},
    val onDuplicateTab: () -> Unit = {},
    val onRestoreClosedTab: () -> Unit = {},
    val onOpenReaderMode: (() -> Unit)? = null,
    val onOpenQrCode: (() -> Unit)? = null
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
    miniResumeHost: String? = null,
    lastShareComponent: String,
    lastShareAppLabel: String,
    callbacks: BrowserPageMenuCallbacks,
    enabledExtensions: List<InstalledExtensionUi> = emptyList(),
    showSystemAutofillAction: Boolean = false,
    recentlyClosedCount: Int = 0
) {
    val context = LocalContext.current
    val isOfflineArchive = UrlUtils.isOfflineArchiveUrl(currentUrl)
    val quickTargetComponent = remember(context, lastShareComponent, expanded) {
        val comp = ComponentName.unflattenFromString(lastShareComponent)
        if (comp != null && OrbitShareHelper.isComponentAvailable(context, comp)) comp else null
    }
    val hasQuickTarget = quickTargetComponent != null
    val resolvedQuickAppLabel = remember(context, quickTargetComponent, lastShareAppLabel) {
        when {
            quickTargetComponent == null -> ""
            lastShareAppLabel.isNotBlank() -> lastShareAppLabel
            else -> OrbitShareHelper.resolveComponentAppLabel(context, quickTargetComponent)
        }
    }
    val quickAppIcon = remember(context, lastShareComponent, hasQuickTarget, expanded) {
        if (!hasQuickTarget) null
        else OrbitShareHelper.resolveComponentIcon(context, lastShareComponent)
            ?.let { drawable -> runCatching { drawable.toBitmap(96, 96).asImageBitmap() }.getOrNull() }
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
            icon = if (isBookmarked) Icons.Outlined.BookmarkAdded else Icons.Outlined.BookmarkBorder,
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
                icon = Icons.Outlined.CollectionsBookmark,
                onClick = {
                    onDismiss()
                    callbacks.onCollectImage()
                },
                modifier = Modifier.testTag("more_menu_collect_image")
            )
        } else if (!isOfflineArchive) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.collections_scrape_page),
                icon = Icons.Outlined.AutoAwesome,
                onClick = {
                    onDismiss()
                    callbacks.onScrapeImages()
                },
                modifier = Modifier.testTag("more_menu_scrape_images")
            )
        }

        if (callbacks.onDetectMedia != null && !isOfflineArchive) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.more_menu_detect_media),
                icon = Icons.Outlined.DownloadForOffline,
                onClick = {
                    onDismiss()
                    callbacks.onDetectMedia.invoke()
                },
                modifier = Modifier.testTag("more_menu_detect_media")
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
                    modifier = Modifier.size(22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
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

            VerticalDivider(
                modifier = Modifier.height(22.dp),
                thickness = OrbitBorders.Divider,
                color = OrbitTheme.palette.innerDivider
            )

            val quickShareDesc = if (hasQuickTarget && resolvedQuickAppLabel.isNotBlank()) {
                stringResource(R.string.more_menu_quick_share_app, resolvedQuickAppLabel)
            } else {
                stringResource(R.string.more_menu_quick_share)
            }
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(48.dp)
                    .clip(OrbitShapeTokens.Compact)
                    .clickable {
                        onDismiss()
                        callbacks.onQuickShare()
                    }
                    .testTag("more_menu_quick_share_button"),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.size(32.dp),
                    shape = OrbitShapeTokens.Compact,
                    color = if (hasQuickTarget) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(OrbitBorders.Hairline, OrbitTheme.palette.hairline)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (quickAppIcon != null) {
                            Image(
                                bitmap = quickAppIcon,
                                contentDescription = quickShareDesc,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(OrbitShapeTokens.Tiny)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Bolt,
                                contentDescription = quickShareDesc,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        OrbitPopupMenuDivider()

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_desktop_agent),
            icon = Icons.Outlined.DesktopWindows,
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
            icon = Icons.Outlined.PushPin,
            enabled = !isOfflineArchive,
            onClick = {
                onDismiss()
                callbacks.onAddToSpeedDial()
            },
            modifier = Modifier.testTag("more_menu_speed_dial")
        )

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_find_page),
            icon = Icons.Outlined.FindInPage,
            onClick = {
                onDismiss()
                callbacks.onFindInPage()
            },
            modifier = Modifier.testTag("more_menu_find_in_page")
        )

        if (callbacks.onOpenReaderMode != null && !isOfflineArchive) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.more_menu_reader_mode),
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                onClick = {
                    onDismiss()
                    callbacks.onOpenReaderMode.invoke()
                },
                modifier = Modifier.testTag("more_menu_reader_mode")
            )
        }

        if (callbacks.onOpenQrCode != null) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.more_menu_qr_code),
                icon = Icons.Outlined.QrCode2,
                onClick = {
                    onDismiss()
                    callbacks.onOpenQrCode.invoke()
                },
                modifier = Modifier.testTag("more_menu_qr_code")
            )
        }

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_save_offline),
            icon = Icons.Outlined.OfflinePin,
            enabled = !isOfflineArchive,
            onClick = {
                onDismiss()
                callbacks.onSaveOffline()
            },
            modifier = Modifier.testTag("more_menu_save_offline")
        )

        if (!isOfflineArchive) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.more_menu_hard_reload),
                icon = Icons.Outlined.Sync,
                onClick = {
                    onDismiss()
                    callbacks.onHardReload()
                },
                modifier = Modifier.testTag("more_menu_hard_reload")
            )
        }

        OrbitPopupMenuItem(
            text = stringResource(R.string.more_menu_duplicate_tab),
            icon = Icons.Outlined.ContentCopy,
            onClick = {
                onDismiss()
                callbacks.onDuplicateTab()
            },
            modifier = Modifier.testTag("more_menu_duplicate_tab")
        )

        if (recentlyClosedCount > 0) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.more_menu_restore_closed_tab),
                icon = Icons.Outlined.Restore,
                trailing = if (recentlyClosedCount > 1) {
                    {
                        OrbitBadgeChip(
                            text = recentlyClosedCount.toString(),
                            isSubtle = true
                        )
                    }
                } else {
                    null
                },
                onClick = {
                    onDismiss()
                    callbacks.onRestoreClosedTab()
                },
                modifier = Modifier.testTag("more_menu_restore_closed_tab")
            )
        }

        if (!isOfflineArchive && showSystemAutofillAction) {
            OrbitPopupMenuItem(
                text = stringResource(R.string.more_menu_system_autofill),
                icon = Icons.Outlined.Key,
                onClick = {
                    onDismiss()
                    callbacks.onTriggerSystemAutofill()
                },
                modifier = Modifier.testTag("more_menu_system_autofill")
            )
        }

        OrbitPopupMenuDivider()

        enabledExtensions.take(6).forEach { ext ->
            OrbitPopupMenuItem(
                text = ext.name,
                icon = Icons.Outlined.Extension,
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
                                    modifier = Modifier.testTag("more_menu_extension_options_${ext.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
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
            icon = Icons.Outlined.Extension,
            onClick = {
                onDismiss()
                callbacks.onOpenExtensions()
            },
            modifier = Modifier.testTag("more_menu_extensions")
        )

        OrbitPopupMenuItem(
            text = if (!miniResumeHost.isNullOrBlank()) {
                stringResource(R.string.more_menu_resume_mini, miniResumeHost)
            } else {
                stringResource(R.string.more_menu_mini_browser)
            },
            icon = Icons.Outlined.PictureInPictureAlt,
            active = !miniResumeHost.isNullOrBlank(),
            onClick = {
                onDismiss()
                callbacks.onOpenMiniBrowser()
            },
            modifier = Modifier.testTag("more_menu_mini_browser")
        )

        OrbitPopupMenuItem(
            text = if (!activeSandboxName.isNullOrBlank()) {
                stringResource(R.string.more_menu_sandbox_active, activeSandboxName)
            } else {
                stringResource(R.string.more_menu_sandbox)
            },
            icon = Icons.Outlined.Layers,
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
            icon = Icons.Outlined.Storage,
            enabled = !isOfflineArchive,
            onClick = {
                onDismiss()
                callbacks.onOpenSiteData()
            },
            modifier = Modifier.testTag("more_menu_site_data")
        )
    }
}
