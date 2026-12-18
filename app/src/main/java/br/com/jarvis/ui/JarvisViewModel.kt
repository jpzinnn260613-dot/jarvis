package br.com.jarvis.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import br.com.jarvis.assistant.AssistantEngine
import br.com.jarvis.assistant.JarvisState
import br.com.jarvis.data.ConversationStore
import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.SettingsRepository
import br.com.jarvis.service.OverlayService
import br.com.jarvis.service.WakeWordService
import kotlinx.coroutines.flow.StateFlow

/**
 * MVVM sem Hilt: a Activity cria a ViewModel, que expõe os StateFlows dos
 * repositórios singletons e traduz intenções da UI em comandos (começar a
 * conversa, ligar o Foreground Service, mostrar a bolha...).
 */
class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    val settings: StateFlow<JarvisSettings> = SettingsRepository.settings
    val messages = ConversationStore.messages
    val assistantState = JarvisState.state
    val partialUserText = JarvisState.partialUserText
    val partialAssistantText = JarvisState.partialAssistantText
    val wakeWordActive = JarvisState.wakeWordActive
    val lastError = JarvisState.lastError

    fun onMicrophoneTap() = AssistantEngine.onBubbleTap()

    fun sendText(text: String) {
        AssistantEngine.sendText(text)
    }

    fun interrupt() = AssistantEngine.interrupt()

    fun testVoice() = AssistantEngine.testVoice()

    fun clearHistory() = ConversationStore.clear()

    fun updateSettings(transform: (JarvisSettings) -> JarvisSettings) {
        SettingsRepository.update(transform)
    }

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(getApplication(), permission) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Liga/desliga a palavra de ativação. O Foreground Service de microfone
     * (Android 12+) só pode nascer com o app em primeiro plano — exatamente
     * o momento do clique aqui — e depois continua com a tela bloqueada.
     */
    fun setWakeWordEnabled(enabled: Boolean) {
        if (enabled && !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            // A tela mostra a explicação e pede a permissão; o toggle só
            // completa depois que o usuário concede.
            SettingsRepository.update { it.copy(wakeWordEnabled = false) }
            return
        }
        SettingsRepository.update { it.copy(wakeWordEnabled = enabled) }
        if (enabled) {
            WakeWordService.start(getApplication())
        } else {
            WakeWordService.stop(getApplication())
        }
    }

    fun setOverlayEnabled(enabled: Boolean) {
        SettingsRepository.update { it.copy(overlayEnabled = enabled) }
        if (enabled) {
            OverlayService.start(getApplication())
        } else {
            OverlayService.stop(getApplication())
        }
    }
}
