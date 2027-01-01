package com.local.llm.server

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal HTTP/1.1 request as parsed by [SimpleHttpServer].
 * Only what the OpenAI-compatible API needs: method, path, query, headers, body.
 */
data class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray
) {
    fun header(name: String): String? = headers[name.lowercase()]

    fun bodyString(): String = String(body, Charsets.UTF_8)
}

/**
 * Tiny blocking HTTP/1.1 server built on [ServerSocket] (no third-party dependency).
 *
 * Design notes:
 * - One request per connection (`Connection: close`), which every OpenAI client
 *   (curl / httpx / OkHttp / official SDKs) handles correctly.
 * - Streaming responses use `Transfer-Encoding: chunked` so SSE can be flushed
 *   token by token without knowing the final length.
 * - Each accepted socket is handled on a cached daemon thread; the handler is
 *   responsible for serialising inference (the API layer queues requests).
 */
class SimpleHttpServer(
    private val port: Int,
    private val handler: (HttpRequest, ResponseWriter) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private var pool: ExecutorService? = null
    private var acceptThread: Thread? = null
    private val running = AtomicBoolean(false)

    /** Binds the port and starts accepting connections. Throws [IOException] on bind failure. */
    @Throws(IOException::class)
    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            // Bind the wildcard address directly. Using InetAddress.getByName("0.0.0.0")
            // here would go through the platform resolver / BlockGuard and throw
            // NetworkOnMainThreadException whenever the caller is on the main thread.
            socket.bind(InetSocketAddress(port), 64)
            serverSocket = socket
            val executor = Executors.newCachedThreadPool { r ->
                Thread(r, "localllm-http").apply { isDaemon = true }
            }
            pool = executor
            acceptThread = Thread({
                while (running.get()) {
                    try {
                        val client = socket.accept()
                        try {
                            executor.execute { handleClient(client) }
                        } catch (_: Exception) {
                            runCatching { client.close() }
                        }
                    } catch (_: SocketException) {
                        break
                    } catch (_: IOException) {
                        if (!running.get()) break
                    }
                }
            }, "localllm-accept").apply { isDaemon = true }
            acceptThread?.start()
        } catch (t: Throwable) {
            running.set(false)
            runCatching { serverSocket?.close() }
            serverSocket = null
            pool?.shutdownNow()
            pool = null
            throw if (t is IOException) t else IOException("${t.javaClass.simpleName}: ${t.message ?: "bind failed"}")
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool?.shutdownNow()
        pool = null
        acceptThread = null
    }

    private fun handleClient(socket: Socket) {
        var writer: ResponseWriter? = null
        try {
            socket.soTimeout = 60_000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val request = readRequest(input) ?: return
            val res = ResponseWriter(output)
            writer = res
            try {
                handler(request, res)
            } catch (t: Throwable) {
                if (!res.started) {
                    res.respondJson(
                        500,
                        """{"error":{"message":${jsonString(t.message ?: "internal error")},"type":"server_error","code":"internal_error"}}"""
                    )
                }
            }
            if (!res.started) {
                res.respondJson(500, """{"error":{"message":"no response","type":"server_error"}}""")
            }
            res.finish()
        } catch (_: IOException) {
            // Client disconnected / malformed request: nothing sensible to send.
        } catch (_: Throwable) {
        } finally {
            runCatching { writer?.finish() }
            runCatching { socket.close() }
        }
    }

    private fun readRequest(input: InputStream): HttpRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.trim().split(" ")
        if (parts.size < 2) return null
        val method = parts[0].uppercase()
        val target = parts[1]

        val headers = LinkedHashMap<String, String>()
        while (headers.size < 128) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }

        val body = readBody(input, headers)

        val qIdx = target.indexOf('?')
        val rawPath = if (qIdx >= 0) target.substring(0, qIdx) else target
        val rawQuery = if (qIdx >= 0) target.substring(qIdx + 1) else ""
        val path = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)
        return HttpRequest(method, path, parseQuery(rawQuery), headers, body)
    }

    private fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
        val te = headers["transfer-encoding"]?.lowercase() ?: ""
        if (te.contains("chunked")) {
            val out = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readLine(input) ?: break
                val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
                if (size <= 0) {
                    // Consume optional trailers until blank line.
                    while (true) {
                        val l = readLine(input) ?: break
                        if (l.isEmpty()) break
                    }
                    break
                }
                if (out.size() + size > MAX_BODY_BYTES) throw IOException("request body too large")
                val chunk = ByteArray(size)
                var read = 0
                while (read < size) {
                    val n = input.read(chunk, read, size - read)
                    if (n < 0) break
                    read += n
                }
                if (read > 0) out.write(chunk, 0, read)
                readLine(input) // CRLF after chunk data
            }
            return out.toByteArray()
        }
        val len = headers["content-length"]?.toLongOrNull() ?: 0L
        if (len <= 0L) return ByteArray(0)
        if (len > MAX_BODY_BYTES) throw IOException("request body too large")
        val body = ByteArray(len.toInt())
        var read = 0
        while (read < body.size) {
            val n = input.read(body, read, body.size - read)
            if (n < 0) break
            read += n
        }
        return if (read == body.size) body else body.copyOf(read)
    }

    private fun readLine(input: InputStream, max: Int = 16 * 1024): String? {
        val buf = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                buf.write(b)
                if (buf.size() > max) throw IOException("line too long")
            }
            b = input.read()
        }
        return String(buf.toByteArray(), Charsets.UTF_8)
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val k = runCatching {
                URLDecoder.decode(if (idx >= 0) pair.substring(0, idx) else pair, "UTF-8")
            }.getOrDefault(pair)
            val v = if (idx >= 0) {
                runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault("")
            } else ""
            out[k] = v
        }
        return out
    }

    companion object {
        const val MAX_BODY_BYTES: Long = 16L * 1024 * 1024

        fun jsonString(s: String): String {
            val sb = StringBuilder(s.length + 2)
            sb.append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else sb.append(ch)
                }
            }
            sb.append('"')
            return sb.toString()
        }
    }
}

