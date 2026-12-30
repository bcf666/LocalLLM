package com.local.llm.util

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records uncaught Java/native-abort diagnostics to filesDir/crash-last.log so
 * runtime failures can be inspected from Settings instead of vanishing with the process.
 */
object CrashHandler {

    private const val FILE_NAME = "crash-last.log"

    fun install(context: Context) {
        if (Thread.getDefaultUncaughtExceptionHandler() is Handler) return
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, previous))
    }

    fun readLastCrash(context: Context): String =
        runCatching { File(context.filesDir, FILE_NAME).readText() }.getOrDefault("")

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }

    private class Handler(
        private val context: Context,
        private val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            runCatching {
                val sb = StringBuilder()
                sb.append("Time: ")
                    .append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
                    .append("\nThread: ").append(thread.name).append("\n")
                var t: Throwable? = error
                while (t != null) {
                    sb.append(t.javaClass.name).append(": ").append(t.message).append('\n')
                    t.stackTrace.take(24).forEach { sb.append("\tat ").append(it).append('\n') }
                    t = t.cause
                }
                File(context.filesDir, FILE_NAME).writeText(sb.toString())
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
