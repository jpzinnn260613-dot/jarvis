package br.com.jarvis

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.jarvis.ui.JarvisViewModel
import br.com.jarvis.ui.SettingsScreen
import br.com.jarvis.ui.theme.JarvisTheme

/**
 * Activity de configurações referenciada em
 * res/xml/voice_interaction_service.xml (`android:settingsActivity`):
 * é esta tela que o sistema abre quando o usuário toca engranagem do Jarvis
 * em "Apps padrão → Assistente digital".
 */
class SettingsActivity : ComponentActivity() {

    private val viewModel: JarvisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JarvisTheme {
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val wakeWordActive by viewModel.wakeWordActive.collectAsStateWithLifecycle()

                SettingsScreen(
                    settings = settings,
                    wakeWordActive = wakeWordActive,
                    onUpdate = { transform -> viewModel.updateSettings(transform) },
                    onWakeWordToggle = { enabled -> viewModel.setWakeWordEnabled(enabled) },
                    onOverlayToggle = { enabled -> viewModel.setOverlayEnabled(enabled) },
                    onTestVoice = { viewModel.testVoice() },
                    onClearHistory = { viewModel.clearHistory() },
                    onBack = { finish() }
                )
            }
        }
    }
}
