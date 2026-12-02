package com.example.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.core.database.entity.SessionSnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionSnapshotDao {
    @Query("SELECT * FROM session_snapshots ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SessionSnapshotEntity>>

    @Query("SELECT * FROM session_snapshots WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SessionSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SessionSnapshotEntity)

    @Query("UPDATE session_snapshots SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateName(id: String, name: String, updatedAt: Long)

    @Query("DELETE FROM session_snapshots WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM session_snapshots")
    suspend fun deleteAll()
}
