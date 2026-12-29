package com.local.llm.data.repo

import com.local.llm.data.db.ParamDao
import com.local.llm.data.entity.ParamPresetEntity
import com.local.llm.engine.InferenceConfig
import com.local.llm.engine.LoadParams
import com.local.llm.engine.SamplingParams
import kotlinx.coroutines.flow.Flow

class ParamRepository(private val dao: ParamDao) {

    fun observeAll(): Flow<List<ParamPresetEntity>> = dao.observeAll()

    suspend fun getGlobal(): InferenceConfig {
        val p = dao.get(GLOBAL) ?: return InferenceConfig.DEFAULT
        return InferenceConfig(
            LoadParams.fromJson(p.loadJson),
            SamplingParams.fromJson(p.sampleJson)
        )
    }

    suspend fun saveGlobal(config: InferenceConfig) {
        dao.upsert(
            ParamPresetEntity(
                scope = GLOBAL,
                name = "全局默认",
                loadJson = config.load.toJson(),
                sampleJson = config.sample.toJson()
            )
        )
    }

    suspend fun getForModel(modelPath: String?): InferenceConfig {
        val base = getGlobal()
        if (modelPath == null) return base
        val override = dao.get("model:$modelPath") ?: return base
        return InferenceConfig(
            LoadParams.fromJson(override.loadJson),
            SamplingParams.fromJson(override.sampleJson)
        )
    }

    suspend fun saveForModel(modelPath: String, config: InferenceConfig) {
        dao.upsert(
            ParamPresetEntity(
                scope = "model:$modelPath",
                name = "模型覆盖",
                loadJson = config.load.toJson(),
                sampleJson = config.sample.toJson()
            )
        )
    }

    suspend fun hasModelOverride(modelPath: String): Boolean =
        dao.get("model:$modelPath") != null

    suspend fun clearModelOverride(modelPath: String) =
        dao.delete("model:$modelPath")

    companion object {
        const val GLOBAL = "global"
    }
}
