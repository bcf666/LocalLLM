package com.local.llm

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ime
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.local.llm.ui.chat.ChatScreen
import com.local.llm.ui.model.DownloadScreen
import com.local.llm.ui.model.ModelDetailScreen
import com.local.llm.ui.model.ModelListScreen
import com.local.llm.ui.params.ParamsScreen
import com.local.llm.ui.settings.BackendInfoScreen
import com.local.llm.ui.settings.SettingsScreen
import com.local.llm.ui.server.ServerScreen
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
    data object Server : Screen
}

private data class TabItem(val label: String, val icon: ImageVector, val screen: Screen)

private val TABS = listOf(
    TabItem("模型", Icons.Rounded.Storage, Screen.Models),
    TabItem("对话", Icons.Rounded.ChatBubble, Screen.Chat),
    TabItem("参数", Icons.Rounded.Tune, Screen.Params),
    TabItem("设置", Icons.Rounded.Settings, Screen.Settings)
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

    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showBottomBar = current in TABS.map { it.screen } && !imeVisible

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 0.dp
                ) {
                    TABS.forEach { tab ->
                        NavigationBarItem(
                            selected = current == tab.screen,
                            onClick = { selectTab(tab.screen) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = {
                                Text(
                                    tab.label,
                                    fontWeight = if (current == tab.screen) FontWeight.SemiBold
                                    else FontWeight.Normal
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                    onOpenBackendInfo = { push(Screen.BackendInfo) },
                    onOpenServer = { push(Screen.Server) }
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
                Screen.Server -> ServerScreen(onBack = { pop() })
            }
        }
    }
}
