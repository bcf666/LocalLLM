package com.local.llm.ui.chat

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.llm.data.entity.MessageEntity
import com.local.llm.di.ServiceLocator
import com.local.llm.engine.ChatMessage
import com.local.llm.engine.GenerationEvent
import com.local.llm.engine.LlamaEngine
import com.local.llm.engine.RuntimeParams
import com.local.llm.engine.SamplingParams
import com.local.llm.engine.ThinkingLevel
import com.local.llm.util.Formatter
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ChatEvent {
    data class Toast(val text: String) : ChatEvent
}

/** 一次生成的实时性能指标（输出速度）。 */
data class GenerationStats(
    val active: Boolean = false,
    val tokenCount: Int = 0,
    val elapsedMs: Long = 0L,
    val firstTokenMs: Long = 0L,
    val speed: Float = 0f
)

class ChatViewModel : ViewModel() {

    val conversations = ServiceLocator.chat().observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeId = MutableStateFlow<String?>(null)
    val activeId = _activeId.asStateFlow()

    private val _messages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val messages = _messages.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating = _isGenerating.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText = _partialText.asStateFlow()

    private val _liveStats = MutableStateFlow(GenerationStats())
    val liveStats = _liveStats.asStateFlow()

    private val _lastStats = MutableStateFlow<GenerationStats?>(null)
    val lastStats = _lastStats.asStateFlow()

    /** 最近一次生成对应的助手消息 id，用于在气泡底部展示本次输出速度。 */
    private val _statsMessageId = MutableStateFlow<Long?>(null)
    val statsMessageId = _statsMessageId.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private val _events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private var genJob: Job? = null
    private var messageCollector: Job? = null

    val isModelLoaded: Boolean get() = LlamaEngine.isLoaded

    init {
        viewModelScope.launch {
            conversations.collect { list ->
                val current = _activeId.value
                if (current == null || list.none { it.id == current }) {
                    val preferred = list.firstOrNull()?.id
                    selectConversation(preferred)
                }
            }
        }
    }

    fun selectConversation(id: String?) {
        if (id == _activeId.value && id != null) return
        messageCollector?.cancel()
        _activeId.value = id
        _partialText.value = ""
        _error.value = null
        _liveStats.value = GenerationStats()
        _statsMessageId.value = null
        if (id == null) {
            _messages.value = emptyList()
            return
        }
        messageCollector = viewModelScope.launch {
            ServiceLocator.chat().observeMessages(id).collect { _messages.value = it }
        }
    }

    fun newConversation() {
        viewModelScope.launch {
            val entity = ServiceLocator.chat().createConversation(modelPath = LlamaEngine.currentPath)
            selectConversation(entity.id)
            _events.emit(ChatEvent.Toast("已创建新对话"))
        }
    }

