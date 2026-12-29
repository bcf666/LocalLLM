package com.local.llm.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.local.llm.engine.EngineState
import com.local.llm.engine.LlamaEngine
import com.local.llm.util.Formatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onOpenModels: () -> Unit,
    onOpenParams: () -> Unit
) {
    val vm: ChatViewModel = viewModel(factory = ChatViewModel.factory())
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val generating by vm.isGenerating.collectAsStateWithLifecycle()
    val partial by vm.partialText.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val engineState by LlamaEngine.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val listState = rememberLazyListState()

    var input by remember { mutableStateOf("") }
    var showConversations by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var deleteTargetId by remember { mutableStateOf<String?>(null) }

    val activeConv = conversations.firstOrNull { it.id == activeId }
    val (usedTokens, ctxSize) = vm.contextTokens()

    LaunchedEffect(Unit) {
        vm.events.collect { if (it is ChatEvent.Toast) snackbar.showSnackbar(it.text) }
    }
    LaunchedEffect(messages.size, partial) {
        if (messages.isNotEmpty() || partial.isNotEmpty()) {
            listState.animateScrollToItem(maxOf(0, messages.size))
        }
    }
    LaunchedEffect(error) {
        error?.let { snackbar.showSnackbar(it) }
    }

    fun copyText(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("LocalLLM", text))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(activeConv?.title ?: "对话", maxLines = 1,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold)
                        Text(
                            "上下文约 $usedTokens / $ctxSize tokens" +
                                if (LlamaEngine.currentPath != null)
                                    " · ${LlamaEngine.currentPath!!.substringAfterLast('/')}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showConversations = true }) {
                        Icon(Icons.Default.List, contentDescription = "会话列表")
                    }
                    IconButton(onClick = { vm.newConversation() }) {
                        Icon(Icons.Default.Add, contentDescription = "新对话")
                    }
                    IconButton(onClick = {
                        renameText = activeConv?.title ?: "新对话"
                        renameDialog = true
                    }) {
                        Icon(Icons.Default.Edit, contentDescription = "重命名")
                    }
                    IconButton(onClick = { vm.regenerate() }, enabled = !generating && LlamaEngine.isLoaded) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新生成")
                    }
                    IconButton(onClick = onOpenParams) {
                        Icon(Icons.Default.Settings, contentDescription = "参数快捷入口")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (!LlamaEngine.isLoaded) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("尚未加载模型", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (engineState is EngineState.Loading) "正在加载，请稍候…"
                            else "本地推理完全离线运行，请先到「模型」页选择并加载一个 GGUF 模型。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (engineState !is EngineState.Loading) {
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = onOpenModels) { Text("去加载模型") }
                        }
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp, 8.dp, 8.dp, 16.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    MessageBubble(
                        role = msg.role,
                        content = msg.content,
                        timestamp = msg.createdAt,
                        tokenEstimate = msg.tokenEstimate,
                        isStreaming = false,
                        darkTheme = darkTheme,
                        onCopy = { copyText(it) },
                        onDelete = { vm.deleteMessage(msg) }
                    )
                }
                if (generating || partial.isNotEmpty()) {
                    item {
                        MessageBubble(
                            role = "assistant",
                            content = partial,
                            timestamp = System.currentTimeMillis(),
                            tokenEstimate = Formatter.estimateTokens(partial),
                            isStreaming = generating,
                            darkTheme = darkTheme,
                            onCopy = { copyText(it) },
                            onDelete = {}
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("输入消息…") },
                    modifier = Modifier.weight(1f),
                    maxLines = 5
                )
                Spacer(Modifier.width(8.dp))
                if (generating) {
                    IconButton(onClick = { vm.stop() }) {
                        Icon(Icons.Default.Stop, contentDescription = "停止生成")
                    }
                } else {
                    IconButton(
                        onClick = {
                            vm.send(input)
                            input = ""
                        },
                        enabled = input.isNotBlank() && LlamaEngine.isLoaded
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                    }
                }
            }
        }
    }

    DropdownMenu(expanded = showConversations, onDismissRequest = { showConversations = false }) {
        conversations.forEach { conv ->
            DropdownMenuItem(
                text = { Text(conv.title) },
                onClick = {
                    vm.selectConversation(conv.id)
                    showConversations = false
                },
                trailingIcon = {
                    IconButton(onClick = { deleteTargetId = conv.id }) {
                        Icon(Icons.Default.Delete, contentDescription = "删除会话")
                    }
                }
            )
        }
        DropdownMenuItem(
            text = { Text("+ 新建对话") },
            onClick = { vm.newConversation(); showConversations = false }
        )
    }

    if (renameDialog) {
        AlertDialog(
            onDismissRequest = { renameDialog = false },
            title = { Text("重命名会话") },
            text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true) },
            confirmButton = {
                Button(onClick = {
                    activeId?.let { vm.renameConversation(it, renameText) }
                    renameDialog = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { renameDialog = false }) { Text("取消") } }
        )
    }

    deleteTargetId?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteTargetId = null },
            title = { Text("删除对话") },
            text = { Text("确定删除该对话及其全部消息？") },
            confirmButton = {
                Button(onClick = { vm.deleteConversation(id); deleteTargetId = null }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteTargetId = null }) { Text("取消") } }
        )
    }
}
