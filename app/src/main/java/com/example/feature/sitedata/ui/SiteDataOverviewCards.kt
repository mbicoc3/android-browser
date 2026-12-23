package com.example.feature.sitedata.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cached
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.FormatUtils
import com.example.core.ui.components.OrbitCheckboxRow
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitGroupDivider
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitRadii
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.sitedata.model.GlobalClearSelection
import com.example.feature.sitedata.model.GlobalStorageMetrics
import com.example.feature.sitedata.model.SiteDataCategory
import com.example.feature.sitedata.model.SiteStorageSummary

@Composable
fun StorageTelemetryCard(
    metrics: GlobalStorageMetrics,
    isSyncing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    OrbitSurfaceCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.medium)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.ten)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(OrbitShapeTokens.Row)
                            .background(OrbitTheme.palette.tile),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SdStorage,
                            contentDescription = null,
                            tint = OrbitTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(OrbitSizes.IconStandard)
                        )
                    }
                    Column {
                        Text(
                            text = "Storage Footprint",
                            style = OrbitTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = OrbitTheme.colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${metrics.trackedSitesCount} sites · ${metrics.sitesWithCookiesCount} with cookies · ${metrics.openTabsCount} active",
                            style = OrbitTheme.typography.bodySmall,
                            color = OrbitTheme.colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isSyncing,
                    modifier = Modifier.testTag("site_data_refresh_button")
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(OrbitSizes.IconStandard),
                            strokeWidth = OrbitBorders.ProgressStroke
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh storage metrics",
                            tint = OrbitTheme.colors.onSurfaceVariant
                        )
                    }
                }
            }

            OrbitSheetPanel {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = OrbitSpacing.ten),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryStatColumn(
                        label = "Total Engine",
                        value = FormatUtils.formatByteSize(metrics.totalWebViewDirBytes),
                        modifier = Modifier.weight(1f)
                    )
                    VerticalDivider(
                        modifier = Modifier.height(30.dp),
                        thickness = OrbitBorders.Divider,
                        color = OrbitTheme.palette.hairline
                    )
                    TelemetryStatColumn(
                        label = "HTTP Cache",
                        value = FormatUtils.formatByteSize(metrics.httpCacheBytes),
                        modifier = Modifier.weight(1f)
                    )
                    VerticalDivider(
                        modifier = Modifier.height(30.dp),
                        thickness = OrbitBorders.Divider,
                        color = OrbitTheme.palette.hairline
                    )
                    TelemetryStatColumn(
                        label = "Site Data",
                        value = FormatUtils.formatByteSize(metrics.webStorageOriginsBytes),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryStatColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = OrbitSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = OrbitTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = OrbitTheme.colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = OrbitTheme.typography.labelSmall,
            color = OrbitTheme.colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun GlobalCategoryCleanupCard(
    selection: GlobalClearSelection,
    isClearing: Boolean,
    onToggleCategory: (SiteDataCategory) -> Unit,
    onClearSingleCategory: (SiteDataCategory) -> Unit,
    onRequestClearSelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    OrbitSurfaceCard(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Selective Global Cleanup",
                style = OrbitTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = OrbitTheme.colors.onSurface,
                modifier = Modifier.padding(
                    start = OrbitSpacing.md,
                    end = OrbitSpacing.md,
                    top = OrbitSpacing.md,
                    bottom = OrbitSpacing.xs
                )
            )

            SiteDataCategory.entries.forEachIndexed { idx, category ->
                val checked = when (category) {
                    SiteDataCategory.COOKIES -> selection.clearCookies
                    SiteDataCategory.LOCAL_STORAGE -> selection.clearLocalStorage
                    SiteDataCategory.SESSION_STORAGE -> selection.clearSessionStorage
                    SiteDataCategory.INDEXED_DB -> selection.clearIndexedDb
                    SiteDataCategory.CACHE -> selection.clearCache
                }
                OrbitCheckboxRow(
                    title = category.title,
                    checked = checked,
                    onCheckedChange = { onToggleCategory(category) },
                    leadingIcon = categoryIcon(category),
                    enabled = !isClearing,
                    checkboxTestTag = "global_chk_${category.name.lowercase()}",
                    modifier = Modifier.padding(horizontal = OrbitSpacing.xs),
                    trailing = {
                        OrbitGhostButton(
                            text = "Clear",
                            onClick = { onClearSingleCategory(category) },
                            enabled = !isClearing,
                            isDestructive = true,
                            modifier = Modifier.testTag("global_clear_one_${category.name.lowercase()}")
                        )
                    }
                )
                if (idx < SiteDataCategory.entries.lastIndex) {
                    OrbitGroupDivider(insetStart = false)
                }
            }

            OrbitSecondaryButton(
                text = "Clear Selected (${selection.selectedCount})",
                onClick = onRequestClearSelected,
                enabled = !isClearing && selection.selectedCount > 0,
                isDestructive = true,
                icon = Icons.Outlined.CleaningServices,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md)
                    .testTag("global_clear_selected_button")
            )
        }
    }
}

