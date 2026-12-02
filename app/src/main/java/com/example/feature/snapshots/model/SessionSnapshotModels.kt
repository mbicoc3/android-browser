package com.example.feature.snapshots.model

import androidx.compose.runtime.Immutable
import com.example.core.common.FormatUtils
import com.example.core.common.UrlUtils
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi

@JsonClass(generateAdapter = true)
data class SnapshotTabEntry(
    val title: String,
    val url: String,
    val isDesktopMode: Boolean = false,
    val isActive: Boolean = false,
    val sandboxId: String? = null,
    val groupKey: String? = null
)

@JsonClass(generateAdapter = true)
data class SnapshotGroupEntry(
    val groupKey: String,
    val title: String,
    val colorHex: Long,
    val isCollapsed: Boolean = false,
    val position: Int = 0
)

@JsonClass(generateAdapter = true)
data class SessionSnapshotPayload(
    val tabs: List<SnapshotTabEntry> = emptyList(),
    val groups: List<SnapshotGroupEntry> = emptyList()
)

@Immutable
data class SessionSnapshotModel(
    val id: String,
    val name: String,
    val tabCount: Int,
    val groupCount: Int,
    val activeTabTitle: String,
    val payload: SessionSnapshotPayload,
    val createdAt: Long,
    val updatedAt: Long
)

object SessionSnapshotCodec {

    fun encode(moshi: Moshi, payload: SessionSnapshotPayload): String =
        moshi.adapter(SessionSnapshotPayload::class.java).toJson(payload)

    fun decode(moshi: Moshi, json: String): SessionSnapshotPayload =
        runCatching {
            moshi.adapter(SessionSnapshotPayload::class.java).fromJson(json)
        }.getOrNull() ?: SessionSnapshotPayload()

    fun buildPayload(
        tabs: List<BrowserTabModel>,
        groups: List<TabGroupModel>,
        activeTabId: String
    ): SessionSnapshotPayload {
        val standardTabs = tabs.filter { !it.isIncognito }
        if (standardTabs.isEmpty()) return SessionSnapshotPayload()

        val activeGroupIds = standardTabs.mapNotNull { it.groupId }.toSet()
        val standardGroups = groups
            .filter { !it.isIncognito && it.id in activeGroupIds }
            .sortedBy { it.position }

        val groupKeyById = standardGroups.mapIndexed { idx, group ->
            group.id to "g_$idx"
        }.toMap()

        val snapshotGroups = standardGroups.mapIndexed { idx, group ->
            SnapshotGroupEntry(
                groupKey = groupKeyById.getValue(group.id),
                title = group.title,
                colorHex = group.colorHex,
                isCollapsed = group.isCollapsed,
                position = idx
            )
        }

        val hasActiveStandard = standardTabs.any { it.id == activeTabId }
        val snapshotTabs = standardTabs.mapIndexed { idx, tab ->
            SnapshotTabEntry(
                title = tab.title.ifBlank {
                    if (UrlUtils.isStartPage(tab.url)) "Start Page" else UrlUtils.extractHost(tab.url)
                },
                url = tab.url,
                isDesktopMode = tab.isDesktopMode,
                isActive = if (hasActiveStandard) tab.id == activeTabId else idx == 0,
                sandboxId = tab.sandboxId,
                groupKey = tab.groupId?.let { groupKeyById[it] }
            )
        }
        return SessionSnapshotPayload(tabs = snapshotTabs, groups = snapshotGroups)
    }

    fun suggestName(
        tabs: List<BrowserTabModel>,
        groups: List<TabGroupModel>,
        activeTabId: String,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val standardTabs = tabs.filter { !it.isIncognito }
        val activeGroupIds = standardTabs.mapNotNull { it.groupId }.toSet()
        val primaryGroup = groups.firstOrNull { !it.isIncognito && it.id in activeGroupIds }?.title
        val primaryTab = standardTabs.firstOrNull { it.id == activeTabId } ?: standardTabs.firstOrNull()
        val leadLabel = primaryGroup?.takeIf { it.isNotBlank() }
            ?: primaryTab?.let { tab ->
                if (UrlUtils.isStartPage(tab.url)) null
                else tab.title.takeIf { it.isNotBlank() } ?: UrlUtils.extractHost(tab.url)
            }
            ?: "Workspace"
        val cleanLead = leadLabel.trim().take(24)
        val timeLabel = FormatUtils.formatTimeShort(timestampMs)
        return "$cleanLead · $timeLabel"
    }
}