/**
 * Writes an HTTP response, either fixed-length ([respond]) or chunked streaming
 * ([startStream] + [writeChunk] + [finish]).
 */
class ResponseWriter(private val out: OutputStream) {

    var started: Boolean = false
        private set

    private var streaming = false
    private var finished = false

    private companion object {
        const val COMMON_HEADERS =
            "Access-Control-Allow-Origin: *\r\n" +
                "Access-Control-Allow-Headers: Content-Type, Authorization, X-Requested-With\r\n" +
                "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
                "Connection: close\r\n"

        val CRLF = "\r\n".toByteArray(Charsets.US_ASCII)
    }

    /** Handles CORS preflight. */
    fun respondCors() {
        if (started) return
        started = true
        finished = true
        writeRaw("HTTP/1.1 204 No Content\r\n$COMMON_HEADERS\r\n".toByteArray(Charsets.US_ASCII))
        flushQuietly()
    }

    fun respond(
        status: Int,
        contentType: String,
        body: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        if (started) return
        started = true
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reasonPhrase(status)).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            extraHeaders.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
            append(COMMON_HEADERS)
            append("\r\n")
        }
        writeRaw(head.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) writeRaw(body)
        flushQuietly()
    }

    fun respondJson(status: Int, json: String) {
        respond(status, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
    }

    fun startStream(
        status: Int,
        contentType: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        if (started) return
        started = true
        streaming = true
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reasonPhrase(status)).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            extraHeaders.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
            append("Cache-Control: no-cache\r\n")
            append("X-Accel-Buffering: no\r\n")
            append("Transfer-Encoding: chunked\r\n")
            append(COMMON_HEADERS)
            append("\r\n")
        }
        writeRaw(head.toByteArray(Charsets.US_ASCII))
        flushQuietly()
    }

    /** Writes one chunk of a chunked body. Throws [IOException] if the client is gone. */
    @Throws(IOException::class)
    fun writeChunk(text: String) {
        if (!streaming || finished) return
        val data = text.toByteArray(Charsets.UTF_8)
        if (data.isEmpty()) return
        writeRaw(Integer.toHexString(data.size).toByteArray(Charsets.US_ASCII))
        writeRaw(CRLF)
        writeRaw(data)
        writeRaw(CRLF)
        out.flush()
    }

    fun finish() {
        if (finished) return
        finished = true
        if (streaming) {
            runCatching {
                writeRaw("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.flush()
            }
        }
    }

    private fun flushQuietly() {
        runCatching { out.flush() }
    }

    @Throws(IOException::class)
    private fun writeRaw(bytes: ByteArray) {
        out.write(bytes)
    }

    private fun reasonPhrase(status: Int): String = when (status) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        501 -> "Not Implemented"
        503 -> "Service Unavailable"
        else -> "OK"
    }
}
