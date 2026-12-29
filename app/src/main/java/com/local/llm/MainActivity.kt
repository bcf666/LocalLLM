package com.local.llm

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.local.llm.ui.chat.ChatScreen
import com.local.llm.ui.model.DownloadScreen
import com.local.llm.ui.model.ModelDetailScreen
import com.local.llm.ui.model.ModelListScreen
import com.local.llm.ui.params.ParamsScreen
import com.local.llm.ui.settings.BackendInfoScreen
import com.local.llm.ui.settings.SettingsScreen
import com.local.llm.ui.theme.LocalLLMTheme
import com.local.llm.data.repo.ParamRepository

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LocalLLMTheme {
                LocalLLMApp()
            }
        }
    }
}

private sealed interface Screen {
    data object Models : Screen
    data object Chat : Screen
    data object Params : Screen
    data object Settings : Screen
    data class Detail(val path: String) : Screen
    data class Download(val initialSource: String) : Screen
    data class ModelParams(val path: String) : Screen
    data object BackendInfo : Screen
}

private data class TabItem(val label: String, val icon: ImageVector, val screen: Screen)

private val TABS = listOf(
    TabItem("模型", Icons.Default.Storage, Screen.Models),
    TabItem("对话", Icons.Default.Chat, Screen.Chat),
    TabItem("参数", Icons.Default.Tune, Screen.Params),
    TabItem("设置", Icons.Default.Settings, Screen.Settings)
)

@Composable
private fun LocalLLMApp() {
    var backStack by remember { mutableStateOf<List<Screen>>(listOf(Screen.Models)) }
    val current = backStack.last()

    fun push(screen: Screen) {
        if (screen != current) backStack = backStack + screen
    }
    fun selectTab(screen: Screen) {
        backStack = listOf(screen)
    }
    fun pop(): Boolean {
        if (backStack.size <= 1) return false
        backStack = backStack.dropLast(1)
        return true
    }

    BackHandler(enabled = backStack.size > 1) { pop() }

    val showBottomBar = current in TABS.map { it.screen }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    TABS.forEach { tab ->
                        NavigationBarItem(
                            selected = current == tab.screen,
                            onClick = { selectTab(tab.screen) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (current) {
                Screen.Models -> ModelListScreen(
                    onOpenDownload = { push(Screen.Download(it)) },
                    onOpenDetail = { push(Screen.Detail(it)) },
                    onOpenChat = { selectTab(Screen.Chat) },
                    onOpenBackendInfo = { push(Screen.BackendInfo) }
                )
                Screen.Chat -> ChatScreen(
                    onOpenModels = { selectTab(Screen.Models) },
                    onOpenParams = { push(Screen.Params) }
                )
                Screen.Params -> ParamsScreen(
                    scopeKey = ParamRepository.GLOBAL,
                    modelPath = null,
                    onBack = { if (!pop()) selectTab(Screen.Models) }
                )
                Screen.Settings -> SettingsScreen(
                    onOpenGlobalParams = { push(Screen.Params) },
                    onOpenBackendInfo = { push(Screen.BackendInfo) }
                )
                is Screen.Detail -> ModelDetailScreen(
                    path = current.path,
                    onBack = { pop() },
                    onOpenModelParams = { push(Screen.ModelParams(it)) },
                    onOpenChat = { selectTab(Screen.Chat) }
                )
                is Screen.Download -> DownloadScreen(
                    initialSource = current.initialSource,
                    onBack = { pop() }
                )
                is Screen.ModelParams -> ParamsScreen(
                    scopeKey = "model:${current.path}",
                    modelPath = current.path,
                    onBack = { pop() }
                )
                Screen.BackendInfo -> BackendInfoScreen(onBack = { pop() })
            }
        }
    }
}
