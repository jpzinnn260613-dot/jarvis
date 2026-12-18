package br.com.jarvis

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.jarvis.ui.AiSettingsScreen
import br.com.jarvis.ui.AndroidControlScreen
import br.com.jarvis.ui.AboutScreen
import br.com.jarvis.ui.ChatScreen
import br.com.jarvis.ui.DiagnosticsScreen
import br.com.jarvis.ui.HistoryScreen
import br.com.jarvis.ui.HomeScreen
import br.com.jarvis.ui.JarvisViewModel
import br.com.jarvis.ui.PersonalizationScreen
import br.com.jarvis.ui.SettingsHubScreen
import br.com.jarvis.ui.SettingsScreen
import br.com.jarvis.ui.VoiceSettingsScreen
import br.com.jarvis.ui.theme.JarvisTheme

/** Destinos da navegação principal do JARVIS 2.0. */
enum class Dest(val label: String) {
    HOME("Início"), CHAT("Conversa"), PERSONALIZE("Personalizar"), HUB("Ajustes"),
    DIAGNOSTICS("Diagnóstico"), AI("Inteligência Artificial"), VOICE("Voz"),
    ANDROID("Controle do Android"), HISTORY("Histórico"), ABOUT("Sobre"),
    GENERAL("Configurações gerais");

    val isSubScreen: Boolean get() = this in listOf(AI, VOICE, ANDROID, HISTORY, ABOUT, GENERAL)
    companion object {
        fun fromName(name: String?): Dest =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: HOME
    }
}

class MainActivity : ComponentActivity() {

    private val viewModel: JarvisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = Dest.fromName(intent?.getStringExtra(EXTRA_DEST))
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            JarvisTheme(mode = settings.themeMode, accent = Color(settings.accentColor)) {
                JarvisRoot(initial)
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun JarvisRoot(initial: Dest) {
        val settings by viewModel.settings.collectAsStateWithLifecycle()
        var destName by rememberSaveable { mutableStateOf(initial.name) }
        val dest = Dest.fromName(destName)
        fun navigate(d: Dest) { destName = d.name }
        fun navigateByName(name: String) { navigate(Dest.fromName(name)) }

        BackHandler(enabled = dest != Dest.HOME) {
            navigate(if (dest.isSubScreen) Dest.HUB else Dest.HOME)
        }

        val showBar = dest !in listOf(Dest.GENERAL)

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (dest == Dest.HOME) settings.assistantName.uppercase()
                            else dest.label
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.primary
                    )
                )
            },
            bottomBar = {
                if (showBar) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        val items = listOf(
                            Dest.HOME to Icons.Filled.Home,
                            Dest.CHAT to Icons.Filled.Chat,
                            Dest.PERSONALIZE to Icons.Filled.Person,
                            Dest.HUB to Icons.Filled.Settings,
                            Dest.DIAGNOSTICS to Icons.Filled.Build
                        )
                        items.forEach { (d, icon) ->
                            NavigationBarItem(
                                selected = dest == d || (d == Dest.HUB && dest.isSubScreen),
                                onClick = { navigate(d) },
                                icon = { Icon(icon, contentDescription = d.label) },
                                label = { Text(d.label) }
                            )
                        }
                    }
                }
            }
        ) { padding ->
            val mod = Modifier.padding(padding)
            androidx.compose.foundation.layout.Box(mod) {
            when (dest) {
                Dest.HOME -> HomeScreen(viewModel, ::navigateByName)
                Dest.CHAT -> {
                    val messages by viewModel.messages.collectAsStateWithLifecycle()
                    val state by viewModel.assistantState.collectAsStateWithLifecycle()
                    val partialUser by viewModel.partialUserText.collectAsStateWithLifecycle()
                    val partialAssistant by viewModel.partialAssistantText.collectAsStateWithLifecycle()
                    val wakeActive by viewModel.wakeWordActive.collectAsStateWithLifecycle()
                    val chatContext = androidx.compose.ui.platform.LocalContext.current
                    var missing by androidx.compose.runtime.remember {
                        mutableStateOf(
                            br.com.jarvis.ui.JarvisPermissions.missing(chatContext)
                                .map(br.com.jarvis.ui.JarvisPermissions::explanation)
                        )
                    }
                    val chatLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
                    androidx.compose.runtime.DisposableEffect(chatLifecycle) {
                        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                missing = br.com.jarvis.ui.JarvisPermissions.missing(chatContext)
                                    .map(br.com.jarvis.ui.JarvisPermissions::explanation)
                            }
                        }
                        chatLifecycle.lifecycle.addObserver(observer)
                        onDispose { chatLifecycle.lifecycle.removeObserver(observer) }
                    }
                    val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
                    ) {
                        missing = br.com.jarvis.ui.JarvisPermissions.missing(chatContext)
                            .map(br.com.jarvis.ui.JarvisPermissions::explanation)
                    }
                    ChatScreen(
                        messages = messages,
                        assistantState = state,
                        partialUserText = partialUser,
                        partialAssistantText = partialAssistant,
                        wakeWordActive = wakeActive,
                        missingPermissions = missing,
                        onRequestPermissions = {
                            val m = br.com.jarvis.ui.JarvisPermissions.missing(chatContext)
                            if (m.isNotEmpty()) permLauncher.launch(m.toTypedArray())
                        },
                        onMicrophoneTap = { viewModel.onMicrophoneTap() },
                        onSendText = { viewModel.sendText(it) },
                        modifier = Modifier
                    )
                }
                Dest.PERSONALIZE -> PersonalizationScreen(viewModel)
                Dest.HUB -> SettingsHubScreen(viewModel, ::navigateByName)
                Dest.DIAGNOSTICS -> DiagnosticsScreen(viewModel)
                Dest.AI -> AiSettingsScreen(viewModel)
                Dest.VOICE -> VoiceSettingsScreen(viewModel)
                Dest.ANDROID -> AndroidControlScreen(viewModel)
                Dest.HISTORY -> HistoryScreen(viewModel)
                Dest.ABOUT -> AboutScreen(viewModel)
                Dest.GENERAL -> {
                    val wakeActive by viewModel.wakeWordActive.collectAsStateWithLifecycle()
                    SettingsScreen(
                        settings = settings,
                        wakeWordActive = wakeActive,
                        onUpdate = { t -> viewModel.updateSettings(t) },
                        onWakeWordToggle = { e -> viewModel.setWakeWordEnabled(e) },
                        onOverlayToggle = { e -> viewModel.setOverlayEnabled(e) },
                        onTestVoice = { viewModel.testVoice() },
                        onClearHistory = { viewModel.clearHistory() },
                        onBack = { navigate(Dest.HUB) }
                    )
                }
            }
            }
        }
    }

    companion object {
        const val EXTRA_DEST = "jarvis_dest"
    }
}
