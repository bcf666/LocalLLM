package com.local.llm.data.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

open class HfSource(
    protected val baseUrl: String = "https://huggingface.co",
    override val kind: SourceKind = SourceKind.HF
) : RemoteModelSource {

    protected val apiClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .build()

    override suspend fun search(keyword: String): List<RepoItem> = withContext(Dispatchers.IO) {
        val q = encodeSegment(keyword.trim())
        val url = "$baseUrl/api/models?search=$q&filter=gguf&limit=30&sort=downloads"
        val request = Request.Builder().url(url).get().build()
        apiClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HF search HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            val arr = JSONArray(body)
            val out = mutableListOf<RepoItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isEmpty()) continue
                val tags = o.optJSONArray("tags")
                val tagText = buildString {
                    if (tags != null) {
                        for (t in 0 until tags.length()) {
                            if (t > 0) append(' ')
                            append(tags.optString(t))
                        }
                    }
                }
                out.add(
                    RepoItem(
                        id = id,
                        name = id.substringAfterLast('/'),
                        description = o.optString("description", "").ifBlank { tagText.take(160) },
                        downloads = o.optLong("downloads", 0L),
                        source = kind
                    )
                )
            }
            out
        }
    }

    override suspend fun listGgufFiles(repoId: String): List<GgufFile> = withContext(Dispatchers.IO) {
        val url = "$baseUrl/api/models/${encodePath(repoId)}/tree/main?recursive=true"
        val request = Request.Builder().url(url).get().build()
        apiClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HF tree HTTP ${resp.code}")
            val arr = JSONArray(resp.body?.string().orEmpty())
            val out = mutableListOf<GgufFile>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("type", "file") != "file") continue
                val path = o.optString("path", "")
                if (!path.endsWith(".gguf", ignoreCase = true)) continue
                out.add(
                    GgufFile(
                        path = path,
                        name = path.substringAfterLast('/'),
                        sizeBytes = o.optLong("size", -1L),
                        downloadUrl = downloadUrl(repoId, path)
                    )
                )
            }
            out.sortedBy { it.sizeBytes }
        }
    }

    override fun downloadUrl(repoId: String, path: String): String =
        "$baseUrl/${encodePath(repoId)}/resolve/main/${encodePath(path)}?download=true"

    override suspend fun probe(): ProbeResult {
        val start = System.nanoTime()
        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url("$baseUrl/api/models?limit=1").head().build()
                probeClient.newCall(request).execute().use { resp ->
                    val reachable = resp.isSuccessful || resp.code == 405 || resp.code == 404
                    ProbeResult(
                        kind,
                        (System.nanoTime() - start) / 1_000_000L,
                        reachable,
                        if (reachable) null else "HTTP ${resp.code}"
                    )
                }
            } catch (t: Throwable) {
                ProbeResult(
                    kind,
                    (System.nanoTime() - start) / 1_000_000L,
                    false,
                    t.message ?: t.javaClass.simpleName
                )
            }
        }
    }

    protected fun encodeSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    protected fun encodePath(value: String): String =
        value.split('/').joinToString("/") { encodeSegment(it) }
}
