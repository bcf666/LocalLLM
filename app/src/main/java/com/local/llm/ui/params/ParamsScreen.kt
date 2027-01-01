package com.local.llm.ui.params

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.local.llm.di.ServiceLocator
import com.local.llm.engine.EffectTiming
import com.local.llm.engine.RuntimeParams
import com.local.llm.engine.ThinkingLevel
import com.local.llm.ui.components.DropdownRow
import com.local.llm.ui.components.ParamGroup
import com.local.llm.ui.components.SliderRow
import com.local.llm.ui.components.SwitchRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParamsScreen(
    scopeKey: String,
    modelPath: String?,
    onBack: () -> Unit
) {
    val vm: ParamsViewModel = viewModel(
        key = "params_$scopeKey",
        factory = ParamsViewModel.factory(scopeKey, modelPath)
    )
    val config by vm.config.collectAsStateWithLifecycle()
    val hasOverride by vm.hasOverride.collectAsStateWithLifecycle()
    val thinking by RuntimeParams.thinking.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var newStop by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        vm.message.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text(if (vm.isModelScope) "每模型参数覆盖" else "全局默认参数") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { vm.save() }) {
                        Icon(Icons.Default.Save, contentDescription = "保存")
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = { vm.save() }, modifier = Modifier.weight(1f)) { Text("保存") }
                OutlinedButton(onClick = { vm.resetDefaults() }, modifier = Modifier.weight(1f)) {
                    Text("恢复默认")
                }
                if (vm.isModelScope && hasOverride) {
                    OutlinedButton(onClick = { vm.clearModelOverride() }) { Text("清除覆盖") }
                }
            }

            ParamGroup("加载参数", "修改后需重新加载模型才会生效") {
                SliderRow("上下文长度 n_ctx", config.load.nCtx.toFloat(), 512f, 16384f, 256f,
                    "${config.load.nCtx}", EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(nCtx = v.toInt()) }
                }
                SliderRow("线程数 n_threads", config.load.nThreads.toFloat(), 1f, 16f, 1f,
                    "${config.load.nThreads}", EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(nThreads = v.toInt()) }
                }
                SliderRow("批线程数 n_threads_batch", config.load.nThreadsBatch.toFloat(), 1f, 16f, 1f,
                    "${config.load.nThreadsBatch}", EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(nThreadsBatch = v.toInt()) }
                }
                SliderRow("GPU 卸载层数 n_gpu_layers", config.load.nGpuLayers.toFloat(), 0f, 99f, 1f,
                    "${config.load.nGpuLayers}", EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(nGpuLayers = v.toInt()) }
                }
                SliderRow("批大小 n_batch", config.load.nBatch.toFloat(), 64f, 2048f, 64f,
                    "${config.load.nBatch}", EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(nBatch = v.toInt()) }
                }
                SliderRow("微批 n_ubatch", config.load.nUbatch.toFloat(), 32f, 1024f, 32f,
                    "${config.load.nUbatch}", EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(nUbatch = v.toInt()) }
                }
                SwitchRow("Flash Attention", "减少 KV 读写，部分设备需 Vulkan", config.load.flashAttn,
                    EffectTiming.NEXT_LOAD) { vm.updateLoad { l -> l.copy(flashAttn = it) } }
                SwitchRow("内存锁定 mlock", "防止模型内存被换出", config.load.mlock,
                    EffectTiming.NEXT_LOAD) { vm.updateLoad { l -> l.copy(mlock = it) } }
                SwitchRow("内存映射 mmap", "按需映射模型文件，降低启动内存", config.load.mmap,
                    EffectTiming.NEXT_LOAD) { vm.updateLoad { l -> l.copy(mmap = it) } }
                DropdownRow("KV Cache 类型",
                    listOf("f16" to "f16（默认）", "q8_0" to "q8_0（省内存）"),
                    config.load.kvCacheType, EffectTiming.NEXT_LOAD) {
                    vm.updateLoad { l -> l.copy(kvCacheType = it) }
                }
                SliderRow("主 GPU main_gpu", config.load.mainGpu.toFloat(), 0f, 8f, 1f,
                    "${config.load.mainGpu}", EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(mainGpu = v.toInt()) }
                }
                DropdownRow("拆分模式 split_mode",
                    listOf("layer" to "layer（按层）", "row" to "row（张量并行）", "none" to "none（单卡）"),
                    config.load.splitMode, EffectTiming.NEXT_LOAD) {
                    vm.updateLoad { l -> l.copy(splitMode = it) }
                }
            }

            ParamGroup("思考强度", "控制模型回答前的推理深度，下一次生成立即生效") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThinkingLevel.entries.forEach { level ->
                        FilterChip(
                            selected = level == thinking,
                            onClick = {
                                RuntimeParams.updateThinking(level)
                                ServiceLocator.prefs().thinkingLevel = level.key
                            },
                            label = { Text(level.label) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "当前：${thinking.label} · ${thinking.hint}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            ParamGroup("采样参数", "修改后在下一次生成时立即生效") {
                SliderRow("最大生成长度 n_predict", config.sample.nPredict.toFloat(), 16f, 4096f, 16f,
                    "${config.sample.nPredict}", EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(nPredict = v.toInt()) }
                }
                SliderRow("温度 temp", config.sample.temp, 0f, 2f, 0.05f,
                    String.format("%.2f", config.sample.temp), EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(temp = v) }
                }
                SliderRow("top_k", config.sample.topK.toFloat(), 0f, 200f, 1f,
                    "${config.sample.topK}", EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(topK = v.toInt()) }
                }
                SliderRow("top_p", config.sample.topP, 0f, 1f, 0.01f,
                    String.format("%.2f", config.sample.topP), EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(topP = v) }
                }
                SliderRow("min_p", config.sample.minP, 0f, 1f, 0.01f,
                    String.format("%.2f", config.sample.minP), EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(minP = v) }
                }
                SliderRow("重复惩罚 repeat_penalty", config.sample.repeatPenalty, 1f, 2f, 0.05f,
                    String.format("%.2f", config.sample.repeatPenalty), EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(repeatPenalty = v) }
                }
                SliderRow("重复窗口 repeat_last_n", config.sample.repeatLastN.toFloat(), 0f, 512f, 8f,
                    "${config.sample.repeatLastN}", EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(repeatLastN = v.toInt()) }
                }
                SliderRow("频率惩罚 frequency_penalty", config.sample.frequencyPenalty, -2f, 2f, 0.05f,
                    String.format("%.2f", config.sample.frequencyPenalty), EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(frequencyPenalty = v) }
                }
                SliderRow("存在惩罚 presence_penalty", config.sample.presencePenalty, -2f, 2f, 0.05f,
                    String.format("%.2f", config.sample.presencePenalty), EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(presencePenalty = v) }
                }
                SliderRow("随机种子 seed（-1 随机）", config.sample.seed.toFloat(), -1f, 99999f, 1f,
                    "${config.sample.seed}", EffectTiming.IMMEDIATE) { v ->
                    vm.updateSample { it.copy(seed = v.toLong()) }
                }
            }

            ParamGroup("高级参数", "下次加载生效（停止串与 system prompt 在下一次生成时写入提示词）") {
                SliderRow("RoPE 基频 rope_freq_base", config.load.ropeFreqBase, 1000f, 1000000f, 1000f,
                    String.format("%.0f", config.load.ropeFreqBase), EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(ropeFreqBase = v) }
                }
                SliderRow("RoPE 缩放 rope_freq_scale", config.load.ropeFreqScale, 0.1f, 4f, 0.1f,
                    String.format("%.2f", config.load.ropeFreqScale), EffectTiming.NEXT_LOAD) { v ->
                    vm.updateLoad { it.copy(ropeFreqScale = v) }
                }
                Text("停止串 stop", style = MaterialTheme.typography.bodyMedium)
                config.sample.stop.forEach { s ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("「$s」", modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = {
                            vm.updateSample { p -> p.copy(stop = p.stop - s) }
                        }) {
                            Icon(Icons.Default.Close, contentDescription = "删除停止串")
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newStop,
                        onValueChange = { newStop = it },
                        label = { Text("新增停止串") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = {
                        if (newStop.isNotBlank()) {
                            vm.updateSample { p -> p.copy(stop = p.stop + newStop) }
                            newStop = ""
                        }
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "添加")
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = config.sample.systemPrompt,
                    onValueChange = { text -> vm.updateSample { p -> p.copy(systemPrompt = text) } },
                    label = { Text("System Prompt") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
