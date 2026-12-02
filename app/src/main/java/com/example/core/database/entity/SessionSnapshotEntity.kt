package com.example.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "session_snapshots",
    indices = [Index(value = ["updatedAt"])]
)
data class SessionSnapshotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tabCount: Int,
    val groupCount: Int,
    val activeTabTitle: String,
    val payloadJson: String,
    val createdAt: Long,
    val updatedAt: Long
)
