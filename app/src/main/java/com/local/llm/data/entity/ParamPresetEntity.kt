package com.local.llm.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** [scope] is "global" or "model:<absolute gguf path>". */
@Entity(tableName = "param_presets")
data class ParamPresetEntity(
    @PrimaryKey val scope: String,
    val name: String,
    val loadJson: String,
    val sampleJson: String,
    val updatedAt: Long = System.currentTimeMillis()
)
