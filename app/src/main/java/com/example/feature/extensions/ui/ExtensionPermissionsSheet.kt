package com.example.feature.extensions.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitGroupDivider
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetKicker
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSheetSwitchRow
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.extensions.engine.ExtensionPermissionCatalog
import com.example.feature.extensions.model.InstalledExtensionUi

/**
 * Firefox-parity per-extension permissions & add-on details sheet.
 * Allows inspecting required permissions/origins/data collection and toggling optional
 * WebExtension permissions live through GeckoView's [WebExtensionController].
 */
@Composable
fun ExtensionPermissionsSheet(
    extension: InstalledExtensionUi,
    onToggleOptionalPermission: (permission: String, grant: Boolean) -> Unit,
    onToggleOptionalOrigin: (origin: String, grant: Boolean) -> Unit,
    onToggleOptionalDataCollection: (permission: String, grant: Boolean) -> Unit,
    onCheckForUpdates: () -> Unit,
    onOpenStoreListing: ((String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val optionalApiList = extension.optionalPermissions.filterNot { it in extension.requiredPermissions }
    val optionalOriginList = extension.optionalOrigins.filterNot { it in extension.requiredOrigins }
    val optionalDataList = extension.optionalDataCollectionPermissions
        .filterNot { it in extension.requiredDataCollectionPermissions }

    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = true,
        modifier = Modifier.testTag("extension_permissions_sheet")
    ) {
        OrbitSheetHeader(
            title = stringResource(R.string.extensions_permissions_sheet_title),
            subtitle = if (extension.version.isNotBlank()) {
                "${extension.name} · v${extension.version}"
            } else {
                extension.name
            },
            icon = Icons.Outlined.Security
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            // Trust / compatibility badges
            if (extension.isRecommended || extension.isVerifiedSigned || extension.isBlocklisted || !extension.allowsPrivateBrowsingToggle) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (extension.isBlocklisted) {
                        OrbitBadgeChip(text = stringResource(R.string.extensions_badge_blocked), isSubtle = false)
                    } else if (extension.isRecommended) {
                        OrbitBadgeChip(text = stringResource(R.string.extensions_badge_recommended), isSubtle = true)
                    } else if (extension.isVerifiedSigned) {
                        OrbitBadgeChip(text = stringResource(R.string.extensions_badge_verified), isSubtle = true)
                    }
                    if (!extension.allowsPrivateBrowsingToggle) {
                        OrbitBadgeChip(text = stringResource(R.string.extensions_badge_no_private), isSubtle = true)
                    }
                }
            }

            if (!extension.allowsPrivateBrowsingToggle) {
                OrbitSheetPanel {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.extensions_private_not_allowed_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Optional toggleable permissions
            if (optionalApiList.isNotEmpty() || optionalOriginList.isNotEmpty() || optionalDataList.isNotEmpty()) {
                OrbitSheetKicker(text = stringResource(R.string.extensions_optional_permissions_title))
                OrbitSheetPanel {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        optionalApiList.forEachIndexed { idx, perm ->
                            val isGranted = perm in extension.grantedOptionalPermissions
                            OrbitSheetSwitchRow(
                                icon = Icons.Outlined.VerifiedUser,
                                title = ExtensionPermissionCatalog.describePermission(perm),
                                subtitle = perm,
                                checked = isGranted,
                                onCheckedChange = { grant -> onToggleOptionalPermission(perm, grant) },
                                testTag = "extension_opt_perm_$perm",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                            if (idx < optionalApiList.lastIndex || optionalOriginList.isNotEmpty() || optionalDataList.isNotEmpty()) {
                                OrbitGroupDivider(insetStart = false)
                            }
                        }
                        optionalOriginList.forEachIndexed { idx, origin ->
                            val isGranted = origin in extension.grantedOptionalOrigins
                            OrbitSheetSwitchRow(
                                icon = Icons.Outlined.Language,
                                title = ExtensionPermissionCatalog.describeOrigin(origin),
                                subtitle = origin,
                                checked = isGranted,
                                onCheckedChange = { grant -> onToggleOptionalOrigin(origin, grant) },
                                testTag = "extension_opt_origin_$origin",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                            if (idx < optionalOriginList.lastIndex || optionalDataList.isNotEmpty()) {
                                OrbitGroupDivider(insetStart = false)
                            }
                        }
                        optionalDataList.forEachIndexed { idx, dataPerm ->
                            val isGranted = dataPerm in extension.grantedOptionalDataCollectionPermissions
                            OrbitSheetSwitchRow(
                                icon = Icons.Outlined.Analytics,
                                title = ExtensionPermissionCatalog.describeDataCollection(dataPerm),
                                subtitle = dataPerm,
                                checked = isGranted,
                                onCheckedChange = { grant -> onToggleOptionalDataCollection(dataPerm, grant) },
                                testTag = "extension_opt_data_$dataPerm",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                            if (idx < optionalDataList.lastIndex) {
                                OrbitGroupDivider(insetStart = false)
                            }
                        }
                    }
                }
            }

            // Required permissions
            if (extension.requiredPermissions.isNotEmpty()) {
                OrbitSheetKicker(text = stringResource(R.string.extensions_required_permissions_title))
                OrbitSheetPanel {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        extension.requiredPermissions.forEach { perm ->
                            ReadOnlyPermissionRow(
                                icon = Icons.Outlined.VerifiedUser,
                                description = ExtensionPermissionCatalog.describePermission(perm),
                                rawKey = perm
                            )
                        }
                    }
                }
            }

            if (extension.requiredOrigins.isNotEmpty()) {
                OrbitSheetKicker(text = stringResource(R.string.extensions_prompt_origins))
                OrbitSheetPanel {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        extension.requiredOrigins.forEach { origin ->
                            ReadOnlyPermissionRow(
                                icon = Icons.Outlined.Language,
                                description = ExtensionPermissionCatalog.describeOrigin(origin),
                                rawKey = origin
                            )
                        }
                    }
                }
            }

            if (extension.requiredDataCollectionPermissions.isNotEmpty()) {
                OrbitSheetKicker(text = stringResource(R.string.extensions_prompt_data_collection))
                OrbitSheetPanel {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        extension.requiredDataCollectionPermissions.forEach { dataPerm ->
                            ReadOnlyPermissionRow(
                                icon = Icons.Outlined.Analytics,
                                description = ExtensionPermissionCatalog.describeDataCollection(dataPerm),
                                rawKey = dataPerm
                            )
                        }
                    }
                }
            }

            if (!extension.hasAnyPermissions) {
                OrbitSheetPanel {
                    Text(
                        text = stringResource(R.string.extensions_prompt_no_special_perms),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = OrbitSpacing.xs, bottom = OrbitSpacing.md),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                OrbitSecondaryButton(
                    text = stringResource(R.string.extensions_check_updates),
                    icon = Icons.Outlined.SystemUpdate,
                    onClick = onCheckForUpdates,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                        .testTag("extension_check_updates_button")
                )
                val listingUrl = extension.amoListingUrl
                if (!listingUrl.isNullOrBlank() && onOpenStoreListing != null) {
                    OrbitSecondaryButton(
                        text = stringResource(R.string.extensions_store_page),
                        icon = Icons.AutoMirrored.Outlined.OpenInNew,
                        onClick = { onOpenStoreListing(listingUrl) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                            .testTag("extension_store_page_button")
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadOnlyPermissionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    rawKey: String
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(15.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = rawKey,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
