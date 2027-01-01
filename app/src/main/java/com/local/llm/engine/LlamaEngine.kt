package com.local.llm.engine

import com.local.llm.di.AppPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ModelInfo(
    val nCtx: Int = 0,
    val nVocab: Int = 0,
    val nLayer: Int = 0,
    val nParams: Long = 0L,
    val modelSize: Long = 0L,
    val quantType: String = "UNKNOWN",
    val hasChatTemplate: Boolean = false,
    val gpuLayers: Int = 0
) {
    companion object {
        fun fromJson(json: String): ModelInfo = try {
            val o = JSONObject(json)
            ModelInfo(
                nCtx = o.optInt("nCtx", 0),
                nVocab = o.optInt("nVocab", 0),
                nLayer = o.optInt("nLayer", 0),
                nParams = o.optLong("nParams", 0L),
                modelSize = o.optLong("modelSize", 0L),
                quantType = o.optString("quantType", "UNKNOWN"),
                hasChatTemplate = o.optBoolean("hasChatTemplate", false),
                gpuLayers = o.optInt("gpuLayers", 0)
            )
        } catch (_: Exception) {
            ModelInfo()
        }
    }
}

data class LoadResult(
    val info: ModelInfo,
    val fellBackToCpu: Boolean = false,
    val warning: String? = null
)

sealed interface EngineState {
    data object Unloaded : EngineState
    data class Loading(val path: String) : EngineState
    data class Loaded(val path: String, val info: ModelInfo) : EngineState
    data class Error(val message: String) : EngineState
}

sealed interface GenerationEvent {
    data class Token(val text: String) : GenerationEvent
    data class Done(val reason: String) : GenerationEvent
    data class Error(val message: String) : GenerationEvent
}

/**
 * Singleton engine facade. All inference, sampling and KV-cache logic lives in llama.cpp C++.
 */
object LlamaEngine {

    private lateinit var probe: BackendProbe
    private lateinit var prefs: AppPrefs
    private val lock = Mutex()

    /**
     * Serialises inference. The native session owns a single KV cache and a
     * single worker thread, so the chat UI and the local HTTP server must never
     * generate at the same time.
     */
    private val genLock = Mutex()

    @Volatile
    private var handle: Long = 0L
    @Volatile
    private var loadedPath: String? = null

    val state = kotlinx.coroutines.flow.MutableStateFlow<EngineState>(EngineState.Unloaded)
    val currentPath: String? get() = loadedPath
    val isLoaded: Boolean get() = handle != 0L

    fun attach(backendProbe: BackendProbe, appPrefs: AppPrefs) {
        probe = backendProbe
        prefs = appPrefs
    }

    private fun ensureInitialized() {
        check(::probe.isInitialized) { "LlamaEngine.attach() must be called first" }
        nativeInit()
    }

    fun rawBackendInfo(): String = try {
        ensureInitialized()
        nativeBackendInfo()
    } catch (t: Throwable) {
        JSONObject()
            .put("cpu", true)
            .put("vulkan", false)
            .put("gpu_name", "")
            .put("last_error", t.message ?: "backend probe failed")
            .toString()
    }

    fun backendInfo(): BackendInfo = BackendInfo.fromJson(rawBackendInfo(), probe.isGpuCrashed)

