package com.local.llm.ui.settings

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.local.llm.di.ServiceLocator
import com.local.llm.engine.EffectTiming
import com.local.llm.server.LocalApiServer
import com.local.llm.ui.components.DropdownRow
import com.local.llm.ui.components.ParamGroup
import com.local.llm.ui.components.SwitchRow
import com.local.llm.util.CrashHandler
import com.local.llm.util.FileUtils
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onOpenGlobalParams: () -> Unit,
    onOpenBackendInfo: () -> Unit,
    onOpenServer: () -> Unit = {}
) {
    val prefs = ServiceLocator.prefs()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val serverStatus by LocalApiServer.status.collectAsStateWithLifecycle()
    val defaultDir = remember { FileUtils.modelDir(context).absolutePath }
    var storagePath by remember { mutableStateOf(prefs.storageDir.ifBlank { defaultDir }) }
    var source by remember { mutableStateOf(prefs.defaultSource) }
    var logEnabled by remember { mutableStateOf(prefs.logEnabled) }
    var cellular by remember { mutableStateOf(prefs.allowCellularDownload) }
    var crashLogDialog by remember { mutableStateOf(false) }
    var crashLog by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        ServiceLocator.models().scanLocalModels()
    }

    Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("设置") }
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
            ParamGroup("下载与存储") {
                DropdownRow(
                    title = "默认下载源",
                    options = listOf(
                        "auto" to "自动（探测最快并记住成功源）",
                        "hf" to "HuggingFace 直连",
                        "mirror" to "hf-mirror.com 镜像",
                        "modelscope" to "魔搭 ModelScope"
                    ),
                    selectedKey = source,
                    timing = EffectTiming.IMMEDIATE
                ) {
                    source = it
                    prefs.defaultSource = it
                }
                Text("上次成功源：${prefs.lastSuccessfulSource.uppercase()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = storagePath,
                    onValueChange = { storagePath = it },
                    label = { Text("模型存储路径（留空使用应用私有目录）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val ok = runCatching {
                            FileUtils.ensureModelDir(context, storagePath.trim())
                            prefs.storageDir = storagePath.trim()
                            scope.launch { ServiceLocator.models().scanLocalModels() }
                        }.isSuccess
                        scope.launch {
                            snackbar.showSnackbar(if (ok) "存储路径已更新" else "路径不可写，请重新选择")
                        }
                    }) { Text("应用路径") }
                    OutlinedButton(onClick = { storagePath = defaultDir }) { Text("恢复默认") }
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow("允许移动网络下载", "关闭时下载任务等待 Wi-Fi", cellular,
                    EffectTiming.IMMEDIATE) {
                    cellular = it
                    prefs.allowCellularDownload = it
                }
            }

            ParamGroup(
                "本地 API 服务",
                "把本机加载的 GGUF 模型通过 OpenAI 兼容接口（/v1/chat/completions 等）共享给同一 Wi-Fi 下的设备"
            ) {
                Text(
                    if (serverStatus.running) "运行中 · http://127.0.0.1:${serverStatus.port}/v1"
                    else "已停止",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (serverStatus.running) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenServer, modifier = Modifier.fillMaxWidth()) {
                    Text("本地 API 服务设置（开关 / 端口 / 日志）")
                }
            }

            ParamGroup("推理与调试") {
                SwitchRow("原生日志开关", "输出 llama.cpp 日志到 Logcat（需重新加载模型）",
                    logEnabled, EffectTiming.NEXT_LOAD) {
                    logEnabled = it
                    prefs.logEnabled = it
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = onOpenGlobalParams, modifier = Modifier.fillMaxWidth()) {
                    Text("全局默认参数")
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = onOpenBackendInfo, modifier = Modifier.fillMaxWidth()) {
                    Text("后端信息（CPU / Vulkan / GPU）")
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        crashLog = CrashHandler.readLastCrash(context)
                        crashLogDialog = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("查看最近崩溃日志") }
            }

            ParamGroup("GPU 崩溃恢复") {
                Text(
                    "若 Vulkan 驱动导致崩溃，应用会持久化崩溃标记并自动改用 CPU。确认驱动已修复后可重置标记。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        ServiceLocator.backend().resetGpuCrashFlag()
                        scope.launch { snackbar.showSnackbar("GPU 崩溃标记已重置") }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("重置 GPU 崩溃标记") }
            }
        }
    }
    if (crashLogDialog) {
        AlertDialog(
            onDismissRequest = { crashLogDialog = false },
            title = { Text("最近崩溃日志") },
            text = {
                SelectionContainer {
                    Text(
                        crashLog.ifBlank { "暂无崩溃记录" },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 18
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    CrashHandler.clear(context)
                    crashLogDialog = false
                }) { Text("清空并关闭") }
            },
            dismissButton = {
                TextButton(onClick = { crashLogDialog = false }) { Text("关闭") }
            }
        )
    }
}
