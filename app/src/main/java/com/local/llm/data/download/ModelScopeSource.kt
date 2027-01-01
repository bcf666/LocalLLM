package com.local.llm.data.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ModelScopeSource : RemoteModelSource {

    override val kind: SourceKind = SourceKind.MODELSCOPE

    private val apiClient = OkHttpClient.Builder()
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
        val payload = JSONObject()
            .put("PageSize", 20)
            .put("PageNumber", 1)
            .put("Name", keyword.trim())
            .put("SortBy", "Default")
            .toString()
        val body = payload.toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("https://www.modelscope.cn/api/v1/dolphin/models")
            .put(body)
            .build()
        apiClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("ModelScope search HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            val data = root.optJSONObject("Data") ?: return@use emptyList()
            val modelObj = data.optJSONObject("Model") ?: return@use emptyList()
            val arr: JSONArray = modelObj.optJSONArray("Models") ?: return@use emptyList()
            val out = mutableListOf<RepoItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("Path", "")
                val name = o.optString("Name", "")
                if (path.isEmpty() || name.isEmpty()) continue
                val id = "$path/$name"
                out.add(
                    RepoItem(
                        id = id,
                        name = o.optString("ChineseName", "").ifBlank { name },
                        description = o.optString("Description", "").take(160),
                        downloads = o.optLong("Downloads", 0L),
                        source = kind
                    )
                )
            }
            out
        }
    }

    override suspend fun listGgufFiles(repoId: String): List<GgufFile> = withContext(Dispatchers.IO) {
        val parts = repoId.split('/')
        if (parts.size < 2) return@withContext emptyList()
        val namespace = encodeSegment(parts[0])
        val repoName = parts.drop(1).joinToString("/") { encodeSegment(it) }
        val url = "https://www.modelscope.cn/api/v1/models/$namespace/$repoName/repo/files?Revision=master"
        val request = Request.Builder().url(url).get().build()
        apiClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("ModelScope files HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            val files = root.optJSONObject("Data")?.optJSONArray("Files") ?: return@use emptyList()
            val out = mutableListOf<GgufFile>()
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                if (f.optString("Type", "blob") != "blob") continue
                val path = f.optString("Path", "")
                if (!path.endsWith(".gguf", ignoreCase = true)) continue
                out.add(
                    GgufFile(
                        path = path,
                        name = f.optString("Name", path.substringAfterLast('/')),
                        sizeBytes = f.optLong("Size", -1L),
                        downloadUrl = downloadUrl(repoId, path)
                    )
                )
            }
            out.sortedBy { it.sizeBytes }
        }
    }

    override fun downloadUrl(repoId: String, path: String): String =
        "https://www.modelscope.cn/models/${encodePath(repoId)}/resolve/master/${encodePath(path)}"

    override suspend fun probe(): ProbeResult {
        val start = System.nanoTime()
        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("https://www.modelscope.cn/api/v1/models/Qwen/Qwen2.5-0.5B-Instruct-GGUF/repo/files?Revision=master")
                    .head()
                    .build()
                probeClient.newCall(request).execute().use { resp ->
                    val reachable = resp.isSuccessful || resp.code == 404 || resp.code == 405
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

    private fun encodeSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun encodePath(value: String): String =
        value.split('/').joinToString("/") { encodeSegment(it) }
}
