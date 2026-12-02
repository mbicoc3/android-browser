package com.example.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.core.database.entity.TabGroupEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TabGroupDao {
    @Query("SELECT * FROM tab_groups ORDER BY position ASC, updatedAt ASC")
    fun observeAll(): Flow<List<TabGroupEntity>>

    @Query("SELECT * FROM tab_groups ORDER BY position ASC, updatedAt ASC")
    suspend fun getAllSnapshot(): List<TabGroupEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: TabGroupEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(groups: List<TabGroupEntity>)

    @Query("DELETE FROM tab_groups WHERE id = :groupId")
    suspend fun deleteGroup(groupId: String)

    @Query("DELETE FROM tab_groups")
    suspend fun clearAll()
}
