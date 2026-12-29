package com.local.llm.util

import android.content.Context
import android.os.Environment
import java.io.File
import java.util.Locale

object FileUtils {

    fun ensureModelDir(context: Context, customDir: String): File {
        val dir = if (customDir.isNotBlank()) {
            File(customDir)
        } else {
            val external = context.getExternalFilesDir(null)
            val base = external ?: File(context.filesDir, "external")
            File(base, "models")
        }
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("Cannot create model directory: ${dir.absolutePath}")
        }
        return dir
    }

    fun modelDir(context: Context): File = ensureModelDir(context, com.local.llm.di.ServiceLocator.prefs().storageDir)

    fun safeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringBefore('?')
        val cleaned = base.replace(Regex("[^A-Za-z0-9._\\-\\(\\)\\[\\]一-龥]"), "_")
        return cleaned.takeIf { it.endsWith(".gguf", ignoreCase = true) }
            ?: "${cleaned}.gguf"
    }

    fun readableSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var idx = 0
        while (value >= 1024 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return String.format(Locale.US, "%.2f %s", value, units[idx])
    }

    fun detectQuantization(fileName: String): String {
        val upper = fileName.uppercase(Locale.US)
        val patterns = listOf(
            "IQ4_XS", "IQ4_NL", "IQ3_XXS", "IQ3_XS", "IQ3_S", "IQ3_M",
            "IQ2_XXS", "IQ2_XS", "IQ2_S", "IQ2_M", "IQ1_S", "IQ1_M",
            "Q4_K_M", "Q4_K_S", "Q5_K_M", "Q5_K_S", "Q3_K_M", "Q3_K_S",
            "Q3_K_L", "Q6_K", "Q2_K", "Q8_0", "Q5_0", "Q5_1", "Q4_0",
            "Q4_1", "BF16", "F16", "F32"
        )
        for (p in patterns) {
            if (upper.contains(p)) return p
        }
        return "UNKNOWN"
    }

    fun deleteRecursive(file: File): Boolean {
        if (!file.exists()) return true
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteRecursive(it) }
        }
        return file.delete()
    }

    fun isExternalStorageAvailable(): Boolean =
        Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED
}
