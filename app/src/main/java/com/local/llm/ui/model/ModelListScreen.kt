package com.local.llm.ui.model

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.local.llm.data.entity.ModelEntity
import com.local.llm.engine.EngineState
import com.local.llm.engine.LlamaEngine
import com.local.llm.ui.components.DropdownRow
import com.local.llm.ui.theme.BrandGradientVivid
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
    val backend = remember { vm.backendInfo() }

    LaunchedEffect(Unit) {
        vm.events.collect { ev ->
            if (ev is ModelUiEvent.Toast) snackbar.showSnackbar(ev.text)
            else if (ev is ModelUiEvent.OpenChat) onOpenChat()
        }
    }

    val filtered = models.filter {
        it.name.contains(query, ignoreCase = true) || it.quantization.contains(query, ignoreCase = true)
    }
    val totalBytes = models.sumOf { it.sizeBytes }
    val loadedName = LlamaEngine.currentPath?.substringAfterLast('/')

    Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("模型") },
                actions = {
                    TextButton(onClick = onOpenBackendInfo) {
                        Text("后端信息", style = MaterialTheme.typography.labelMedium)
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onOpenDownload(source) },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("下载 / 导入") },
                shape = RoundedCornerShape(18.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                HeroCard(
                    modelCount = models.size,
                    totalBytes = totalBytes,
                    loadedName = loadedName,
                    gpuAvailable = backend.vulkan && !backend.gpuCrashed
                )
            }

            if (vm.backendInfo().gpuCrashed) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Warning.copy(alpha = 0.14f))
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
            }

            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("搜索本地模型 / 量化") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Search, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "清空")
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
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
                }
            }

            if (engine is EngineState.Loading) {
                item {
                    val path = (engine as EngineState.Loading).path
                    Text(
                        "正在加载模型 ${path.substringAfterLast('/')} …",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (engine is EngineState.Error) {
                item {
                    Text(
                        "加载错误：${(engine as EngineState.Error).message}",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyModels()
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
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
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
private fun HeroCard(
    modelCount: Int,
    totalBytes: Long,
    loadedName: String?,
    gpuAvailable: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(BrandGradientVivid))
            .padding(18.dp)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "本地推理引擎",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        "完全离线 · llama.cpp + Vulkan",
                        color = Color.White.copy(alpha = 0.78f),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.18f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (gpuAvailable) Color(0xFF7CF5C0) else Color(0xFFFFCF7A))
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (gpuAvailable) "GPU 加速" else "CPU 模式",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                HeroStat("模型数量", "$modelCount")
                HeroStat("本地占用", FileUtils.readableSize(totalBytes))
                HeroStat("当前模型", loadedName ?: "未加载", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            value,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            label,
            color = Color.White.copy(alpha = 0.72f),
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun EmptyModels() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text("还没有本地模型", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            "点击右下角按钮搜索下载，或从本地导入 GGUF 文件",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = if (isLoaded) androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        ) else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 量化徽标
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(BrandGradientVivid)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    entity.quantization.take(6).ifBlank { "GG" },
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        entity.name,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (entity.isDefault) {
                        Spacer(Modifier.width(5.dp))
                        Icon(Icons.Rounded.Star, contentDescription = "默认",
                            tint = Warning, modifier = Modifier.size(15.dp))
                    }
                }
                Spacer(Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isLoaded) {
                        Tag("运行中", Success)
                    }
                    Tag(entity.source.uppercase(), MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        FileUtils.readableSize(entity.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    "最后使用：${if (entity.lastUsedAt > 0) Formatter.timestamp(entity.lastUsedAt) else "从未"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            if (isLoaded) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Success.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = "已加载",
                        tint = Success, modifier = Modifier.size(19.dp))
                }
            } else {
                FilledTonalIconButton(
                    onClick = onLoad,
                    modifier = Modifier.size(36.dp),
                    shape = CircleShape
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "加载",
                        modifier = Modifier.size(20.dp))
                }
            }
            IconButton(onClick = onMore, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "更多",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}
