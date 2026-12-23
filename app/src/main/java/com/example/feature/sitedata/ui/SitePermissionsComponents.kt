package com.example.feature.sitedata.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitGroupDivider
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.webengine.SitePermissionDecision
import com.example.core.webengine.SitePermissionType
import com.example.core.webengine.SitePermissionsSnapshot

private fun permissionIcon(type: SitePermissionType): ImageVector = when (type) {
    SitePermissionType.LOCATION -> Icons.Outlined.LocationOn
    SitePermissionType.CAMERA -> Icons.Outlined.Videocam
    SitePermissionType.MICROPHONE -> Icons.Outlined.Mic
    SitePermissionType.NOTIFICATIONS -> Icons.Outlined.Notifications
    SitePermissionType.PROTECTED_MEDIA -> Icons.Outlined.Lock
    SitePermissionType.AUTOPLAY -> Icons.Outlined.PlayCircleOutline
    SitePermissionType.PERSISTENT_STORAGE -> Icons.Outlined.Storage
}

@Composable
fun DefaultSitePermissionsCard(
    snapshot: SitePermissionsSnapshot,
    onSetDefault: (SitePermissionType, SitePermissionDecision) -> Unit,
    onResetAllSiteOverrides: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val customSiteCount = snapshot.siteOverrides.size

    OrbitSurfaceCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .testTag("default_site_permissions_header"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.site_permissions_defaults_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.site_permissions_defaults_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (customSiteCount > 0) {
                    OrbitBadgeChip(
                        text = stringResource(R.string.site_permissions_badge_custom, customSiteCount)
                    )
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                    OrbitGroupDivider(insetStart = false)
                    SitePermissionType.entries.forEachIndexed { idx, type ->
                        PermissionPolicyRow(
                            type = type,
                            selected = snapshot.effectiveDefault(type),
                            onSelect = { decision -> onSetDefault(type, decision) },
                            tagPrefix = "default_perm_${type.id}"
                        )
                        if (idx < SitePermissionType.entries.lastIndex) {
                            OrbitGroupDivider(insetStart = false)
                        }
                    }
                    if (customSiteCount > 0) {
                        OrbitSecondaryButton(
                            text = stringResource(R.string.site_permissions_action_reset),
                            icon = Icons.Outlined.RestartAlt,
                            isDestructive = true,
                            onClick = onResetAllSiteOverrides,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reset_all_site_permissions_button")
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SitePermissionsCard(
    origin: String,
    snapshot: SitePermissionsSnapshot,
    onSetSitePermission: (SitePermissionType, SitePermissionDecision?) -> Unit,
    onResetSitePermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val overrides = snapshot.overridesForOrigin(origin)
    var expanded by remember(origin) { mutableStateOf(true) }

    OrbitSurfaceCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.site_permissions_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.site_permissions_site_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OrbitBadgeChip(
                    text = if (overrides.isNotEmpty()) {
                        stringResource(R.string.site_permissions_badge_custom, overrides.size)
                    } else {
                        stringResource(R.string.site_permissions_badge_default)
                    }
                )
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                    OrbitGroupDivider(insetStart = false)
                    SitePermissionType.entries.forEachIndexed { idx, type ->
                        val effective = overrides[type] ?: snapshot.effectiveDefault(type)
                        val isCustom = overrides.containsKey(type)
                        PermissionPolicyRow(
                            type = type,
                            selected = effective,
                            badgeText = if (isCustom) "Custom" else null,
                            onSelect = { decision ->
                                val next = if (decision == snapshot.effectiveDefault(type)) null else decision
                                onSetSitePermission(type, next)
                            },
                            tagPrefix = "site_perm_${type.id}"
                        )
                        if (idx < SitePermissionType.entries.lastIndex) {
                            OrbitGroupDivider(insetStart = false)
                        }
                    }
                    if (overrides.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        OrbitSecondaryButton(
                            text = stringResource(R.string.site_permissions_action_reset),
                            icon = Icons.Outlined.RestartAlt,
                            isDestructive = true,
                            onClick = onResetSitePermissions,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("site_reset_permissions_button")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionPolicyRow(
    type: SitePermissionType,
    selected: SitePermissionDecision,
    onSelect: (SitePermissionDecision) -> Unit,
    tagPrefix: String,
    badgeText: String? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = permissionIcon(type),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = type.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = type.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (badgeText != null) {
                OrbitBadgeChip(text = badgeText)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SitePermissionDecision.entries.forEach { decision ->
                OrbitSegmentPill(
                    label = decision.label,
                    selected = selected == decision,
                    onClick = { onSelect(decision) },
                    modifier = Modifier.testTag("${tagPrefix}_${decision.id}")
                )
            }
        }
    }
}
