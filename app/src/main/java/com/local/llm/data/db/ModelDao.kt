package com.local.llm.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.local.llm.data.entity.ModelEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY isDefault DESC, lastUsedAt DESC, addedAt DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE path = :path")
    suspend fun get(path: String): ModelEntity?

    @Query("SELECT * FROM models ORDER BY isDefault DESC, lastUsedAt DESC, addedAt DESC")
    suspend fun getAllSync(): List<ModelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: ModelEntity)

    @Update
    suspend fun update(model: ModelEntity)

    @Query("UPDATE models SET isDefault = 0")
    suspend fun clearDefault()

    @Query("UPDATE models SET isDefault = 1, lastUsedAt = :now WHERE path = :path")
    suspend fun setDefault(path: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE models SET lastUsedAt = :now WHERE path = :path")
    suspend fun touch(path: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE models SET name = :name WHERE path = :path")
    suspend fun rename(path: String, name: String)

    @Query("UPDATE models SET paramOverrideJson = :json WHERE path = :path")
    suspend fun setOverride(path: String, json: String?)

    @Query("DELETE FROM models WHERE path = :path")
    suspend fun delete(path: String)
}
