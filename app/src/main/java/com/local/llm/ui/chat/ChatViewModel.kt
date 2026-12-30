package com.local.llm.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.llm.data.entity.ConversationEntity
import com.local.llm.data.entity.MessageEntity
import com.local.llm.di.ServiceLocator
import com.local.llm.engine.ChatMessage
import com.local.llm.engine.GenerationEvent
import com.local.llm.engine.LlamaEngine
import com.local.llm.engine.RuntimeParams
import com.local.llm.engine.SamplingParams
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
        messageCollector?.cancel()
        _activeId.value = id
        _partialText.value = ""
        _error.value = null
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
            if (_activeId.value == id) stop()
            ServiceLocator.chat().deleteConversation(id)
            selectConversation(null)
            _events.emit(ChatEvent.Toast("已删除对话"))
        }
    }

    fun deleteMessage(message: MessageEntity) {
        viewModelScope.launch { ServiceLocator.chat().deleteMessage(message) }
    }

    fun stop() {
        LlamaEngine.stop()
        genJob?.cancel()
        genJob = null
        _isGenerating.value = false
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
        val sampling: SamplingParams = cfg.sample.copy(
            // Sampling params are "立即生效": apply live values on every generation.
            nPredict = RuntimeParams.sampling.value.nPredict,
            temp = RuntimeParams.sampling.value.temp,
            topK = RuntimeParams.sampling.value.topK,
            topP = RuntimeParams.sampling.value.topP,
            minP = RuntimeParams.sampling.value.minP,
            repeatPenalty = RuntimeParams.sampling.value.repeatPenalty,
            repeatLastN = RuntimeParams.sampling.value.repeatLastN,
            frequencyPenalty = RuntimeParams.sampling.value.frequencyPenalty,
            presencePenalty = RuntimeParams.sampling.value.presencePenalty,
            seed = RuntimeParams.sampling.value.seed,
            stop = RuntimeParams.sampling.value.stop
        )
        val history = ServiceLocator.chat().getMessages(conversationId)
        val messages = buildPrompt(history, sampling, cfg.load.nCtx)
        val built = StringBuilder()

        _isGenerating.value = true
        _partialText.value = ""
        _error.value = null
        genJob = viewModelScope.launch {
            try {
                LlamaEngine.generate(messages, sampling).collect { ev ->
                    when (ev) {
                        is GenerationEvent.Token -> {
                            built.append(ev.text)
                            _partialText.value = built.toString()
                        }
                        is GenerationEvent.Done -> {
                            val content = built.toString()
                            if (content.isNotBlank()) {
                                ServiceLocator.chat().insertMessage(
                                    conversationId = conversationId,
                                    role = "assistant",
                                    content = content,
                                    tokenEstimate = Formatter.estimateTokens(content)
                                )
                            }
                            _partialText.value = ""
                            if (ev.reason == "error") {
                                val detail = runCatching {
                                    org.json.JSONObject(com.local.llm.engine.LlamaEngine.rawBackendInfo())
                                        .optString("last_error", "")
                                }.getOrDefault("")
                                _error.value = if (detail.isNotBlank())
                                    "生成过程中发生原生错误：$detail" else "生成过程中发生原生错误"
                            }
                            _isGenerating.value = false
                        }
                        is GenerationEvent.Error -> {
                            _partialText.value = ""
                            _error.value = ev.message
                            _isGenerating.value = false
                        }
                    }
                }
            } catch (t: Throwable) {
                _error.value = t.message ?: "生成失败"
                _isGenerating.value = false
            }
        }
    }

    private fun buildPrompt(
        history: List<MessageEntity>,
        sampling: SamplingParams,
        nCtx: Int
    ): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        if (sampling.systemPrompt.isNotBlank()) {
            out.add(ChatMessage("system", sampling.systemPrompt))
        }
        val budget = (nCtx - sampling.nPredict - 64).coerceAtLeast(256)
        var tokens = out.sumOf { Formatter.estimateTokens(it.content) }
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
