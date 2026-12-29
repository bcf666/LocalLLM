package com.local.llm.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.local.llm.data.entity.ParamPresetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ParamDao {
    @Query("SELECT * FROM param_presets")
    fun observeAll(): Flow<List<ParamPresetEntity>>

    @Query("SELECT * FROM param_presets WHERE scope = :scope")
    suspend fun get(scope: String): ParamPresetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preset: ParamPresetEntity)

    @Query("DELETE FROM param_presets WHERE scope = :scope")
    suspend fun delete(scope: String)
}
