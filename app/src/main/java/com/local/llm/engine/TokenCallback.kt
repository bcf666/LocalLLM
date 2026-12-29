package com.local.llm.engine

/**
 * Streaming bridge called from the native generation thread (JVM thread is attached before use).
 * [onDone] reason is one of: "eos", "stop", "stopped", "error", "done".
 */
interface TokenCallback {
    fun onToken(text: String)
    fun onDone(reason: String)
}
