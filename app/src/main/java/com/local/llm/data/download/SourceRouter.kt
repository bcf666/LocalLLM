package com.local.llm.data.download

import com.local.llm.di.AppPrefs
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

enum class SourceKind(val label: String) {
    AUTO("自动"),
    HF("HF"),
    MIRROR("镜像"),
    MODELSCOPE("魔搭"),
    LOCAL("本地");

    companion object {
        fun fromKey(key: String): SourceKind =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: AUTO
    }
}

data class RepoItem(
    val id: String,
    val name: String,
    val description: String = "",
    val downloads: Long = 0L,
    val source: SourceKind
)

data class GgufFile(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val downloadUrl: String
)

data class ProbeResult(
    val source: SourceKind,
    val latencyMs: Long,
    val reachable: Boolean,
    val error: String? = null
)

interface RemoteModelSource {
    val kind: SourceKind
    suspend fun search(keyword: String): List<RepoItem>
    suspend fun listGgufFiles(repoId: String): List<GgufFile>
    suspend fun probe(): ProbeResult
    fun downloadUrl(repoId: String, path: String): String
}

/**
 * Auto mode probes HF direct, hf-mirror.com and ModelScope with a 3s timeout,
 * picks the fastest reachable source, and remembers the last successful source.
 */
class SourceRouter(
    private val prefs: AppPrefs,
    private val hf: RemoteModelSource,
    private val mirror: RemoteModelSource,
    private val modelScope: RemoteModelSource
) {
    val allSources: List<RemoteModelSource> = listOf(hf, mirror, modelScope)

    fun sourceFor(kind: SourceKind): RemoteModelSource = when (kind) {
        SourceKind.MIRROR -> mirror
        SourceKind.MODELSCOPE -> modelScope
        SourceKind.HF, SourceKind.AUTO, SourceKind.LOCAL -> hf
    }

    suspend fun probeAll(): List<ProbeResult> = coroutineScope {
        allSources.map { src -> async { src.probe() } }.map { it.await() }
    }

    suspend fun resolve(requested: SourceKind = SourceKind.fromKey(prefs.defaultSource)): RemoteModelSource {
        if (requested != SourceKind.AUTO) return sourceFor(requested)
        val probes = probeAll().filter { it.reachable }.sortedBy { it.latencyMs }
        val best = probes.firstOrNull()
        if (best != null) {
            prefs.lastSuccessfulSource = best.source.name
            return sourceFor(best.source)
        }
        return sourceFor(SourceKind.fromKey(prefs.lastSuccessfulSource))
    }

    fun markSuccess(kind: SourceKind) {
        if (kind != SourceKind.AUTO && kind != SourceKind.LOCAL) {
            prefs.lastSuccessfulSource = kind.name
        }
    }

    fun lastSuccessfulKind(): SourceKind = SourceKind.fromKey(prefs.lastSuccessfulSource)
}
