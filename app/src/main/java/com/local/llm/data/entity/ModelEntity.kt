package com.local.llm.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey val path: String,
    val name: String,
    val sizeBytes: Long = 0L,
    val quantization: String = "UNKNOWN",
    val source: String = "local",
    val addedAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = 0L,
    val isDefault: Boolean = false,
    val paramOverrideJson: String? = null
)
