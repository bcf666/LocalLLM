package com.local.llm.engine

import android.content.Context
import com.local.llm.di.AppPrefs
import org.json.JSONObject

data class BackendInfo(
    val cpu: Boolean = false,
    val vulkan: Boolean = false,
    val gpuName: String = "",
    val maxDevices: Int = 1,
    val supportsMmap: Boolean = false,
    val supportsMlock: Boolean = false,
    val lastError: String = "",
    val vulkanDiag: String = "",
    val systemInfo: String = "",
    val gpuCrashed: Boolean = false
) {
    companion object {
        fun fromJson(json: String, crashed: Boolean): BackendInfo = try {
            val o = JSONObject(json)
            BackendInfo(
                cpu = o.optBoolean("cpu", false),
                vulkan = o.optBoolean("vulkan", false),
                gpuName = o.optString("gpu_name", ""),
                maxDevices = o.optInt("max_devices", 1),
                supportsMmap = o.optBoolean("supports_mmap", false),
                supportsMlock = o.optBoolean("supports_mlock", false),
                lastError = o.optString("last_error", ""),
                vulkanDiag = o.optString("vulkan_diag", ""),
                systemInfo = o.optString("system_info", ""),
                gpuCrashed = crashed
            )
        } catch (_: Exception) {
            BackendInfo(gpuCrashed = crashed)
        }
    }
}

/**
 * CPU/GPU runtime probe, native driver crash marker, and automatic CPU fallback policy.
 */
class BackendProbe(private val context: Context, private val prefs: AppPrefs) {

    fun probe(): BackendInfo {
        val json = LlamaEngine.rawBackendInfo()
        return BackendInfo.fromJson(json, prefs.gpuCrashed)
    }

    val isGpuCrashed: Boolean get() = prefs.gpuCrashed

    /** If a GPU attempt did not complete cleanly in the previous process, mark it permanently. */
    fun recoverFromPendingGpuAttempt() {
        if (prefs.pendingGpuAttempt) {
            prefs.gpuCrashed = true
            prefs.pendingGpuAttempt = false
        }
    }

    fun beginGpuAttempt() {
        prefs.pendingGpuAttempt = true
    }

    fun endGpuAttemptSuccess() {
        prefs.pendingGpuAttempt = false
    }

    fun markGpuCrash() {
        prefs.gpuCrashed = true
        prefs.pendingGpuAttempt = false
    }

    fun resetGpuCrashFlag() {
        prefs.gpuCrashed = false
        prefs.pendingGpuAttempt = false
    }

    fun effectiveGpuLayers(requested: Int): Int {
        if (prefs.gpuCrashed || requested <= 0) return 0
        // ggml-vulkan b11960 requires a Vulkan 1.2-capable GPU device; only
        // offload after the real Vulkan runtime + device probe has succeeded.
        return if (probe().vulkan) requested else 0
    }

    fun gpuAvailableForUse(): Boolean = probe().vulkan && !prefs.gpuCrashed

    fun filesDir(): String = context.filesDir.absolutePath
}
