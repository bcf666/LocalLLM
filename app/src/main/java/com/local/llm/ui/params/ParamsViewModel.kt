package com.local.llm.ui.params

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.llm.data.repo.ParamRepository
import com.local.llm.engine.InferenceConfig
import com.local.llm.engine.LoadParams
import com.local.llm.engine.RuntimeParams
import com.local.llm.engine.SamplingParams
import com.local.llm.di.ServiceLocator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ParamsViewModel(
    private val scopeKey: String,
    private val modelPath: String?,
    private val repo: ParamRepository
) : ViewModel() {

    val isModelScope: Boolean get() = scopeKey != ParamRepository.GLOBAL

    private val _config = MutableStateFlow(InferenceConfig.DEFAULT)
    val config = _config.asStateFlow()

    private val _hasOverride = MutableStateFlow(false)
    val hasOverride = _hasOverride.asStateFlow()

    private val _message = MutableSharedFlow<String>()
    val message = _message.asSharedFlow()

    init {
        viewModelScope.launch {
            val loaded = if (isModelScope && modelPath != null) {
                _hasOverride.value = repo.hasModelOverride(modelPath)
                repo.getForModel(modelPath)
            } else {
                repo.getGlobal()
            }
            _config.value = loaded
            RuntimeParams.update(loaded.sample)
        }
    }

    fun updateLoad(transform: (LoadParams) -> LoadParams) {
        _config.value = _config.value.copy(load = transform(_config.value.load))
    }

    fun updateSample(transform: (SamplingParams) -> SamplingParams) {
        val next = transform(_config.value.sample)
        _config.value = _config.value.copy(sample = next)
        // Sampling parameters take effect immediately on the next generation.
        RuntimeParams.update(next)
    }

    fun save() {
        viewModelScope.launch {
            val cfg = _config.value
            if (isModelScope && modelPath != null) {
                repo.saveForModel(modelPath, cfg)
                _hasOverride.value = true
            } else {
                repo.saveGlobal(cfg)
            }
            RuntimeParams.update(cfg.sample)
            _message.emit("参数已保存")
        }
    }

    fun resetDefaults() {
        _config.value = InferenceConfig.DEFAULT
        RuntimeParams.update(InferenceConfig.DEFAULT.sample)
        save()
    }

    fun clearModelOverride() {
        if (modelPath == null) return
        viewModelScope.launch {
            repo.clearModelOverride(modelPath)
            _hasOverride.value = false
            val base = repo.getGlobal()
            _config.value = base
            RuntimeParams.update(base.sample)
            _message.emit("已恢复使用全局默认参数")
        }
    }

    companion object {
        fun factory(scopeKey: String, modelPath: String?) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ParamsViewModel(scopeKey, modelPath, ServiceLocator.params()) as T
        }
    }
}
