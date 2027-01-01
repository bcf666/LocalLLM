package com.local.llm.ui.server

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.llm.di.ServiceLocator
import com.local.llm.engine.EffectTiming
import com.local.llm.engine.EngineState
import com.local.llm.engine.LlamaEngine
import com.local.llm.engine.RuntimeParams
import com.local.llm.server.LocalApiServer
import com.local.llm.server.LocalServerService
import com.local.llm.server.RequestLogEntry
import com.local.llm.ui.components.ParamGroup
import com.local.llm.ui.components.SwitchRow
import com.local.llm.ui.theme.Accent
import com.local.llm.ui.theme.Cyan
import com.local.llm.ui.theme.Danger
import com.local.llm.ui.theme.Success
import com.local.llm.ui.theme.Warning
import com.local.llm.util.Formatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = ServiceLocator.prefs()
    val status by LocalApiServer.status.collectAsStateWithLifecycle()
    val logs by LocalApiServer.logs.collectAsStateWithLifecycle()
    val engineState by LlamaEngine.state.collectAsStateWithLifecycle()
    val thinking by RuntimeParams.thinking.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var portText by remember { mutableStateOf(prefs.serverPort.toString()) }
    var selfTest by remember { mutableStateOf<SelfTestResult?>(null) }
    val loadedModel = (engineState as? EngineState.Loaded)?.let { File(it.path).name }
    val port = status.port
    // NetworkInterface enumeration touches the network stack, which throws
    // NetworkOnMainThreadException on the UI thread -> always resolve on IO.
    val lanIps by produceState(initialValue = emptyList<String>(), status.running, status.port) {
        value = if (status.running) {
            withContext(Dispatchers.IO) { runCatching { LocalApiServer.lanAddresses() }.getOrDefault(emptyList()) }
        } else {
            emptyList()
        }
    }
    val localUrl = "http://127.0.0.1:$port/v1"
    val lanUrls = lanIps.map { "http://$it:$port/v1" }
    val primaryHost = lanIps.firstOrNull() ?: "127.0.0.1"

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 授权与否不阻塞服务启动，仅影响状态栏通知可见性 */ }

    fun copy(text: String, label: String) {
        clipboard.setText(AnnotatedString(text))
        scope.launch { snackbar.showSnackbar("已复制$label") }
    }

    fun parsePort(): Int? = portText.toIntOrNull()?.takeIf { it in 1024..65535 }

    fun startServer(p: Int) {
        prefs.serverPort = p
        selfTest = null
        // Start the HTTP listener first (bind runs on LocalApiServer's background
        // thread) so the API works even if the foreground service is refused.
        LocalApiServer.start(p)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
        runCatching { LocalServerService.start(context, p) }
            .onFailure { t ->
                scope.launch {
                    snackbar.showSnackbar("前台保活服务启动失败：${t.javaClass.simpleName}，已改为应用内运行")
                }
            }
    }

    fun runSelfTest() {
        scope.launch {
            selfTest = SelfTestResult(false, "检测中…")
            val r = withContext(Dispatchers.IO) { selfTestHealth(port) }
            selfTest = r
            snackbar.showSnackbar(r.message)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("本地 API 服务") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatusCard(
                running = status.running,
                starting = status.starting,
                port = port,
                activeRequests = status.activeRequests,
                error = status.error,
                localUrl = localUrl,
                lanUrls = lanUrls,
                selfTest = selfTest,
                onCopy = { text, label -> copy(text, label) },
                onSelfTest = { runSelfTest() }
            )

            ParamGroup("服务开关") {
                SwitchRow(
                    title = "启用本地 API 服务",
                    description = "开启后由前台服务保持后台运行，关闭后立即停止监听",
                    checked = status.running || status.starting,
                    timing = EffectTiming.IMMEDIATE
                ) { enabled ->
                    if (enabled) {
                        val p = parsePort()
                        if (p == null) {
                            scope.launch { snackbar.showSnackbar("端口需为 1024-65535 之间的整数") }
                        } else {
                            startServer(p)
                        }
                    } else {
                        selfTest = null
                        LocalServerService.stop(context)
                        LocalApiServer.stop()
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { input -> portText = input.filter { it.isDigit() }.take(5) },
                        label = { Text("监听端口") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val p = parsePort()
                            if (p == null) {
                                scope.launch { snackbar.showSnackbar("端口需为 1024-65535 之间的整数") }
                            } else if (status.running) {
                                startServer(p)
                                scope.launch { snackbar.showSnackbar("已重启服务并切换到端口 $p") }
                            } else {
                                prefs.serverPort = p
                                scope.launch { snackbar.showSnackbar("端口已保存为 $p") }
                            }
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) { Text(if (status.running) "应用并重启" else "保存") }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (loadedModel != null) {
                        "当前模型：$loadedModel · 上下文 ${LlamaEngine.getInfo().nCtx}"
                    } else {
                        "当前未加载模型：服务可以启动，但推理请求会返回 503。请先到「模型」页加载 GGUF。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (loadedModel != null) MaterialTheme.colorScheme.onSurfaceVariant else Warning
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "默认思考强度：${thinking.label}（也可在请求中用 reasoning_effort 覆盖为 off / low / medium / high）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            ParamGroup("接口列表", "OpenAI 兼容；请求未传入的采样参数沿用应用当前设置") {
                EndpointRow("GET", "/health", "健康检查与模型状态")
                EndpointRow("GET", "/v1/models", "模型列表")
                EndpointRow("POST", "/v1/chat/completions", "对话补全，支持 stream 流式输出")
                EndpointRow("POST", "/v1/completions", "文本补全，支持 stream 流式输出")
            }

            ParamGroup("调用示例", "OpenAI SDK / ChatBox / Cherry Studio 等客户端均可使用，Base URL 填上方地址") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    SelectionContainer {
                        Text(
                            curlExample(primaryHost, port),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { copy(curlExample(primaryHost, port), "cURL 示例") },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("复制 cURL 示例") }
            }

            ParamGroup("请求日志", if (logs.isEmpty()) "暂无请求" else "最近 ${logs.size} 条，最新在上") {
                if (logs.isEmpty()) {
                    Text(
                        "发起请求后会在这里显示方法、状态码、耗时与 token 数",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { LocalApiServer.clearLogs() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) { Text("清空日志") }
                    }
                    logs.take(20).forEach { entry -> RequestLogRow(entry) }
                }
            }

            ParamGroup("使用提示") {
                Text(
                    "• 接口无鉴权，请仅在可信 Wi-Fi / 热点下使用，不要在公共网络开启。\n" +
                        "• 同一时间只处理一个推理请求，其余请求排队等待。\n" +
                        "• 应用退到后台时由前台服务保活，可在通知栏随时停止。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatusCard(
    running: Boolean,
    starting: Boolean,
    port: Int,
    activeRequests: Int,
    error: String?,
    localUrl: String,
    lanUrls: List<String>,
    selfTest: SelfTestResult?,
    onCopy: (String, String) -> Unit,
    onSelfTest: () -> Unit
) {
    val accent = when {
        running -> Success
        starting -> Warning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, if (running) Success.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(accent, CircleShape)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        running -> "服务运行中"
                        starting -> "正在启动…"
                        else -> "服务已停止"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                if (running) {
                    Text(
                        if (activeRequests > 0) "处理中 $activeRequests" else "端口 $port",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (activeRequests > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (running) {
                Text(
                    "OpenAI 兼容 Base URL（与手机同一 Wi-Fi 的设备可直接访问）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                if (lanUrls.isEmpty()) {
                    Text(
                        "未检测到局域网地址（当前未连接 Wi-Fi），可先使用本机地址",
                        style = MaterialTheme.typography.labelSmall,
                        color = Warning
                    )
                    Spacer(Modifier.height(4.dp))
                }
                lanUrls.forEachIndexed { index, url ->
                    UrlRow(if (index == 0) "局域网" else "局域网", url) { onCopy(url, "局域网地址") }
                }
                UrlRow("本机", localUrl) { onCopy(localUrl, "本机地址") }
            } else {
                Text(
                    "启用后，同一 Wi-Fi 下的电脑 / 其他设备即可通过 HTTP 调用手机上的本地模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (running) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onSelfTest,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("本机自检（GET /health）") }
            }
            if (selfTest != null) {
                Spacer(Modifier.height(6.dp))
                val color = if (selfTest.ok) Success else Danger
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = color.copy(alpha = 0.14f)
                ) {
                    Text(
                        selfTest.message,
                        color = color,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Danger.copy(alpha = 0.14f)
                ) {
                    Text(
                        error,
                        color = Danger,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun UrlRow(label: String, url: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(42.dp)
        )
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Text(
                url,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(
            onClick = onCopy,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
        ) { Text("复制") }
    }
}

@Composable
private fun EndpointRow(method: String, path: String, desc: String) {
    val color: Color = if (method == "GET") Cyan else Accent
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = RoundedCornerShape(6.dp), color = color.copy(alpha = 0.18f)) {
            Text(
                method,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(path, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RequestLogRow(entry: RequestLogEntry) {
    val ok = entry.status in 200..299
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                Formatter.clock(entry.time),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            Text(
                entry.method,
                style = MaterialTheme.typography.labelSmall,
                color = Accent,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.width(6.dp))
            Text(
                entry.path,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                entry.status.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (ok) Success else Danger,
                fontWeight = FontWeight.SemiBold
            )
        }
        val meta = buildString {
            append(entry.durationMs).append(" ms")
            if (entry.tokens > 0) append(" · ").append(entry.tokens).append(" tokens")
        }
        Text(
            meta,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (entry.preview.isNotBlank()) {
            Text(
                entry.preview.replace('\n', ' '),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun curlExample(host: String, port: Int): String =
    "curl http://$host:$port/v1/chat/completions \\\n" +
        "  -H \"Content-Type: application/json\" \\\n" +
        "  -d '{\n" +
        "    \"model\": \"local\",\n" +
        "    \"messages\": [{\"role\": \"user\", \"content\": \"你好，介绍一下你自己\"}],\n" +
        "    \"stream\": true\n" +
        "  }'"

/** 应用内自检结果：直接说明 HTTP 层是否可用。 */
private data class SelfTestResult(val ok: Boolean, val message: String)

/** 通过回环地址请求 /health，验证监听与响应是否正常（必须在 IO 线程调用）。 */
private fun selfTestHealth(port: Int): SelfTestResult {
    var conn: HttpURLConnection? = null
    return try {
        conn = (URL("http://127.0.0.1:$port/health").openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 4000
            requestMethod = "GET"
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val snippet = body.replace('\n', ' ').take(160)
        if (code == 200) {
            SelfTestResult(true, "自检通过：HTTP $code $snippet")
        } else {
            SelfTestResult(false, "自检失败：HTTP $code $snippet")
        }
    } catch (t: Throwable) {
        SelfTestResult(false, "自检失败：${t.javaClass.simpleName}: ${t.message ?: "无法连接 127.0.0.1:$port"}")
    } finally {
        runCatching { conn?.disconnect() }
    }
}
