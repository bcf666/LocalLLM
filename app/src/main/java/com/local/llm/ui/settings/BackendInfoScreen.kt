package com.local.llm.ui.settings

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.local.llm.di.ServiceLocator
import com.local.llm.engine.LlamaEngine
import com.local.llm.ui.components.ParamGroup
import com.local.llm.ui.theme.Danger
import com.local.llm.ui.theme.Success
import com.local.llm.ui.theme.Warning
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackendInfoScreen(onBack: () -> Unit) {
    val info = remember { ServiceLocator.backend().probe() }
    val loaded = LlamaEngine.isLoaded
    val currentInfo = if (loaded) LlamaEngine.getInfo() else null
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("后端信息") },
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
            ParamGroup("运行时后端") {
                StatusRow("CPU 后端", info.cpu)
                StatusRow("Vulkan GPU", info.vulkan && !info.gpuCrashed)
                InfoRow("GPU 设备名", info.gpuName.ifBlank { "未检测到" })
                InfoRow("最大设备数", "${info.maxDevices}")
                InfoRow("mmap 支持", "${info.supportsMmap}")
                InfoRow("mlock 支持", "${info.supportsMlock}")
                InfoRow("GPU 崩溃标记", if (info.gpuCrashed) "已标记（锁定 CPU）" else "无")
                InfoRow("当前卸载层数", "${currentInfo?.gpuLayers ?: 0}")
            }
            if (info.vulkanDiag.isNotBlank()) {
                ParamGroup("Vulkan 探测诊断") {
                    Text(info.vulkanDiag,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (info.lastError.isNotBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = Danger.copy(alpha = 0.14f))) {
                    Text("最近原生错误：${info.lastError}",
                        color = Danger,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp))
                }
            }
            ParamGroup("llama.cpp 系统信息") {
                Text(info.systemInfo.ifBlank { "无" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (info.gpuCrashed) {
                Button(
                    onClick = {
                        ServiceLocator.backend().resetGpuCrashFlag()
                        scope.launch { snackbar.showSnackbar("已重置 GPU 崩溃标记") }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("重置 GPU 崩溃标记") }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, available: Boolean) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(if (available) "可用" else "不可用",
            color = if (available) Success else Warning,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.4f))
        Text(value, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(0.6f))
    }
    Spacer(Modifier.height(2.dp))
}
