package com.local.llm.server

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class ServerStatus(
    val running: Boolean = false,
    val port: Int = 8081,
    val error: String? = null,
    val startedAt: Long = 0L,
    val activeRequests: Int = 0
)

data class RequestLogEntry(
    val id: Long,
    val time: Long,
    val method: String,
    val path: String,
    val status: Int,
    val durationMs: Long,
    val tokens: Int,
    val preview: String
)

/**
 * Process-wide lifecycle owner for the local OpenAI-compatible API server.
 * Started/stopped by [LocalServerService] (foreground service keeps the process
 * alive while the API is enabled).
 */
object LocalApiServer {

    private const val MAX_LOGS = 100

    private val _status = MutableStateFlow(ServerStatus())
    val status = _status.asStateFlow()

    private val _logs = MutableStateFlow<List<RequestLogEntry>>(emptyList())
    val logs = _logs.asStateFlow()

    private val api = OpenAiApi()
    private var server: SimpleHttpServer? = null
    private val logSeq = AtomicLong(0)
    private val active = AtomicInteger(0)

    val isRunning: Boolean get() = _status.value.running

    @Synchronized
    fun start(port: Int) {
        val p = port.coerceIn(1024, 65535)
        if (_status.value.running && _status.value.port == p && server != null) return
        stopLocked()
        active.set(0)
        try {
            val s = SimpleHttpServer(p) { req, res -> handle(req, res) }
            s.start()
            server = s
            _status.value = ServerStatus(
                running = true,
                port = p,
                error = null,
                startedAt = System.currentTimeMillis(),
                activeRequests = 0
            )
        } catch (t: Throwable) {
            server = null
            _status.value = ServerStatus(
                running = false,
                port = p,
                error = describeBindError(p, t)
            )
        }
    }

    @Synchronized
    fun stop() {
        stopLocked()
        _status.value = ServerStatus(running = false, port = _status.value.port, error = null)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    private fun stopLocked() {
        runCatching { server?.stop() }
        server = null
    }

    private fun handle(req: HttpRequest, res: ResponseWriter) {
        val startedAt = SystemClock.elapsedRealtime()
        val id = logSeq.incrementAndGet()
        var status = 500
        var tokens = 0
        var preview = ""
        val current = active.incrementAndGet()
        _status.value = _status.value.copy(activeRequests = current)
        try {
            val result = api.handle(req, res)
            status = result.status
            tokens = result.tokens
            preview = result.preview
        } catch (e: ApiException) {
            status = e.status
            preview = e.message ?: ""
            if (!res.started) {
                res.respondJson(e.status, errorJson(e.message ?: "", e.type, e.code))
            }
        } catch (t: Throwable) {
            status = 500
            preview = t.message ?: t.javaClass.simpleName
            if (!res.started) {
                res.respondJson(
                    500,
                    errorJson("服务器内部错误：${t.message ?: t.javaClass.simpleName}", "server_error", "internal_error")
                )
            }
        } finally {
            val duration = SystemClock.elapsedRealtime() - startedAt
            appendLog(
                RequestLogEntry(
                    id = id,
                    time = System.currentTimeMillis(),
                    method = req.method,
                    path = req.path,
                    status = status,
                    durationMs = duration,
                    tokens = tokens,
                    preview = preview.take(120)
                )
            )
            val left = active.decrementAndGet().coerceAtLeast(0)
            _status.value = _status.value.copy(activeRequests = left)
            runCatching { res.finish() }
        }
    }

    private fun appendLog(entry: RequestLogEntry) {
        _logs.value = (listOf(entry) + _logs.value).take(MAX_LOGS)
    }

    /** IPv4 LAN addresses (Wi-Fi / hotspot / ethernet), cellular and VPN interfaces are skipped. */
    fun lanAddresses(): List<String> {
        val result = mutableListOf<String>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (ni in Collections.list(ifaces)) {
                if (!ni.isUp || ni.isLoopback) continue
                val name = ni.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("dummy") ||
                    name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("p2p")
                ) continue
                for (addr in Collections.list(ni.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        if (!result.contains(host)) result.add(host)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun describeBindError(port: Int, t: Throwable): String {
        val msg = t.message ?: t.javaClass.simpleName
        return when {
            msg.contains("EADDRINUSE", true) || msg.contains("Address already in use", true) ->
                "端口 $port 已被占用，请更换端口"
            msg.contains("EACCES", true) || msg.contains("Permission denied", true) ->
                "端口 $port 无权限绑定，请改用 1024 以上端口"
            else -> "启动失败：$msg"
        }
    }

    private fun errorJson(message: String, type: String, code: String?): String =
        JSONObject().apply {
            put("error", JSONObject().apply {
                put("message", message)
                put("type", type)
                if (code != null) put("code", code)
            })
        }.toString()
}
