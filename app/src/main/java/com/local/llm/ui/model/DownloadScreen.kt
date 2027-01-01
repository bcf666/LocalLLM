package com.local.llm.ui.model

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.local.llm.data.download.DownloadStatus
import com.local.llm.data.download.DownloadTask
import com.local.llm.data.download.GgufFile
import com.local.llm.data.download.RepoItem
import com.local.llm.data.download.SourceKind
import com.local.llm.di.ServiceLocator
import com.local.llm.ui.theme.Success
import com.local.llm.ui.theme.Warning
import com.local.llm.util.FileUtils
import com.local.llm.util.Formatter
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(
    initialSource: String,
    onBack: () -> Unit
) {
    val vm: DownloadViewModel = viewModel(factory = DownloadViewModel.factory())
    val ui by vm.ui.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var tab by remember {
        mutableStateOf(if (initialSource == "modelscope") 1 else 0)
    }
    var hfMirror by remember { mutableStateOf(initialSource == "mirror") }

    val pickGguf = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.grantUriPermission(
                    context.packageName,
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            vm.importUri(uri)
        }
    }

    LaunchedEffect(Unit) { vm.probeSources() }
    LaunchedEffect(ui.importMessage) {
        ui.importMessage?.let { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(ui.error) {
        ui.error?.let { snackbar.showSnackbar(it) }
    }

    Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("下载 / 导入模型") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { vm.probeSources() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "探测下载源")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(
                selectedTabIndex = tab,
                containerColor = MaterialTheme.colorScheme.background
            ) {
                Tab(selected = tab == 0, onClick = { tab = 0 }) { Text("HuggingFace") }
                Tab(selected = tab == 1, onClick = { tab = 1 }) { Text("魔搭") }
                Tab(selected = tab == 2, onClick = { tab = 2 }) { Text("本地导入") }
            }

            if (ui.probes.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ui.probes.forEach { p ->
                        val c = if (p.reachable) Success else Warning
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = c.copy(alpha = 0.14f)
                        ) {
                            Text(
                                "${p.source.label}  ${if (p.reachable) "${p.latencyMs}ms" else "不可达"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = c,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            if (tab == 0) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("线路：", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = !hfMirror,
                        onClick = { hfMirror = false },
                        label = { Text("直连") }
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = hfMirror,
                        onClick = { hfMirror = true },
                        label = { Text("hf-mirror 镜像") }
                    )
                }
                RemoteSearchPane(
                    ui = ui,
                    onQueryChange = { vm.setQuery(it) },
                    onSearch = { vm.search(if (hfMirror) SourceKind.MIRROR else SourceKind.HF) },
                    onSelectRepo = { vm.listFiles(if (hfMirror) SourceKind.MIRROR else SourceKind.HF, it) },
                    onClearRepo = { vm.clearSelectedRepo() },
                    onDownload = { vm.enqueueDownload(it, if (hfMirror) SourceKind.MIRROR else SourceKind.HF) }
                )
            } else if (tab == 1) {
                RemoteSearchPane(
                    ui = ui,
                    onQueryChange = { vm.setQuery(it) },
                    onSearch = { vm.search(SourceKind.MODELSCOPE) },
                    onSelectRepo = { vm.listFiles(SourceKind.MODELSCOPE, it) },
                    onClearRepo = { vm.clearSelectedRepo() },
                    onDownload = { vm.enqueueDownload(it, SourceKind.MODELSCOPE) }
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("从本地文件选择器导入 GGUF 模型，自动校验文件头并复制到模型目录。")
                    Button(onClick = {
                        pickGguf.launch(arrayOf("*/*", "application/octet-stream"))
                    }) { Text("选择 GGUF 文件") }
                    if (ui.importMessage != null) {
                        LinearProgressIndicator(
                            progress = { ui.importProgress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Bottom download queue
            Surface(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("下载队列", fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f))
                        Text("并发上限 2", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { vm.clearFinished() }) { Text("清理") }
                    }
                    if (ServiceLocator.network().isCellular && !ServiceLocator.prefs().allowCellularDownload) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("当前使用移动网络", color = Warning,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.allowCellular() }) { Text("允许移动网络下载") }
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.height(180.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (downloads.isEmpty()) {
                            item {
                                Text("暂无任务", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        items(downloads, key = { it.id }) { task ->
                            DownloadTaskRow(
                                task = task,
                                onRetry = { vm.retry(task) },
                                onCancel = { vm.cancel(task) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteSearchPane(
    ui: DownloadUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelectRepo: (RepoItem) -> Unit,
    onClearRepo: () -> Unit,
    onDownload: (GgufFile) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = ui.query,
                onValueChange = onQueryChange,
                placeholder = { Text("搜索 GGUF 模型，如 Qwen2.5-0.5B-Instruct-GGUF") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = onSearch, shape = RoundedCornerShape(14.dp)) { Text("搜索") }
        }
        if (ui.searching || ui.loadingFiles) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp, 8.dp, 0.dp, 8.dp)
        ) {
            if (ui.selectedRepo == null) {
                items(ui.repos, key = { it.id }) { repo ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onSelectRepo(repo) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Text(repo.id, fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.titleSmall)
                            Text(repo.description.take(100),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2)
                            Spacer(Modifier.height(4.dp))
                            Text("下载量 ${repo.downloads}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            } else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("文件：${ui.selectedRepo.id}", fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onClearRepo) { Text("返回仓库列表") }
                    }
                }
                items(ui.files, key = { it.path }) { file ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(file.name, style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium)
                                Text(
                                    if (file.sizeBytes > 0) FileUtils.readableSize(file.sizeBytes) else "大小未知",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDownload(file) }) {
                                Icon(Icons.Default.Download, contentDescription = "下载")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTask,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(task.fileName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                statusLabel(task.status),
                style = MaterialTheme.typography.labelSmall,
                color = when (task.status) {
                    DownloadStatus.DONE -> Success
                    DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                    DownloadStatus.WAITING_WIFI -> Warning
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f)
            )
            Text("${task.progress}%", style = MaterialTheme.typography.labelSmall)
            if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED ||
                task.status == DownloadStatus.WAITING_WIFI) {
                TextButton(onClick = onCancel) { Text("取消") }
            }
            if (task.status == DownloadStatus.FAILED) {
                TextButton(onClick = onRetry) { Text("重试") }
            }
        }
        if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED) {
            LinearProgressIndicator(
                progress = { task.progress / 100f },
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
            )
        }
        if (task.error != null) {
            Text(task.error, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error, maxLines = 2)
        }
    }
}

private fun statusLabel(status: DownloadStatus): String = when (status) {
    DownloadStatus.QUEUED -> "排队中"
    DownloadStatus.WAITING_WIFI -> "等待 Wi-Fi"
    DownloadStatus.DOWNLOADING -> "下载中"
    DownloadStatus.DONE -> "完成"
    DownloadStatus.FAILED -> "失败"
    DownloadStatus.CANCELLED -> "已取消"
}
