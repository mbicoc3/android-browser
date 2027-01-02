package com.example.feature.sitedata.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.ui.components.OrbitGroupDivider
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitMonoStyle
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.sitedata.model.SiteDataCategory
import com.example.feature.sitedata.model.SiteDetailedInspection

@Composable
fun SiteDetailContent(
    origin: String,
    inspection: SiteDetailedInspection?,
    isInspecting: Boolean,
    isClearing: Boolean,
    onBackToList: () -> Unit,
    onRefreshProbe: () -> Unit,
    onClearCategory: (SiteDataCategory, String?) -> Unit,
    onRequestClearAllSite: () -> Unit,
    sitePermissionsSlot: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    enableBackHandler: Boolean = true
) {
    BackHandler(enabled = enableBackHandler, onBack = onBackToList)

    if (isInspecting && inspection == null) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator()
                Text(
                    text = "Probing $origin storage…",
                    style = OrbitTheme.typography.bodyMedium,
                    color = OrbitTheme.colors.onSurfaceVariant
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(OrbitSpacing.md),
        verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
    ) {
        if (isInspecting || isClearing) {
            item(key = "progress") {
                LinearProgressIndicator(
                    color = OrbitTheme.colors.primary,
                    trackColor = OrbitTheme.palette.tile,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }
        }

        item(key = "site_header") {
            val usageLabel = FormatUtils.formatByteSize(inspection?.effectiveUsageBytes ?: 0L)
            val tabCount = inspection?.openTabsCount ?: 0
            val tabsLabel = when (tabCount) {
                0 -> "No open tabs"
                1 -> "1 active tab"
                else -> "$tabCount active tabs"
            }

            OrbitSurfaceCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(OrbitSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.medium)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(OrbitShapeTokens.Row)
                                .background(OrbitTheme.palette.tile),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (inspection?.isHttps == true) Icons.Outlined.Lock else Icons.Outlined.Public,
                                contentDescription = null,
                                tint = OrbitTheme.colors.onSurfaceVariant,
                                modifier = Modifier.size(OrbitSizes.IconStandard)
                            )
                        }
                        Spacer(modifier = Modifier.width(OrbitSpacing.medium))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = inspection?.host ?: origin,
                                style = OrbitTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = OrbitTheme.colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$usageLabel · $tabsLabel",
                                style = OrbitTheme.typography.bodySmall,
                                color = OrbitTheme.colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = onRefreshProbe,
                            enabled = !isInspecting && !isClearing,
                            modifier = Modifier.testTag("site_detail_refresh")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Re-inspect site",
                                tint = OrbitTheme.colors.onSurfaceVariant
                            )
                        }
                    }

                    OrbitSecondaryButton(
                        text = stringResource(R.string.site_data_clear_all_site),
                        onClick = onRequestClearAllSite,
                        enabled = !isClearing,
                        isDestructive = true,
                        icon = Icons.Outlined.DeleteOutline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("site_detail_clear_all_button")
                    )
                }
            }
        }

        if (sitePermissionsSlot != null) {
            item(key = "site_permissions") {
                sitePermissionsSlot()
            }
        }

        item(key = "storage_header") {
            OrbitSectionHeader(title = "Stored Data")
        }

        if (inspection != null) {
            item(key = "grouped_storage_buckets") {
                OrbitSurfaceCard {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SiteCategoryRow(
                            category = SiteDataCategory.COOKIES,
                            summary = "${inspection.cookies.size} cookie${if (inspection.cookies.size == 1) "" else "s"}",
                            emptyMessage = "None",
                            isClearing = isClearing,
                            hasItems = inspection.cookies.isNotEmpty(),
                            onClearAllCategory = { onClearCategory(SiteDataCategory.COOKIES, null) }
                        ) {
                            inspection.cookies.forEachIndexed { idx, cookie ->
                                GranularEntryRow(
                                    title = cookie.name,
                                    subtitle = buildString {
                                        append("Domain: ${cookie.domain} · Path: ${cookie.path}")
                                        if (cookie.isHttpOnly) append(" · HttpOnly")
                                        if (cookie.isSecure) append(" · Secure")
                                        if (!cookie.sameSite.isNullOrBlank()) append(" · SameSite=${cookie.sameSite}")
                                        if (cookie.valuePreview.isNotBlank()) append("\n${cookie.valuePreview}")
                                    },
                                    onDeleteItem = { onClearCategory(SiteDataCategory.COOKIES, cookie.name) },
                                    enabled = !isClearing,
                                    testTag = "del_cookie_${cookie.name}"
                                )
                                if (idx < inspection.cookies.lastIndex) {
                                    HorizontalDivider(color = OrbitTheme.palette.hairline)
                                }
                            }
                        }

                        OrbitGroupDivider(insetStart = false)

                        SiteCategoryRow(
                            category = SiteDataCategory.LOCAL_STORAGE,
                            summary = "${inspection.localStorageEntries.size} keys · ${FormatUtils.formatByteSize(inspection.localStorageTotalBytes)}",
                            emptyMessage = "Empty",
                            isClearing = isClearing,
                            hasItems = inspection.localStorageEntries.isNotEmpty(),
                            onClearAllCategory = { onClearCategory(SiteDataCategory.LOCAL_STORAGE, null) }
                        ) {
                            inspection.localStorageEntries.forEachIndexed { idx, item ->
                                GranularEntryRow(
                                    title = item.key,
                                    subtitle = "${FormatUtils.formatByteSize(item.sizeBytes)} · ${item.valuePreview}",
                                    onDeleteItem = { onClearCategory(SiteDataCategory.LOCAL_STORAGE, item.key) },
                                    enabled = !isClearing,
                                    testTag = "del_local_${item.key}"
                                )
                                if (idx < inspection.localStorageEntries.lastIndex) {
                                    HorizontalDivider(color = OrbitTheme.palette.hairline)
                                }
                            }
                        }

                        OrbitGroupDivider(insetStart = false)

                        SiteCategoryRow(
                            category = SiteDataCategory.SESSION_STORAGE,
                            summary = if (inspection.openTabsCount == 0) {
                                "No active tab"
                            } else {
                                "${inspection.sessionStorageEntries.size} keys · ${FormatUtils.formatByteSize(inspection.sessionStorageTotalBytes)}"
                            },
                            emptyMessage = "Empty",
                            isClearing = isClearing,
                            hasItems = inspection.sessionStorageEntries.isNotEmpty(),
                            clearButtonEnabled = inspection.openTabsCount > 0 && !isClearing,
                            onClearAllCategory = { onClearCategory(SiteDataCategory.SESSION_STORAGE, null) }
                        ) {
                            inspection.sessionStorageEntries.forEachIndexed { idx, item ->
                                GranularEntryRow(
                                    title = item.key,
                                    subtitle = "${FormatUtils.formatByteSize(item.sizeBytes)} · ${item.valuePreview}",
                                    onDeleteItem = { onClearCategory(SiteDataCategory.SESSION_STORAGE, item.key) },
                                    enabled = !isClearing,
                                    testTag = "del_session_${item.key}"
                                )
                                if (idx < inspection.sessionStorageEntries.lastIndex) {
                                    HorizontalDivider(color = OrbitTheme.palette.hairline)
                                }
                            }
                        }

                        OrbitGroupDivider(insetStart = false)

                        SiteCategoryRow(
                            category = SiteDataCategory.INDEXED_DB,
                            summary = "${inspection.indexedDbs.size} database${if (inspection.indexedDbs.size == 1) "" else "s"}",
                            emptyMessage = "None",
                            isClearing = isClearing,
                            hasItems = inspection.indexedDbs.isNotEmpty(),
                            onClearAllCategory = { onClearCategory(SiteDataCategory.INDEXED_DB, null) }
                        ) {
                            inspection.indexedDbs.forEachIndexed { idx, db ->
                                GranularEntryRow(
                                    title = db.name,
                                    subtitle = "v${db.version}",
                                    onDeleteItem = { onClearCategory(SiteDataCategory.INDEXED_DB, db.name) },
                                    enabled = !isClearing,
                                    testTag = "del_idb_${db.name}"
                                )
                                if (idx < inspection.indexedDbs.lastIndex) {
                                    HorizontalDivider(color = OrbitTheme.palette.hairline)
                                }
                            }
                        }

                        OrbitGroupDivider(insetStart = false)

                        SiteCategoryRow(
                            category = SiteDataCategory.CACHE,
                            summary = "${inspection.cacheBuckets.size} cache${if (inspection.cacheBuckets.size == 1) "" else "s"} · ${inspection.serviceWorkers.size} SW",
                            emptyMessage = "None",
                            isClearing = isClearing,
                            hasItems = inspection.cacheBuckets.isNotEmpty() || inspection.serviceWorkers.isNotEmpty(),
                            onClearAllCategory = { onClearCategory(SiteDataCategory.CACHE, null) }
                        ) {
                            inspection.cacheBuckets.forEachIndexed { idx, bucket ->
                                GranularEntryRow(
                                    title = bucket.name,
                                    subtitle = "${bucket.itemCount} item${if (bucket.itemCount == 1) "" else "s"}",
                                    onDeleteItem = { onClearCategory(SiteDataCategory.CACHE, bucket.name) },
                                    enabled = !isClearing,
                                    testTag = "del_cache_${bucket.name}"
                                )
                                if (idx < inspection.cacheBuckets.lastIndex || inspection.serviceWorkers.isNotEmpty()) {
                                    HorizontalDivider(color = OrbitTheme.palette.hairline)
                                }
                            }
                            inspection.serviceWorkers.forEachIndexed { idx, sw ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "Service Worker",
                                        style = OrbitTheme.typography.labelMedium,
                                        color = OrbitTheme.colors.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Scope: ${sw.scope}\nScript: ${sw.scriptUrl}",
                                        style = OrbitTheme.typography.bodySmall,
                                        color = OrbitTheme.colors.onSurfaceVariant
                                    )
                                }
                                if (idx < inspection.serviceWorkers.lastIndex) {
                                    HorizontalDivider(color = OrbitTheme.palette.hairline)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SiteCategoryRow(
    category: SiteDataCategory,
    summary: String,
    emptyMessage: String,
    isClearing: Boolean,
    hasItems: Boolean,
    clearButtonEnabled: Boolean = !isClearing,
    onClearAllCategory: () -> Unit,
    content: @Composable () -> Unit
) {
    var expanded by remember(category) { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(start = OrbitSpacing.md, end = OrbitSpacing.xs, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = categoryIcon(category),
                contentDescription = null,
                tint = OrbitTheme.colors.onSurfaceVariant,
                modifier = Modifier.size(OrbitSizes.IconStandard)
            )
            Spacer(modifier = Modifier.width(OrbitSpacing.medium))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.title,
                    style = OrbitTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = OrbitTheme.colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = summary,
                    style = OrbitTheme.typography.bodySmall,
                    color = OrbitTheme.colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onClearAllCategory,
                enabled = clearButtonEnabled,
                modifier = Modifier.testTag("site_clear_${category.name.lowercase()}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Clear ${category.title}",
                    tint = if (clearButtonEnabled) {
                        OrbitTheme.colors.error
                    } else {
                        OrbitTheme.colors.onSurfaceVariant.copy(alpha = 0.38f)
                    },
                    modifier = Modifier.size(OrbitSizes.IconStandard)
                )
            }
            IconButton(onClick = { expanded = !expanded }) {
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = OrbitTheme.colors.onSurfaceVariant
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OrbitTheme.palette.canvas.copy(alpha = 0.55f))
                    .padding(start = OrbitSpacing.md, end = OrbitSpacing.xs, top = 4.dp, bottom = 8.dp)
            ) {
                if (!hasItems) {
                    Text(
                        text = emptyMessage,
                        style = OrbitTheme.typography.bodySmall,
                        color = OrbitTheme.colors.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    content()
                }
            }
        }
    }
}

@Composable
private fun GranularEntryRow(
    title: String,
    subtitle: String,
    onDeleteItem: () -> Unit,
    enabled: Boolean,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = OrbitMonoStyle,
                fontWeight = FontWeight.Medium,
                color = OrbitTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = OrbitTheme.typography.bodySmall,
                color = OrbitTheme.colors.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onDeleteItem,
            enabled = enabled,
            modifier = Modifier.testTag(testTag)
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "Delete $title",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(OrbitSizes.IconStandard)
            )
        }
    }
}
