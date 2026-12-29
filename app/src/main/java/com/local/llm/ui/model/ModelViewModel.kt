package com.local.llm.ui.model

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.llm.data.entity.ModelEntity
import com.local.llm.di.ServiceLocator
import com.local.llm.engine.BackendInfo
import com.local.llm.engine.EngineState
import com.local.llm.engine.LlamaEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ModelUiEvent {
    data class Toast(val text: String) : ModelUiEvent
    data class OpenChat(val path: String) : ModelUiEvent
}

class ModelViewModel : ViewModel() {

    val models = ServiceLocator.models().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val engineState = LlamaEngine.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EngineState.Unloaded)

    private val _events = MutableSharedFlow<ModelUiEvent>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            runCatching { ServiceLocator.models().scanLocalModels() }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            ServiceLocator.models().scanLocalModels()
        }
    }

    fun backendInfo(): BackendInfo = ServiceLocator.backend().probe()

    fun loadModel(entity: ModelEntity, openChatOnSuccess: Boolean = false) {
        viewModelScope.launch {
            val config = ServiceLocator.params().getForModel(entity.path)
            val result = LlamaEngine.loadModel(entity.path, config)
            result.onSuccess { load ->
                ServiceLocator.models().touch(entity.path)
                if (load.fellBackToCpu) {
                    _events.emit(ModelUiEvent.Toast(load.warning ?: "GPU 失败，已回退 CPU"))
                } else {
                    _events.emit(ModelUiEvent.Toast("模型已加载：${entity.name}"))
                }
                if (openChatOnSuccess) _events.emit(ModelUiEvent.OpenChat(entity.path))
            }.onFailure {
                _events.emit(ModelUiEvent.Toast("加载失败：${it.message ?: "未知错误"}"))
            }
        }
    }

    fun unload() {
        viewModelScope.launch {
            LlamaEngine.unload()
            _events.emit(ModelUiEvent.Toast("模型已卸载"))
        }
    }

    fun delete(entity: ModelEntity) {
        viewModelScope.launch {
            if (LlamaEngine.currentPath == entity.path) LlamaEngine.unload()
            ServiceLocator.models().deleteModel(entity)
            _events.emit(ModelUiEvent.Toast("已删除 ${entity.name}"))
        }
    }

    fun rename(entity: ModelEntity, name: String) {
        viewModelScope.launch {
            ServiceLocator.models().rename(entity.path, name)
            _events.emit(ModelUiEvent.Toast("已重命名"))
        }
    }

    fun setDefault(entity: ModelEntity) {
        viewModelScope.launch {
            ServiceLocator.models().setDefault(entity.path)
            _events.emit(ModelUiEvent.Toast("已设为默认模型"))
        }
    }

    fun resetGpuCrashFlag() {
        ServiceLocator.backend().resetGpuCrashFlag()
        viewModelScope.launch { _events.emit(ModelUiEvent.Toast("已重置 GPU 崩溃标记，下次加载可重试 Vulkan")) }
    }

    companion object {
        fun factory() = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ModelViewModel() as T
        }
    }
}
