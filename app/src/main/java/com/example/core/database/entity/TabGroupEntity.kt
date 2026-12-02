package com.example.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tab_groups",
    indices = [Index("position")]
)
data class TabGroupEntity(
    @PrimaryKey val id: String,
    val title: String,
    val colorHex: Long,
    val isCollapsed: Boolean = false,
    val position: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
