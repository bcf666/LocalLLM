package com.local.llm.ui.model

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.llm.data.download.DownloadManager
import com.local.llm.data.download.DownloadTask
import com.local.llm.data.download.GgufFile
import com.local.llm.data.download.ProbeResult
import com.local.llm.data.download.RepoItem
import com.local.llm.data.download.SourceKind
import com.local.llm.di.ServiceLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DownloadUiState(
    val query: String = "",
    val searching: Boolean = false,
    val repos: List<RepoItem> = emptyList(),
    val selectedRepo: RepoItem? = null,
    val files: List<GgufFile> = emptyList(),
    val loadingFiles: Boolean = false,
    val error: String? = null,
    val probes: List<ProbeResult> = emptyList(),
    val importMessage: String? = null,
    val importProgress: Int = 0
)

class DownloadViewModel : ViewModel() {

    private val manager: DownloadManager = ServiceLocator.downloads()
    private val router = ServiceLocator.sources()

    val downloads = manager.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _ui = MutableStateFlow(DownloadUiState())
    val ui = _ui.asStateFlow()

    fun setQuery(query: String) {
        _ui.value = _ui.value.copy(query = query)
    }

    fun clearSelectedRepo() {
        _ui.value = _ui.value.copy(selectedRepo = null, files = emptyList(), error = null)
    }

    fun search(kind: SourceKind, keyword: String? = null) {
        val q = keyword ?: _ui.value.query
        viewModelScope.launch {
            if (_ui.value.searching) return@launch
            _ui.value = _ui.value.copy(query = q, searching = true, error = null, selectedRepo = null, files = emptyList())
            try {
                val repos = withContext(Dispatchers.IO) {
                    router.resolve(kind).search(q)
                }
                _ui.value = _ui.value.copy(repos = repos, searching = false)
            } catch (t: Throwable) {
                _ui.value = _ui.value.copy(
                    searching = false,
                    error = "搜索失败：${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun listFiles(kind: SourceKind, repo: RepoItem) {
        viewModelScope.launch {
            if (_ui.value.loadingFiles) return@launch
            _ui.value = _ui.value.copy(selectedRepo = repo, loadingFiles = true, error = null, files = emptyList())
            try {
                val files = withContext(Dispatchers.IO) {
                    router.resolve(kind).listGgufFiles(repo.id)
                }
                _ui.value = _ui.value.copy(files = files, loadingFiles = false)
            } catch (t: Throwable) {
                _ui.value = _ui.value.copy(
                    loadingFiles = false,
                    error = "获取文件列表失败：${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun enqueueDownload(file: GgufFile, kind: SourceKind) {
        manager.enqueue(
            url = file.downloadUrl,
            fileName = file.name,
            source = if (kind == SourceKind.AUTO) router.lastSuccessfulKind() else kind,
            expectedBytes = file.sizeBytes
        )
    }

    fun probeSources() {
        viewModelScope.launch {
            val results = withContext(Dispatchers.IO) { router.probeAll() }
            _ui.value = _ui.value.copy(probes = results)
        }
    }

    fun retry(task: DownloadTask) = manager.retry(task.id)
    fun cancel(task: DownloadTask) = manager.cancel(task.id)
    fun clearFinished() = manager.clearFinished()
    fun allowCellular() = manager.allowCellularAndResume()

    fun importUri(uri: Uri) {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(importMessage = "正在校验并导入 GGUF…", importProgress = 0)
            val result = manager.localSource().import(uri) { done, total ->
                val pct = com.local.llm.util.Formatter.percent(done, total)
                _ui.value = _ui.value.copy(importProgress = pct)
            }
            _ui.value = _ui.value.copy(
                importMessage = result.fold(
                    onSuccess = { "导入完成：${it.name}" },
                    onFailure = { "导入失败：${it.message}" }
                ),
                importProgress = if (result.isSuccess) 100 else 0
            )
        }
    }

    companion object {
        fun factory() = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = DownloadViewModel() as T
        }
    }
}