@Composable
fun SiteSummaryRowCard(
    site: SiteStorageSummary,
    onInspectClick: () -> Unit,
    onQuickClearAll: () -> Unit,
    modifier: Modifier = Modifier,
    isFirst: Boolean = true,
    isLast: Boolean = true
) {
    val palette = OrbitTheme.palette
    val cardShape = RoundedCornerShape(
        topStart = if (isFirst) OrbitRadii.Card else 0.dp,
        topEnd = if (isFirst) OrbitRadii.Card else 0.dp,
        bottomStart = if (isLast) OrbitRadii.Card else 0.dp,
        bottomEnd = if (isLast) OrbitRadii.Card else 0.dp
    )
    val summaryParts = buildList {
        if (site.cookieCount > 0) add("${site.cookieCount} cookie${if (site.cookieCount > 1) "s" else ""}")
        if (site.localStorageCount > 0) add("${site.localStorageCount} local")
        if (site.sessionStorageCount > 0) add("${site.sessionStorageCount} session")
        if (site.indexedDbCount > 0) add("${site.indexedDbCount} DB")
        if (site.cacheStorageCount > 0 || site.serviceWorkerCount > 0) {
            add("${site.cacheStorageCount} cache")
        }
    }
    val dateLabel = if (site.lastVisitedAt > 0L) FormatUtils.formatDateBucket(site.lastVisitedAt) else ""
    val subtitleLine = when {
        summaryParts.isNotEmpty() -> summaryParts.joinToString(" · ")
        dateLabel.isNotBlank() -> "No stored data · $dateLabel"
        else -> site.origin
    }

    Surface(
        onClick = onInspectClick,
        shape = cardShape,
        color = palette.panel,
        border = if (isFirst && isLast) BorderStroke(OrbitBorders.Hairline, palette.hairline) else null,
        modifier = modifier
            .fillMaxWidth()
            .testTag("site_card_${site.host}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = OrbitSpacing.md, end = OrbitSpacing.xs, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(OrbitShapeTokens.Row)
                        .background(palette.tile),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = site.host.removePrefix("www.").take(2).uppercase(),
                        style = OrbitTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = OrbitTheme.colors.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(OrbitSpacing.medium))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = site.host,
                            style = OrbitTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = OrbitTheme.colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (site.estimatedTotalBytes > 0L) {
                            Text(
                                text = FormatUtils.formatByteSize(site.estimatedTotalBytes),
                                style = OrbitTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = OrbitTheme.colors.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (site.openTabsCount > 0) {
                            Text(
                                text = "${site.openTabsCount} open ·",
                                style = OrbitTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = subtitleLine,
                            style = OrbitTheme.typography.bodySmall,
                            color = OrbitTheme.colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                IconButton(
                    onClick = onQuickClearAll,
                    modifier = Modifier.testTag("quick_clear_site_${site.host}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Clear all data for ${site.host}",
                        tint = OrbitTheme.colors.error,
                        modifier = Modifier.size(OrbitSizes.IconStandard)
                    )
                }
            }
            if (!isLast) {
                OrbitGroupDivider(insetStart = true)
            }
        }
    }
}

fun categoryIcon(category: SiteDataCategory): ImageVector = when (category) {
    SiteDataCategory.COOKIES -> Icons.Outlined.Cookie
    SiteDataCategory.LOCAL_STORAGE -> Icons.Outlined.Storage
    SiteDataCategory.SESSION_STORAGE -> Icons.Outlined.Timer
    SiteDataCategory.INDEXED_DB -> Icons.Outlined.Memory
    SiteDataCategory.CACHE -> Icons.Outlined.Cached
}
