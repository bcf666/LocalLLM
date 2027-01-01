package com.local.llm.ui.model

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.local.llm.engine.EngineState
import com.local.llm.engine.LlamaEngine
import com.local.llm.util.FileUtils
import com.local.llm.util.Formatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelDetailScreen(
    path: String,
    onBack: () -> Unit,
    onOpenModelParams: (String) -> Unit,
    onOpenChat: () -> Unit
) {
    val vm: ModelViewModel = viewModel(factory = ModelViewModel.factory())
    val models by vm.models.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val entity = models.firstOrNull { it.path == path }
    val isLoaded = LlamaEngine.currentPath == path

    LaunchedEffect(Unit) {
        vm.events.collect { if (it is ModelUiEvent.Toast) snackbar.showSnackbar(it.text) }
    }

    Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("模型详情") },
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
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (entity == null) {
                Text("模型记录不存在或已被删除")
                return@Column
            }
            Text(entity.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoRow("路径", entity.path)
                    InfoRow("大小", FileUtils.readableSize(entity.sizeBytes))
                    InfoRow("量化", entity.quantization)
                    InfoRow("来源", entity.source)
                    InfoRow("加入时间", Formatter.timestamp(entity.addedAt))
                    InfoRow("最后使用", if (entity.lastUsedAt > 0) Formatter.timestamp(entity.lastUsedAt) else "从未")
                    InfoRow("默认模型", if (entity.isDefault) "是" else "否")
                }
            }
            if (isLoaded) {
                val info = LlamaEngine.getInfo()
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("运行时信息", fontWeight = FontWeight.SemiBold)
                        InfoRow("n_ctx", "${info.nCtx}")
                        InfoRow("n_vocab", "${info.nVocab}")
                        InfoRow("n_layer", "${info.nLayer}")
                        InfoRow("量化类型", info.quantType)
                        InfoRow("GPU 卸载层数", "${info.gpuLayers}")
                        InfoRow("Chat Template", if (info.hasChatTemplate) "内置" else "通用回退")
                    }
                }
            }

            if (engine is EngineState.Loading) {
                Text("加载中，请稍候…", color = MaterialTheme.colorScheme.primary)
            }
            if (engine is EngineState.Error) {
                Text("错误：${(engine as EngineState.Error).message}",
                    color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isLoaded) {
                    Button(onClick = onOpenChat, modifier = Modifier.weight(1f)) { Text("进入对话") }
                    OutlinedButton(onClick = { vm.unload() }) { Text("卸载") }
                } else {
                    Button(
                        onClick = { vm.loadModel(entity) },
                        modifier = Modifier.weight(1f)
                    ) { Text("加载模型") }
                    OutlinedButton(
                        onClick = { vm.loadModel(entity, openChatOnSuccess = true) }
                    ) { Text("加载并对话") }
                }
            }
            OutlinedButton(
                onClick = { onOpenModelParams(entity.path) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("每模型参数覆盖") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.setDefault(entity) }, modifier = Modifier.weight(1f)) {
                    Text("设为默认")
                }
                OutlinedButton(onClick = { vm.delete(entity) }, modifier = Modifier.weight(1f)) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun InfoRow(key: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(key, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.35f))
        Text(value, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(0.65f))
    }
}
