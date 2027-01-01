package com.local.llm.di

import android.content.Context
import android.content.SharedPreferences
import com.local.llm.data.db.AppDatabase
import com.local.llm.data.download.DownloadManager
import com.local.llm.data.download.HfMirrorSource
import com.local.llm.data.download.HfSource
import com.local.llm.data.download.LocalImportSource
import com.local.llm.data.download.ModelScopeSource
import com.local.llm.data.download.SourceRouter
import com.local.llm.data.repo.ChatRepository
import com.local.llm.data.repo.ModelRepository
import com.local.llm.data.repo.ParamRepository
import com.local.llm.engine.BackendProbe
import com.local.llm.engine.LlamaEngine
import com.local.llm.util.FileUtils
import com.local.llm.util.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Hand-written service locator. No DI framework beyond the AndroidX/Kotlin stack.
 */
object ServiceLocator {

    private lateinit var appContext: Context
    private lateinit var prefs: AppPrefs
    private lateinit var database: AppDatabase
    private lateinit var modelRepository: ModelRepository
    private lateinit var chatRepository: ChatRepository
    private lateinit var paramRepository: ParamRepository
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var sourceRouter: SourceRouter
    private lateinit var downloadManager: DownloadManager
    private lateinit var backendProbe: BackendProbe
    private lateinit var llamaEngine: LlamaEngine

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = AppPrefs(appContext)
        FileUtils.ensureModelDir(appContext, prefs.storageDir)
        database = AppDatabase.build(appContext)
        modelRepository = ModelRepository(database.modelDao(), appContext, prefs)
        chatRepository = ChatRepository(database.conversationDao(), database.messageDao())
        paramRepository = ParamRepository(database.paramDao())
        networkMonitor = NetworkMonitor(appContext)
        val hf = HfSource()
        val mirror = HfMirrorSource()
        val modelScope = ModelScopeSource()
        sourceRouter = SourceRouter(prefs, hf, mirror, modelScope)
        downloadManager = DownloadManager(
            context = appContext,
            repository = modelRepository,
            router = sourceRouter,
            networkMonitor = networkMonitor,
            localImportSource = LocalImportSource(appContext, modelRepository),
            prefs = prefs,
            scope = applicationScope
        )
        backendProbe = BackendProbe(appContext, prefs)
        llamaEngine = LlamaEngine.apply { attach(backendProbe, prefs) }
        com.local.llm.engine.RuntimeParams.thinking.value =
            com.local.llm.engine.ThinkingLevel.fromKey(prefs.thinkingLevel)
        // Detect a native GPU driver crash from a previous process.
        backendProbe.recoverFromPendingGpuAttempt()
    }

    fun context(): Context = appContext
    fun prefs(): AppPrefs = prefs
    fun database(): AppDatabase = database
    fun models(): ModelRepository = modelRepository
    fun chat(): ChatRepository = chatRepository
    fun params(): ParamRepository = paramRepository
    fun network(): NetworkMonitor = networkMonitor
    fun sources(): SourceRouter = sourceRouter
    fun downloads(): DownloadManager = downloadManager
    fun backend(): BackendProbe = backendProbe
    fun engine(): LlamaEngine = llamaEngine
}

class AppPrefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("local_llm_prefs", Context.MODE_PRIVATE)

    var defaultSource: String
        get() = sp.getString(KEY_SOURCE, "auto") ?: "auto"
        set(value) = sp.edit().putString(KEY_SOURCE, value).apply()

    var lastSuccessfulSource: String
        get() = sp.getString(KEY_LAST_SOURCE, "hf") ?: "hf"
        set(value) = sp.edit().putString(KEY_LAST_SOURCE, value).apply()

    var gpuCrashed: Boolean
        get() = sp.getBoolean(KEY_GPU_CRASHED, false)
        // commit() is required: a native GPU abort can happen immediately after
        // this write, before SharedPreferences.apply() would flush to disk.
        set(value) { sp.edit().putBoolean(KEY_GPU_CRASHED, value).commit() }

    var logEnabled: Boolean
        get() = sp.getBoolean(KEY_LOG, false)
        set(value) = sp.edit().putBoolean(KEY_LOG, value).apply()

    var storageDir: String
        get() = sp.getString(KEY_STORAGE_DIR, "") ?: ""
        set(value) = sp.edit().putString(KEY_STORAGE_DIR, value).apply()

    var allowCellularDownload: Boolean
        get() = sp.getBoolean(KEY_CELLULAR, false)
        set(value) = sp.edit().putBoolean(KEY_CELLULAR, value).apply()

    var pendingGpuAttempt: Boolean
        get() = sp.getBoolean(KEY_PENDING_GPU, false)
        set(value) { sp.edit().putBoolean(KEY_PENDING_GPU, value).commit() }

    var thinkingLevel: String
        get() = sp.getString(KEY_THINKING, "medium") ?: "medium"
        set(value) = sp.edit().putString(KEY_THINKING, value).apply()

    /** 本地 API 服务端口（1024-65535，默认 8081）。 */
    var serverPort: Int
        get() = sp.getInt(KEY_SERVER_PORT, 8081).coerceIn(1024, 65535)
        set(value) = sp.edit().putInt(KEY_SERVER_PORT, value.coerceIn(1024, 65535)).apply()

    companion object {
        private const val KEY_SOURCE = "default_source"
        private const val KEY_LAST_SOURCE = "last_successful_source"
        private const val KEY_GPU_CRASHED = "gpu_crashed"
        private const val KEY_LOG = "log_enabled"
        private const val KEY_STORAGE_DIR = "storage_dir"
        private const val KEY_CELLULAR = "allow_cellular"
        private const val KEY_PENDING_GPU = "pending_gpu_attempt"
        private const val KEY_THINKING = "thinking_level"
        private const val KEY_SERVER_PORT = "server_port"
    }
}
