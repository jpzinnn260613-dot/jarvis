package br.com.jarvis

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.jarvis.ui.ChatScreen
import br.com.jarvis.ui.JarvisPermissions
import br.com.jarvis.ui.JarvisViewModel
import br.com.jarvis.ui.theme.JarvisTheme

class MainActivity : ComponentActivity() {

    private val viewModel: JarvisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JarvisTheme {
                JarvisRoot()
            }
        }
    }

    // A Activity de configurações do sistema (voice_interaction_service.xml)
    // aponta para SettingsActivity; o ícone aqui abre a mesma tela.
    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @androidx.compose.runtime.Composable
    private fun JarvisRoot() {
        val context = LocalContext.current
        val messages by viewModel.messages.collectAsStateWithLifecycle()
        val assistantState by viewModel.assistantState.collectAsStateWithLifecycle()
        val partialUserText by viewModel.partialUserText.collectAsStateWithLifecycle()
        val partialAssistantText by viewModel.partialAssistantText.collectAsStateWithLifecycle()
        val wakeWordActive by viewModel.wakeWordActive.collectAsStateWithLifecycle()

        var missingPermissions by remember {
            mutableStateOf(JarvisPermissions.missing(context).map(JarvisPermissions::explanation))
        }

        // Reavalia ao voltar de Configurações/permissões do sistema.
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    missingPermissions =
                        JarvisPermissions.missing(context).map(JarvisPermissions::explanation)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            missingPermissions =
                JarvisPermissions.missing(context).map(JarvisPermissions::explanation)
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("JARVIS") },
                    actions = {
                        IconButton(onClick = { openSettings() }) {
                            Icon(
                                Icons.Filled.Settings,
                                contentDescription = "Configurações do Jarvis"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.primary
                    )
                )
            }
        ) { padding ->
            ChatScreen(
                messages = messages,
                assistantState = assistantState,
                partialUserText = partialUserText,
                partialAssistantText = partialAssistantText,
                wakeWordActive = wakeWordActive,
                missingPermissions = missingPermissions,
                onRequestPermissions = {
                    val missing = JarvisPermissions.missing(context)
                    if (missing.isNotEmpty()) {
                        permissionLauncher.launch(missing.toTypedArray())
                    }
                },
                onMicrophoneTap = { viewModel.onMicrophoneTap() },
                onSendText = { viewModel.sendText(it) },
                modifier = Modifier.padding(padding)
            )
        }
    }
}