    suspend fun loadModel(path: String, config: InferenceConfig): Result<LoadResult> =
        withContext(Dispatchers.Default) {
            lock.withLock {
                genLock.withLock {
                    ensureInitialized()
                    state.value = EngineState.Loading(path)
                    try {
                        if (handle != 0L) nativeFreeModel(handle)
                        handle = 0L
                        loadedPath = null

                        val requested = config.load.nGpuLayers
                        val gpuLayers = probe.effectiveGpuLayers(requested)
                        val useGpu = gpuLayers > 0
                        if (useGpu) probe.beginGpuAttempt()

                        var resultHandle = nativeLoadModel(
                            path,
                            config.load.copy(nGpuLayers = gpuLayers).toJson(prefs.logEnabled)
                        )
                        var fellBack = false
                        var warning: String? = null

                        if (resultHandle == 0L && useGpu) {
                            val err = backendInfo().lastError
                            probe.markGpuCrash()
                            fellBack = true
                            warning = "GPU/Vulkan 加载失败（$err），已自动回退 CPU 并记录崩溃标记"
                            resultHandle = nativeLoadModel(
                                path,
                                config.load.copy(nGpuLayers = 0).toJson(prefs.logEnabled)
                            )
                        }

                        if (resultHandle == 0L) {
                            probe.endGpuAttemptSuccess()
                            val err = backendInfo().lastError.ifBlank { "nativeLoadModel returned 0" }
                            state.value = EngineState.Error(err)
                            return@withContext Result.failure(IllegalStateException(err))
                        }

                        probe.endGpuAttemptSuccess()
                        handle = resultHandle
                        loadedPath = path
                        val info = ModelInfo.fromJson(nativeModelInfo(resultHandle))
                        state.value = EngineState.Loaded(path, info)
                        Result.success(LoadResult(info, fellBack, warning))
                    } catch (t: Throwable) {
                        state.value = EngineState.Error(t.message ?: "load failed")
                        Result.failure(t)
                    }
                }
            }
        }

    suspend fun unload() = withContext(Dispatchers.Default) {
        lock.withLock {
            genLock.withLock {
                if (handle != 0L) {
                    nativeStop(handle)
                    nativeFreeModel(handle)
                }
                handle = 0L
                loadedPath = null
                state.value = EngineState.Unloaded
            }
        }
    }

    fun getInfo(): ModelInfo {
        val h = handle
        return if (h == 0L) ModelInfo() else ModelInfo.fromJson(nativeModelInfo(h))
    }

    fun stop() {
        val h = handle
        if (h != 0L) nativeStop(h)
    }

    fun generate(messages: List<ChatMessage>, params: SamplingParams): Flow<GenerationEvent> =
        callbackFlow {
            val json = messagesToJson(messages)
            val paramsJson = params.toJson()
            // Hold genLock for the whole generation so concurrent callers (chat UI
            // + local API server) queue up instead of fighting over the KV cache.
            // The handle is read *inside* the lock: a queued load/unload may have
            // replaced the session while this caller was waiting.
            genLock.withLock {
                val h = handle
                if (h == 0L) {
                    trySend(GenerationEvent.Error("模型未加载"))
                    close()
                    return@withLock
                }
                val callback = object : TokenCallback {
                    override fun onToken(text: String) {
                        trySend(GenerationEvent.Token(text))
                    }

                    override fun onDone(reason: String) {
                        trySend(GenerationEvent.Done(reason))
                        close()
                    }
                }
                try {
                    withContext(Dispatchers.Default) {
                        nativeGenerate(h, json, paramsJson, callback)
                    }
                    awaitClose { nativeStop(h) }
                } catch (e: CancellationException) {
                    nativeStop(h)
                    throw e
                }
            }
        }.buffer(Channel.UNLIMITED)

    // -----------------------------------------------------------------------
    // JNI declarations — signatures mirror llama.cpp C API via llama_jni.cpp
    // -----------------------------------------------------------------------
    @JvmStatic
    private external fun nativeInit(): Boolean

    @JvmStatic
    private external fun nativeBackendInfo(): String

    @JvmStatic
    private external fun nativeLoadModel(path: String, paramsJson: String): Long

    @JvmStatic
    private external fun nativeFreeModel(handle: Long)

    @JvmStatic
    private external fun nativeGenerate(
        handle: Long,
        prompt: String,
        paramsJson: String,
        callback: TokenCallback
    )

    @JvmStatic
    private external fun nativeStop(handle: Long)

    @JvmStatic
    private external fun nativeModelInfo(handle: Long): String

    init {
        System.loadLibrary("llama_jni")
    }
}
