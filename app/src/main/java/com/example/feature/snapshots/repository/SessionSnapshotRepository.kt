package com.example.feature.snapshots.repository

import com.example.core.database.dao.SessionSnapshotDao
import com.example.core.database.entity.SessionSnapshotEntity
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel
import com.example.feature.snapshots.model.SessionSnapshotCodec
import com.example.feature.snapshots.model.SessionSnapshotModel
import com.squareup.moshi.Moshi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class SessionSnapshotRepository(
    private val dao: SessionSnapshotDao,
    private val moshi: Moshi
) {
    fun observeSnapshots(): Flow<List<SessionSnapshotModel>> =
        dao.observeAll().map { entities ->
            entities.map { entity -> entity.toModel() }
        }

    suspend fun getSnapshotById(id: String): SessionSnapshotModel? =
        dao.getById(id)?.toModel()

    suspend fun createSnapshot(
        name: String,
        tabs: List<BrowserTabModel>,
        groups: List<TabGroupModel>,
        activeTabId: String
    ): SessionSnapshotModel? {
        val payload = SessionSnapshotCodec.buildPayload(tabs, groups, activeTabId)
        if (payload.tabs.isEmpty()) return null

        val now = System.currentTimeMillis()
        val resolvedName = name.trim().ifBlank {
            SessionSnapshotCodec.suggestName(tabs, groups, activeTabId, now)
        }.take(64)
        val activeTitle = payload.tabs.firstOrNull { it.isActive }?.title
            ?: payload.tabs.first().title

        val entity = SessionSnapshotEntity(
            id = UUID.randomUUID().toString(),
            name = resolvedName,
            tabCount = payload.tabs.size,
            groupCount = payload.groups.size,
            activeTabTitle = activeTitle,
            payloadJson = SessionSnapshotCodec.encode(moshi, payload),
            createdAt = now,
            updatedAt = now
        )
        dao.upsert(entity)
        return entity.toModel(payload)
    }

    suspend fun overwriteSnapshot(
        id: String,
        tabs: List<BrowserTabModel>,
        groups: List<TabGroupModel>,
        activeTabId: String
    ): SessionSnapshotModel? {
        val existing = dao.getById(id) ?: return null
        val payload = SessionSnapshotCodec.buildPayload(tabs, groups, activeTabId)
        if (payload.tabs.isEmpty()) return null

        val now = System.currentTimeMillis()
        val activeTitle = payload.tabs.firstOrNull { it.isActive }?.title
            ?: payload.tabs.first().title
        val updated = existing.copy(
            tabCount = payload.tabs.size,
            groupCount = payload.groups.size,
            activeTabTitle = activeTitle,
            payloadJson = SessionSnapshotCodec.encode(moshi, payload),
            updatedAt = now
        )
        dao.upsert(updated)
        return updated.toModel(payload)
    }

    suspend fun renameSnapshot(id: String, newName: String) {
        val clean = newName.trim().take(64)
        if (clean.isBlank()) return
        dao.updateName(id = id, name = clean, updatedAt = System.currentTimeMillis())
    }

    suspend fun deleteSnapshot(id: String) {
        dao.deleteById(id)
    }

    suspend fun deleteAll() {
        dao.deleteAll()
    }

    private fun SessionSnapshotEntity.toModel(
        decodedPayload: com.example.feature.snapshots.model.SessionSnapshotPayload? = null
    ): SessionSnapshotModel = SessionSnapshotModel(
        id = id,
        name = name,
        tabCount = tabCount,
        groupCount = groupCount,
        activeTabTitle = activeTabTitle,
        payload = decodedPayload ?: SessionSnapshotCodec.decode(moshi, payloadJson),
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}
