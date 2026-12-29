package com.local.llm.ui.model

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.local.llm.data.entity.ModelEntity
import com.local.llm.engine.LlamaEngine
import com.local.llm.engine.EngineState
import com.local.llm.ui.components.DropdownRow
import com.local.llm.ui.theme.AccentSoft
import com.local.llm.ui.theme.Success
import com.local.llm.ui.theme.Warning
import com.local.llm.util.FileUtils
import com.local.llm.util.Formatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelListScreen(
    onOpenDownload: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
    onOpenChat: () -> Unit,
    onOpenBackendInfo: () -> Unit
) {
    val vm: ModelViewModel = viewModel(factory = ModelViewModel.factory())
    val models by vm.models.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var query by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("auto") }
    var menuTarget by remember { mutableStateOf<ModelEntity?>(null) }
    var renameTarget by remember { mutableStateOf<ModelEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ModelEntity?>(null) }

    LaunchedEffect(Unit) {
        vm.events.collect { ev ->
            if (ev is ModelUiEvent.Toast) snackbar.showSnackbar(ev.text)
            else if (ev is ModelUiEvent.OpenChat) onOpenChat()
        }
    }

    val filtered = models.filter {
        it.name.contains(query, ignoreCase = true) || it.quantization.contains(query, ignoreCase = true)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("模型管理") },
                actions = {
                    IconButton(onClick = onOpenBackendInfo) {
                        Icon(Icons.Default.Download, contentDescription = "后端信息")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            FloatingActionButton(onClick = { onOpenDownload(source) }) {
                Icon(Icons.Default.Add, contentDescription = "下载或导入模型")
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索本地模型") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                DropdownRow(
                    title = "默认下载源",
                    options = listOf(
                        "auto" to "自动（探测最快）",
                        "hf" to "HuggingFace 直连",
                        "mirror" to "hf-mirror.com 镜像",
                        "modelscope" to "魔搭 ModelScope"
                    ),
                    selectedKey = source,
                    timing = com.local.llm.engine.EffectTiming.IMMEDIATE
                ) {
                    source = it
                    com.local.llm.di.ServiceLocator.prefs().defaultSource = it
                }
            }

            if (vm.backendInfo().gpuCrashed) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    colors = CardDefaults.cardColors(containerColor = Warning.copy(alpha = 0.16f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "GPU/Vulkan 曾发生崩溃，已锁定 CPU 模式",
                            color = Warning,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.resetGpuCrashFlag() }) { Text("重置") }
                    }
                }
            }

            if (engine is EngineState.Loading) {
                Text(
                    "正在加载模型 ${(engine as EngineState.Loading).path.substringAfterLast('/')} …",
                    color = AccentSoft,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (engine is EngineState.Error) {
                Text(
                    "加载错误：${(engine as EngineState.Error).message}",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp, 4.dp, 12.dp, 80.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (filtered.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            Text("暂无 GGUF 模型，点击右下角下载或导入",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                items(filtered, key = { it.path }) { item ->
                    val isLoaded = LlamaEngine.currentPath == item.path
                    ModelCard(
                        entity = item,
                        isLoaded = isLoaded,
                        onClick = { onOpenDetail(item.path) },
                        onLoad = { vm.loadModel(item) },
                        onMore = { menuTarget = item }
                    )
                }
            }
        }
    }

    menuTarget?.let { target ->
        DropdownMenu(expanded = true, onDismissRequest = { menuTarget = null }) {
            DropdownMenuItem(
                text = { Text("加载模型") },
                onClick = { vm.loadModel(target); menuTarget = null }
            )
            DropdownMenuItem(
                text = { Text("加载并进入对话") },
                onClick = { vm.loadModel(target, openChatOnSuccess = true); menuTarget = null }
            )
            DropdownMenuItem(
                text = { Text("设为默认") },
                onClick = { vm.setDefault(target); menuTarget = null }
            )
            DropdownMenuItem(
                text = { Text("重命名") },
                onClick = {
                    renameTarget = target
                    renameText = target.name
                    menuTarget = null
                }
            )
            DropdownMenuItem(
                text = { Text("查看详情") },
                onClick = { onOpenDetail(target.path); menuTarget = null }
            )
            DropdownMenuItem(
                text = { Text("删除模型文件") },
                onClick = { deleteTarget = target; menuTarget = null }
            )
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名模型") },
            text = {
                OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true)
            },
            confirmButton = {
                Button(onClick = {
                    if (renameText.isNotBlank()) vm.rename(target, renameText)
                    renameTarget = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除模型") },
            text = { Text("确定删除「${target.name}」及其本地文件？此操作不可撤销。") },
            confirmButton = {
                Button(onClick = { vm.delete(target); deleteTarget = null }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun ModelCard(
    entity: ModelEntity,
    isLoaded: Boolean,
    onClick: () -> Unit,
    onLoad: () -> Unit,
    onMore: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(entity.name, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, style = MaterialTheme.typography.titleMedium)
                    if (entity.isDefault) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Star, contentDescription = "默认",
                            tint = Warning, modifier = Modifier.height(16.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tag(entity.quantization, if (isLoaded) Success else AccentSoft)
                    Tag(entity.source.uppercase(), MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(FileUtils.readableSize(entity.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "最后使用：${if (entity.lastUsedAt > 0) Formatter.timestamp(entity.lastUsedAt) else "从未"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onLoad) {
                Icon(Icons.Default.PlayArrow, contentDescription = "加载")
            }
            Box {
                IconButton(onClick = onMore) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多")
                }
            }
        }
    }
}

@Composable
private fun Tag(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .tintedBackground(alpha = 0.14f, color = color)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

private fun Modifier.tintedBackground(alpha: Float, color: androidx.compose.ui.graphics.Color) =
    this.then(background(color.copy(alpha = alpha), RoundedCornerShape(4.dp)))
