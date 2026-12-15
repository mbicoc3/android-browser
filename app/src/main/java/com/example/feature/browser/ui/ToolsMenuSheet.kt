package com.example.feature.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.core.datastore.SiteUnblockMode
import com.example.core.registry.BrowserFeatureModule
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitCompactSwitchTile
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSheetBentoTile
import com.example.core.ui.components.OrbitSheetHairlineDivider
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSheetStatusPill
import com.example.feature.extensions.model.InstalledExtensionUi

@Composable
fun ToolsMenuSheet(
    isDesktopMode: Boolean,
    isPageActive: Boolean,
    blockTrackers: Boolean,
    cosmeticFilteringEnabled: Boolean,
    blockedTrackersCount: Int,
    onToggleBlockTrackers: (Boolean) -> Unit,
    onToggleCosmeticFiltering: (Boolean) -> Unit,
    onReloadActivePage: () -> Unit,
    onDismiss: () -> Unit,
    onModuleClick: (BrowserFeatureModule) -> Unit,
    siteUnblockMode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI,
    onToggleSiteUnblock: (Boolean) -> Unit = {},
    activePopupExtensions: List<InstalledExtensionUi> = emptyList(),
    onOpenExtensionPopup: (String) -> Unit = {},
    hasMinimizedMiniBrowser: Boolean = false,
    onOpenMiniBrowser: (() -> Unit)? = null
) {
    val modules = remember { BrowserToolRegistry.getQuickSheetTools() }
    val extensionsModule = remember(modules) {
        modules.firstOrNull { it.id == "extensions" }
    }
    val miniModule = remember(modules) {
        modules.firstOrNull { it.id == BrowserToolRegistry.ACTION_OPEN_MINI_BROWSER }
    }
    var showGesturesGuide by remember { mutableStateOf(false) }

    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = true,
        verticalSpacing = 8.dp
    ) {
        OrbitSheetHeader(
            title = "Orbit",
            subtitle = "v${BuildConfig.VERSION_NAME}",
            icon = Icons.Outlined.Tune,
            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
            trailing = {
                if (isPageActive && blockTrackers) {
                    OrbitSheetStatusPill(
                        text = "$blockedTrackersCount blocked",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (onOpenMiniBrowser != null || miniModule != null) {
                    OrbitActionPill(
                        label = stringResource(
                            if (hasMinimizedMiniBrowser) R.string.mini_browser_resume_pill
                            else R.string.mini_browser_quick_pill
                        ),
                        leadingIcon = Icons.Outlined.PictureInPictureAlt,
                        selected = hasMinimizedMiniBrowser,
                        onClick = {
                            onDismiss()
                            if (onOpenMiniBrowser != null) {
                                onOpenMiniBrowser()
                            } else if (miniModule != null) {
                                onModuleClick(miniModule)
                            }
                        },
                        modifier = Modifier.testTag("menu_quick_mini_browser_button")
                    )
                }
                if (isPageActive) {
                    OrbitActionPill(
                        label = stringResource(R.string.menu_reload_page),
                        leadingIcon = Icons.Outlined.Refresh,
                        onClick = {
                            onDismiss()
                            onReloadActivePage()
                        },
                        modifier = Modifier.testTag("menu_protection_reload_button")
                    )
                }
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OrbitCompactSwitchTile(
                label = "Ad Block",
                icon = Icons.Outlined.Shield,
                checked = blockTrackers,
                enabled = true,
                testTag = "menu_toggle_track_ad_blocker",
                onCheckedChange = onToggleBlockTrackers,
                modifier = Modifier.weight(1f)
            )
            OrbitCompactSwitchTile(
                label = "Cosmetic",
                icon = Icons.Outlined.AutoFixHigh,
                checked = cosmeticFilteringEnabled,
                enabled = blockTrackers,
                testTag = "menu_toggle_cosmetic_filtering",
                onCheckedChange = onToggleCosmeticFiltering,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitCompactSwitchTile(
                label = if (siteUnblockMode.isEnabled) {
                    stringResource(R.string.menu_site_unblock_active, siteUnblockMode.shortLabel)
                } else {
                    stringResource(R.string.menu_site_unblock_label)
                },
                icon = Icons.Outlined.Public,
                checked = siteUnblockMode.isEnabled,
                enabled = true,
                testTag = "menu_toggle_site_unblock",
                onCheckedChange = onToggleSiteUnblock,
                modifier = Modifier.weight(1.48f)
            )
            extensionsModule?.let { extMod ->
                OrbitSheetPanel(
                    onClick = {
                        onDismiss()
                        onModuleClick(extMod)
                    },
                    modifier = Modifier
                        .weight(0.92f)
                        .testTag("menu_quick_extensions_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.extensions_title),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (activePopupExtensions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                activePopupExtensions.forEach { ext ->
                    OrbitActionPill(
                        label = ext.toolbarPillLabel(),
                        leadingIcon = Icons.Outlined.Extension,
                        leadingBitmap = ext.iconBitmap,
                        onClick = {
                            onDismiss()
                            onOpenExtensionPopup(ext.id)
                        },
                        modifier = Modifier.testTag("sheet_extension_popup_${ext.id}")
                    )
                }
            }
        }

        OrbitSheetPanel(
            modifier = Modifier.testTag("tools_sheet_unified_grid")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                modules.chunked(4).forEach { rowModules ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowModules.forEach { module ->
                            val isHighlighted =
                                (module.id == BrowserToolRegistry.ACTION_TOGGLE_DESKTOP && isDesktopMode) ||
                                    (module.id == "shield" && blockTrackers) ||
                                    (module.id == BrowserToolRegistry.ACTION_OPEN_MINI_BROWSER && hasMinimizedMiniBrowser)
                            val enabled = !module.isInPageAction ||
                                module.id == BrowserToolRegistry.ACTION_TOGGLE_INCOGNITO ||
                                module.id == BrowserToolRegistry.ACTION_OPEN_MINI_BROWSER ||
                                isPageActive

                            OrbitSheetBentoTile(
                                label = module.title,
                                icon = module.icon,
                                enabled = enabled,
                                selected = isHighlighted,
                                accentColor = MaterialTheme.colorScheme.onSurface,
                                onClick = {
                                    if (enabled) {
                                        onDismiss()
                                        onModuleClick(module)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("sheet_tool_${module.id}")
                            )
                        }
                        repeat(4 - rowModules.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        GesturesQuickAccordion(
            expanded = showGesturesGuide,
            onToggle = { showGesturesGuide = !showGesturesGuide }
        )
    }
}

@Composable
private fun GesturesQuickAccordion(
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val gestures = remember {
        listOf(
            "Swipe Tab icon L / R" to "Switch tab",
            "Swipe up bottom bar" to "Open Orbit menu",
            "Hold/swipe + on page" to "Go Home",
            "Swipe URL bar L / R" to "Switch tab",
            "Swipe down URL bar" to "Tab switcher",
            "Swipe tab L / R" to "Close tab",
            "Long-press Tabs" to "Private tab",
            "Pull down page" to "Reload",
            "Swipe Start grid" to "4 shortcut pages"
        )
    }

    OrbitSheetPanel(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("menu_gestures_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.TouchApp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = stringResource(R.string.menu_gestures_title),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .testTag("menu_gestures_guide_card"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OrbitSheetHairlineDivider(insetStart = false)
                gestures.forEachIndexed { idx, (gesture, action) ->
                    if (idx > 0) {
                        OrbitSheetHairlineDivider(insetStart = false)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = gesture,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = action,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
