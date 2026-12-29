package com.local.llm.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatter {

    private val dateTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    private val timeOnly = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun timestamp(ms: Long): String = dateTime.format(Date(ms))
    fun clock(ms: Long): String = timeOnly.format(Date(ms))

    /** Rough token estimate used offline for the token counter (no inference logic in Kotlin). */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code >= 0x4E00 && ch.code <= 0x9FFF) cjk++ else other++
        }
        return ((cjk * 1.4) + (other / 3.6)).toInt().coerceAtLeast(1)
    }

    fun percent(done: Long, total: Long): Int {
        if (total <= 0) return 0
        return ((done.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }
}
