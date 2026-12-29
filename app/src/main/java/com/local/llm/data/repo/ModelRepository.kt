package com.local.llm.data.repo

import android.content.Context
import android.net.Uri
import com.local.llm.data.db.ModelDao
import com.local.llm.data.entity.ModelEntity
import com.local.llm.di.AppPrefs
import com.local.llm.util.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class ModelRepository(
    private val dao: ModelDao,
    private val context: Context,
    private val prefs: AppPrefs
) {
    fun observeAll(): Flow<List<ModelEntity>> = dao.observeAll()

    suspend fun get(path: String): ModelEntity? = dao.get(path)

    suspend fun scanLocalModels(): List<ModelEntity> = withContext(Dispatchers.IO) {
        val dir = FileUtils.modelDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }
            ?: emptyArray()
        val paths = files.map { it.absolutePath }.toSet()
        for (f in files) {
            val current = dao.get(f.absolutePath)
            if (current == null) {
                dao.upsert(
                    ModelEntity(
                        path = f.absolutePath,
                        name = f.name,
                        sizeBytes = f.length(),
                        quantization = FileUtils.detectQuantization(f.name),
                        source = "local",
                        addedAt = System.currentTimeMillis()
                    )
                )
            } else if (current.sizeBytes != f.length()) {
                dao.update(current.copy(sizeBytes = f.length()))
            }
        }
        // Remove stale database entries whose GGUF file has been deleted externally.
        val all = dao.getAllSync()
        for (m in all) {
            if (m.path !in paths) dao.delete(m.path)
        }
        dao.getAllSync()
    }

    suspend fun registerDownloaded(
        file: File,
        source: String,
        displayName: String? = null
    ): ModelEntity = withContext(Dispatchers.IO) {
        val entity = ModelEntity(
            path = file.absolutePath,
            name = displayName ?: file.name,
            sizeBytes = file.length(),
            quantization = FileUtils.detectQuantization(file.name),
            source = source,
            addedAt = System.currentTimeMillis(),
            lastUsedAt = System.currentTimeMillis()
        )
        dao.upsert(entity)
        entity
    }

    suspend fun importFromUri(
        uri: Uri,
        onProgress: (done: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = resolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
        val size = resolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst()) c.getLong(idx) else -1L
        } ?: -1L

        val dest = File(FileUtils.modelDir(context), FileUtils.safeFileName(displayName ?: "import_${UUID.randomUUID()}.gguf"))
        val tmp = File(dest.parentFile, "${dest.name}.part")
        resolver.openInputStream(uri).use { input ->
            checkNotNull(input) { "Cannot open source URI" }
            FileOutputStream(tmp).use { out ->
                val buf = ByteArray(1024 * 256)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                    onProgress(total, size.coerceAtLeast(total))
                }
                out.flush()
            }
        }
        if (!tmp.renameTo(dest)) {
            check(dest.delete()) { "Cannot replace existing destination" }
            check(tmp.renameTo(dest)) { "Cannot rename imported file" }
        }
        registerDownloaded(dest, "local")
        dest
    }

    suspend fun deleteModel(entity: ModelEntity) = withContext(Dispatchers.IO) {
        dao.delete(entity.path)
        FileUtils.deleteRecursive(File(entity.path))
        if (entity.isDefault) dao.clearDefault()
    }

    suspend fun rename(path: String, name: String) = dao.rename(path, name.trim())

    suspend fun setDefault(path: String) {
        dao.clearDefault()
        dao.setDefault(path)
    }

    suspend fun touch(path: String) = dao.touch(path)

    suspend fun setOverride(path: String, json: String?) = dao.setOverride(path, json)

    suspend fun modelCount(): Int = dao.getAllSync().size
}
