package com.local.llm.engine

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class LoadParams(
    val nCtx: Int = 4096,
    val nThreads: Int = 4,
    val nThreadsBatch: Int = 4,
    val nGpuLayers: Int = 99,
    val nBatch: Int = 512,
    val nUbatch: Int = 512,
    val flashAttn: Boolean = false,
    val mlock: Boolean = false,
    val mmap: Boolean = true,
    val kvCacheType: String = "f16",
    val mainGpu: Int = 0,
    val splitMode: String = "layer",
    val ropeFreqBase: Float = 10000f,
    val ropeFreqScale: Float = 1.0f
) {
    fun toJson(logEnabled: Boolean = false): String = JSONObject().apply {
        put("n_ctx", nCtx)
        put("n_threads", nThreads)
        put("n_threads_batch", nThreadsBatch)
        put("n_gpu_layers", nGpuLayers)
        put("n_batch", nBatch)
        put("n_ubatch", nUbatch)
        put("flash_attn", flashAttn)
        put("mlock", mlock)
        put("mmap", mmap)
        put("kv_cache_type", kvCacheType)
        put("main_gpu", mainGpu)
        put("split_mode", splitMode)
        put("rope_freq_base", ropeFreqBase.toDouble())
        put("rope_freq_scale", ropeFreqScale.toDouble())
        put("log_enabled", logEnabled)
    }.toString()

    companion object {
        fun fromJson(json: String?): LoadParams {
            if (json.isNullOrBlank()) return LoadParams()
            return try {
                val o = JSONObject(json)
                LoadParams(
                    nCtx = o.optInt("n_ctx", 4096),
                    nThreads = o.optInt("n_threads", 4),
                    nThreadsBatch = o.optInt("n_threads_batch", 4),
                    nGpuLayers = o.optInt("n_gpu_layers", 0),
                    nBatch = o.optInt("n_batch", 512),
                    nUbatch = o.optInt("n_ubatch", 512),
                    flashAttn = o.optBoolean("flash_attn", false),
                    mlock = o.optBoolean("mlock", false),
                    mmap = o.optBoolean("mmap", true),
                    kvCacheType = o.optString("kv_cache_type", "f16"),
                    mainGpu = o.optInt("main_gpu", 0),
                    splitMode = o.optString("split_mode", "layer"),
                    ropeFreqBase = o.optDouble("rope_freq_base", 10000.0).toFloat(),
                    ropeFreqScale = o.optDouble("rope_freq_scale", 1.0).toFloat()
                )
            } catch (_: Exception) {
                LoadParams()
            }
        }
    }
}

data class SamplingParams(
    val nPredict: Int = 512,
    val temp: Float = 0.7f,
    val topK: Int = 40,
    val topP: Float = 0.95f,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.1f,
    val repeatLastN: Int = 64,
    val frequencyPenalty: Float = 0.0f,
    val presencePenalty: Float = 0.0f,
    val seed: Long = -1L,
    val stop: List<String> = emptyList(),
    val systemPrompt: String = ""
) {
    fun toJson(): String = JSONObject().apply {
        put("n_predict", nPredict)
        put("temp", temp.toDouble())
        put("top_k", topK)
        put("top_p", topP.toDouble())
        put("min_p", minP.toDouble())
        put("repeat_penalty", repeatPenalty.toDouble())
        put("repeat_last_n", repeatLastN)
        put("frequency_penalty", frequencyPenalty.toDouble())
        put("presence_penalty", presencePenalty.toDouble())
        put("seed", seed)
        put("stop", JSONArray(stop))
    }.toString()

    companion object {
        fun fromJson(json: String?): SamplingParams {
            if (json.isNullOrBlank()) return SamplingParams()
            return try {
                val o = JSONObject(json)
                val arr = o.optJSONArray("stop")
                val stops = mutableListOf<String>()
                if (arr != null) {
                    for (i in 0 until arr.length()) stops.add(arr.optString(i))
                }
                SamplingParams(
                    nPredict = o.optInt("n_predict", 512),
                    temp = o.optDouble("temp", 0.7).toFloat(),
                    topK = o.optInt("top_k", 40),
                    topP = o.optDouble("top_p", 0.95).toFloat(),
                    minP = o.optDouble("min_p", 0.05).toFloat(),
                    repeatPenalty = o.optDouble("repeat_penalty", 1.1).toFloat(),
                    repeatLastN = o.optInt("repeat_last_n", 64),
                    frequencyPenalty = o.optDouble("frequency_penalty", 0.0).toFloat(),
                    presencePenalty = o.optDouble("presence_penalty", 0.0).toFloat(),
                    seed = o.optLong("seed", -1L),
                    stop = stops,
                    systemPrompt = o.optString("system_prompt", "")
                )
            } catch (_: Exception) {
                SamplingParams()
            }
        }
    }
}

data class InferenceConfig(
    val load: LoadParams = LoadParams(),
    val sample: SamplingParams = SamplingParams()
) {
    fun loadJson(logEnabled: Boolean = false): String = load.toJson(logEnabled)
    fun sampleJson(): String = sample.toJson()

    companion object {
        val DEFAULT = InferenceConfig()
    }
}

data class ChatMessage(
    val role: String,
    val content: String
)

fun messagesToJson(messages: List<ChatMessage>): String {
    val arr = JSONArray()
    for (m in messages) {
        arr.put(JSONObject().put("role", m.role).put("content", m.content))
    }
    return arr.toString()
}

/** Live sampling parameters shared between the Params screen and Chat screen. */
object RuntimeParams {
    val sampling = MutableStateFlow(SamplingParams())

    /** 思考强度：参数页 / 对话页共用，下一次生成立即生效。 */
    val thinking = MutableStateFlow(ThinkingLevel.DEFAULT)

    fun update(params: SamplingParams) {
        sampling.value = params
    }

    fun updateThinking(level: ThinkingLevel) {
        thinking.value = level
    }
}

/** UI metadata for every tunable parameter. */
enum class EffectTiming(val label: String) {
    IMMEDIATE("立即生效"),
    NEXT_LOAD("下次加载生效")
}
