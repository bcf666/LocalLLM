package com.local.llm.data.download

import android.content.Context
import com.local.llm.data.repo.ModelRepository
import com.local.llm.di.AppPrefs
import com.local.llm.util.FileUtils
import com.local.llm.util.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DownloadStatus { QUEUED, WAITING_WIFI, DOWNLOADING, DONE, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val fileName: String,
    val url: String,
    val source: SourceKind,
    val destFile: File,
    val expectedBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String? = null
) {
    val progress: Int
        get() {
            val total = if (expectedBytes > 0) expectedBytes else downloadedBytes + 1
            return ((downloadedBytes.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        }
}

class DownloadManager(
    private val context: Context,
    private val repository: ModelRepository,
    private val router: SourceRouter,
    private val networkMonitor: NetworkMonitor,
    private val localImportSource: LocalImportSource,
    private val prefs: AppPrefs,
    private val scope: CoroutineScope
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    private val semaphore = Semaphore(2)
    private val state = MutableStateFlow<List<DownloadTask>>(emptyList())
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    val downloads: StateFlow<List<DownloadTask>> = state.asStateFlow()
    fun localSource(): LocalImportSource = localImportSource

    fun enqueue(
        url: String,
        fileName: String,
        source: SourceKind,
        expectedBytes: Long = -1L
    ): String {
        val safeName = FileUtils.safeFileName(fileName)
        // Do not start a second writer against the same .part file.
        val existing = state.value.firstOrNull {
            it.fileName == safeName && (it.status == DownloadStatus.QUEUED ||
                it.status == DownloadStatus.WAITING_WIFI || it.status == DownloadStatus.DOWNLOADING)
        }
        if (existing != null) return existing.id
        val id = UUID.randomUUID().toString()
        val dest = File(FileUtils.modelDir(context), safeName)
        val needsWifi = networkMonitor.isCellular && !prefs.allowCellularDownload
        val task = DownloadTask(
            id = id,
            fileName = safeName,
            url = url,
            source = source,
            destFile = dest,
            expectedBytes = expectedBytes,
            status = if (needsWifi) DownloadStatus.WAITING_WIFI else DownloadStatus.QUEUED
        )
        update(task)
        if (!needsWifi) launch(id)
        return id
    }

    fun allowCellularAndResume() {
        prefs.allowCellularDownload = true
        state.value.filter { it.status == DownloadStatus.WAITING_WIFI }.forEach {
            update(it.copy(status = DownloadStatus.QUEUED, error = null))
            launch(it.id)
        }
    }

    fun retry(id: String) {
        val task = find(id) ?: return
        cancelledIds.remove(id)
        update(task.copy(status = DownloadStatus.QUEUED, error = null))
        launch(id)
    }

    fun cancel(id: String) {
        cancelledIds.add(id)
        activeCalls[id]?.cancel()
        find(id)?.let { update(it.copy(status = DownloadStatus.CANCELLED)) }
    }

    fun clearFinished() {
        state.value = state.value.filter {
            it.status != DownloadStatus.DONE &&
                it.status != DownloadStatus.FAILED &&
                it.status != DownloadStatus.CANCELLED
        }
    }

    private fun find(id: String): DownloadTask? = state.value.firstOrNull { it.id == id }

    private fun update(task: DownloadTask) {
        state.value = state.value.map { if (it.id == task.id) task else it }
            .let { list -> if (list.any { it.id == task.id }) list else list + task }
    }

    private fun launch(id: String) {
        scope.launch(Dispatchers.IO) {
            semaphore.withPermit {
                runTask(id)
            }
        }
    }

    private suspend fun runTask(id: String) = withContext(Dispatchers.IO) {
        var task = find(id) ?: return@withContext
        if (cancelledIds.contains(id)) return@withContext
        if (networkMonitor.isCellular && !prefs.allowCellularDownload) {
            update(task.copy(status = DownloadStatus.WAITING_WIFI))
            return@withContext
        }

        val part = File(task.destFile.parentFile, "${task.destFile.name}.part")
        var lastError: String? = null
        for (attempt in 1..3) {
            if (cancelledIds.contains(id)) return@withContext
            update(task.copy(status = DownloadStatus.DOWNLOADING, error = null))
            val call = tryCall(task, part) { done, total ->
                if (done - task.downloadedBytes >= 512 * 1024 || done == total) {
                    task = task.copy(downloadedBytes = done)
                    update(task)
                }
            }
            if (call.success) {
                finalize(task, part)
                return@withContext
            }
            lastError = call.error
            if (cancelledIds.contains(id)) return@withContext
            if (attempt < 3) delay(1000L * attempt)
        }
        update(task.copy(status = DownloadStatus.FAILED, error = lastError ?: "下载失败"))
    }

    private data class StreamOutcome(val success: Boolean, val error: String?)

    private fun tryCall(
        task: DownloadTask,
        part: File,
        onBytes: (done: Long, total: Long) -> Unit
    ): StreamOutcome {
        val existing = if (part.exists()) part.length() else 0L
        val request = Request.Builder()
            .url(task.url)
            .header("Range", "bytes=$existing-")
            .build()
        val call = client.newCall(request)
        activeCalls[task.id] = call
        try {
            call.execute().use { resp ->
                when (resp.code) {
                    206 -> {
                        val total = parseTotal(resp.header("Content-Range"), task.expectedBytes, existing)
                        val body = resp.body ?: return StreamOutcome(false, "空响应体")
                        body.byteStream().use { input ->
                            RandomAccessFile(part, "rw").use { raf ->
                                raf.seek(existing)
                                val buf = ByteArray(256 * 1024)
                                var done = existing
                                while (true) {
                                    if (cancelledIds.contains(task.id)) {
                                        call.cancel()
                                        return StreamOutcome(false, "已取消")
                                    }
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    raf.write(buf, 0, read)
                                    done += read
                                    onBytes(done, total)
                                }
                            }
                        }
                        return StreamOutcome(true, null)
                    }
                    200 -> {
                        // Server ignored Range — restart from scratch.
                        if (part.exists()) part.delete()
                        val total = resp.body?.contentLength().takeIf { it != null && it > 0 }
                            ?: task.expectedBytes
                        val body = resp.body ?: return StreamOutcome(false, "空响应体")
                        body.byteStream().use { input ->
                            FileOutputStream(part).use { out ->
                                val buf = ByteArray(256 * 1024)
                                var done = 0L
                                while (true) {
                                    if (cancelledIds.contains(task.id)) {
                                        call.cancel()
                                        return StreamOutcome(false, "已取消")
                                    }
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    out.write(buf, 0, read)
                                    done += read
                                    onBytes(done, total ?: done + 1)
                                }
                                out.flush()
                            }
                        }
                        return StreamOutcome(true, null)
                    }
                    416 -> {
                        val expected = if (task.expectedBytes > 0) task.expectedBytes else existing
                        return if (existing >= expected && expected > 0) {
                            StreamOutcome(true, null)
                        } else {
                            part.delete()
                            StreamOutcome(false, "服务器范围不可满足")
                        }
                    }
                    else -> return StreamOutcome(false, "HTTP ${resp.code}")
                }
            }
        } catch (t: Throwable) {
            return StreamOutcome(false, t.message ?: t.javaClass.simpleName)
        } finally {
            activeCalls.remove(task.id, call)
        }
    }

    private fun parseTotal(contentRange: String?, expected: Long, existing: Long): Long {
        if (expected > 0) return expected
        if (!contentRange.isNullOrBlank() && contentRange.contains('/')) {
            val tail = contentRange.substringAfterLast('/')
            tail.toLongOrNull()?.let { if (it > 0) return it }
        }
        return existing + 1
    }

    private suspend fun finalize(task: DownloadTask, part: File) {
        val expected = if (task.expectedBytes > 0) task.expectedBytes else part.length()
        if (part.length() != expected) {
            update(task.copy(status = DownloadStatus.FAILED,
                error = "文件大小校验失败：期望 ${expected} B，实际 ${part.length()} B"))
            return
        }
        if (task.destFile.exists() && !task.destFile.delete()) {
            update(task.copy(status = DownloadStatus.FAILED, error = "无法覆盖已存在的模型文件"))
            return
        }
        if (!part.renameTo(task.destFile)) {
            update(task.copy(status = DownloadStatus.FAILED, error = "无法保存下载文件"))
            return
        }
        repository.registerDownloaded(task.destFile, task.source.name.lowercase())
        router.markSuccess(task.source)
        update(task.copy(
            downloadedBytes = task.destFile.length(),
            status = DownloadStatus.DONE,
            error = null
        ))
    }
}
