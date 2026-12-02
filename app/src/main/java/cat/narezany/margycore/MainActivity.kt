package cat.narezany.margycore

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cat.narezany.margycore.ui.chat.ChatScreen
import cat.narezany.margycore.ui.chat.ChatViewModel
import cat.narezany.margycore.ui.settings.SettingsScreen
import cat.narezany.margycore.ui.terminal.TerminalScreen
import cat.narezany.margycore.ui.theme.MargyCoreTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as MargyApp).container
        setContent {
            MargyCoreTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Root(container)
                }
            }
        }
    }
}

private enum class Screen { CHAT, SETTINGS, TERMINAL }

@Composable
private fun Root(container: AppContainer) {
    var screen by remember { mutableStateOf(Screen.CHAT) }
    val viewModel: ChatViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ChatViewModel(container) }
        },
    )

    when (screen) {
        Screen.CHAT -> ChatScreen(
            viewModel = viewModel,
            onOpenSettings = { screen = Screen.SETTINGS },
            onOpenTerminal = { screen = Screen.TERMINAL },
        )

        Screen.SETTINGS -> SettingsScreen(
            container = container,
            onBack = { screen = Screen.CHAT },
        )

        Screen.TERMINAL -> TerminalScreen(
            container = container,
            onBack = { screen = Screen.CHAT },
        )
    }
}