    fun renameConversation(id: String, title: String) {
        viewModelScope.launch {
            ServiceLocator.chat().renameConversation(id, title)
        }
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            if (_activeId.value == id) {
                _partialText.value = ""
                stop()
            }
            ServiceLocator.chat().deleteConversation(id)
            selectConversation(null)
            _events.emit(ChatEvent.Toast("已删除对话"))
        }
    }

    fun deleteMessage(message: MessageEntity) {
        viewModelScope.launch { ServiceLocator.chat().deleteMessage(message) }
    }

    fun clearMessages() {
        val id = _activeId.value ?: return
        if (_isGenerating.value) stop()
        viewModelScope.launch {
            val list = ServiceLocator.chat().getMessages(id)
            list.forEach { ServiceLocator.chat().deleteMessage(it) }
            _partialText.value = ""
            _events.emit(ChatEvent.Toast("已清空当前对话"))
        }
    }

    fun stop() {
        LlamaEngine.stop()
        genJob?.cancel()
        genJob = null
        _isGenerating.value = false
        // 手动停止时把已生成的内容落库，避免气泡消失后内容丢失。
        val text = _partialText.value
        val convId = _activeId.value
        if (text.isNotBlank() && convId != null) {
            _partialText.value = ""
            val stats = _liveStats.value.copy(active = false)
            _liveStats.value = stats
            _lastStats.value = stats
            viewModelScope.launch {
                val entity = ServiceLocator.chat().insertMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = text,
                    tokenEstimate = Formatter.estimateTokens(text)
                )
                _statsMessageId.value = entity.id
            }
        }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _isGenerating.value) return
        if (!LlamaEngine.isLoaded) {
            viewModelScope.launch { _events.emit(ChatEvent.Toast("请先在「模型」页加载 GGUF 模型")) }
            return
        }
        viewModelScope.launch {
            val conv = ServiceLocator.chat().ensureConversation(_activeId.value)
            selectConversation(conv.id)
            if (_messages.value.isEmpty()) {
                ServiceLocator.chat().renameConversation(conv.id, trimmed.take(24))
            }
            ServiceLocator.chat().insertMessage(
                conversationId = conv.id,
                role = "user",
                content = trimmed,
                tokenEstimate = Formatter.estimateTokens(trimmed)
            )
            runGeneration(conv.id)
        }
    }

    fun regenerate() {
        if (_isGenerating.value || !LlamaEngine.isLoaded) return
        val id = _activeId.value ?: return
        viewModelScope.launch {
            ServiceLocator.chat().removeLastAssistant(id)
            runGeneration(id)
        }
    }

    private suspend fun runGeneration(conversationId: String) {
        val cfg = ServiceLocator.params().getForModel(LlamaEngine.currentPath)
        val live = RuntimeParams.sampling.value
        val sampling: SamplingParams = cfg.sample.copy(
            // Sampling params are "立即生效": apply live values on every generation.
            nPredict = live.nPredict,
            temp = live.temp,
            topK = live.topK,
            topP = live.topP,
            minP = live.minP,
            repeatPenalty = live.repeatPenalty,
            repeatLastN = live.repeatLastN,
            frequencyPenalty = live.frequencyPenalty,
            presencePenalty = live.presencePenalty,
            seed = live.seed,
            stop = live.stop,
            systemPrompt = live.systemPrompt
        )
        val thinking = RuntimeParams.thinking.value
        val history = ServiceLocator.chat().getMessages(conversationId)
        val messages = buildPrompt(history, sampling, cfg.load.nCtx, thinking)
        val built = StringBuilder()

        val startedAt = SystemClock.elapsedRealtime()
        var firstTokenAt = 0L
        var tokenCount = 0

        fun snapshot(active: Boolean): GenerationStats {
            val now = SystemClock.elapsedRealtime()
            val elapsed = (now - startedAt).coerceAtLeast(0L)
            val firstMs = if (firstTokenAt > 0L) (firstTokenAt - startedAt).coerceAtLeast(0L) else 0L
            val speed = if (firstTokenAt > 0L && tokenCount >= 2) {
                val decodeMs = (now - firstTokenAt).coerceAtLeast(1L)
                (tokenCount - 1) * 1000f / decodeMs
            } else 0f
            return GenerationStats(
                active = active,
                tokenCount = tokenCount,
                elapsedMs = elapsed,
                firstTokenMs = firstMs,
                speed = speed
            )
        }

        _isGenerating.value = true
        _partialText.value = ""
        _error.value = null
        _statsMessageId.value = null
        _liveStats.value = GenerationStats(active = true)
        genJob = viewModelScope.launch {
            try {
                LlamaEngine.generate(messages, sampling).collect { ev ->
                    when (ev) {
                        is GenerationEvent.Token -> {
                            if (tokenCount == 0) firstTokenAt = SystemClock.elapsedRealtime()
                            tokenCount++
                            built.append(ev.text)
                            _partialText.value = built.toString()
                            _liveStats.value = snapshot(active = true)
                        }
                        is GenerationEvent.Done -> {
                            val stats = snapshot(active = false)
                            _liveStats.value = stats
                            _lastStats.value = stats
                            val content = built.toString()
                            if (content.isNotBlank()) {
                                val entity = ServiceLocator.chat().insertMessage(
                                    conversationId = conversationId,
                                    role = "assistant",
                                    content = content,
                                    tokenEstimate = Formatter.estimateTokens(content)
                                )
                                _statsMessageId.value = entity.id
                            }
                            _partialText.value = ""
                            if (ev.reason == "error") {
                                val detail = runCatching {
                                    org.json.JSONObject(LlamaEngine.rawBackendInfo())
                                        .optString("last_error", "")
                                }.getOrDefault("")
                                _error.value = if (detail.isNotBlank())
                                    "生成过程中发生原生错误：$detail" else "生成过程中发生原生错误"
                            }
                            _isGenerating.value = false
                        }
                        is GenerationEvent.Error -> {
                            val stats = snapshot(active = false)
                            _liveStats.value = stats
                            if (tokenCount > 0) _lastStats.value = stats
                            _partialText.value = ""
                            _error.value = ev.message
                            _isGenerating.value = false
                        }
                    }
                }
            } catch (t: Throwable) {
                if (tokenCount > 0) {
                    val stats = snapshot(active = false)
                    _liveStats.value = stats
                    _lastStats.value = stats
                }
                _error.value = t.message ?: "生成失败"
                _isGenerating.value = false
            }
        }
    }

    private fun buildPrompt(
        history: List<MessageEntity>,
        sampling: SamplingParams,
        nCtx: Int,
        thinking: ThinkingLevel
    ): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        val system = buildString {
            if (sampling.systemPrompt.isNotBlank()) {
                append(sampling.systemPrompt.trim())
                append("\n\n")
            }
            // 思考强度指令：始终追加在系统提示词末尾，下一次生成立即生效。
            append("【思考强度：").append(thinking.label).append("】")
            append(thinking.directive)
        }
        out.add(ChatMessage("system", system))
        val budget = (nCtx - sampling.nPredict - 64).coerceAtLeast(256)
        var tokens = Formatter.estimateTokens(system)
        val kept = mutableListOf<ChatMessage>()
        for (m in history.asReversed()) {
            val t = Formatter.estimateTokens(m.content) + 8
            if (tokens + t > budget) break
            kept.add(0, ChatMessage(m.role, m.content))
            tokens += t
        }
        out.addAll(kept)
        return out
    }

    fun contextTokens(): Pair<Int, Int> {
        val nCtx = LlamaEngine.getInfo().nCtx.takeIf { it > 0 } ?: 4096
        val used = _messages.value.sumOf { it.tokenEstimate } +
            Formatter.estimateTokens(_partialText.value) +
            Formatter.estimateTokens(RuntimeParams.sampling.value.systemPrompt)
        return used to nCtx
    }

    companion object {
        fun factory() = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ChatViewModel() as T
        }
    }
}
