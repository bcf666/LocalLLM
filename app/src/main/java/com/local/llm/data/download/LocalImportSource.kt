package com.local.llm.data.download

import android.content.Context
import android.net.Uri
import com.local.llm.data.repo.ModelRepository
import com.local.llm.util.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class LocalImportSource(
    private val context: Context,
    private val repository: ModelRepository
) {
    /** Verifies the GGUF magic header before copying into the models directory. */
    suspend fun import(
        uri: Uri,
        onProgress: (done: Long, total: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val header = ByteArray(4)
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "无法读取所选文件" }
                val read = input.read(header)
                check(read == 4 && header.contentEquals("GGUF".toByteArray(Charsets.US_ASCII))) {
                    "不是有效的 GGUF 模型文件（缺少 GGUF 文件头）"
                }
            }
            val file = repository.importFromUri(uri, onProgress)
            Result.success(file)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun targetFile(displayName: String): File =
        File(FileUtils.modelDir(context), FileUtils.safeFileName(displayName))
}
