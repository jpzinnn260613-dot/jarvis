package br.com.jarvis.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import br.com.jarvis.ai.AiClient
import br.com.jarvis.ai.AiDiagnosticsStore
import br.com.jarvis.ai.AiTestResult
import br.com.jarvis.assistant.AssistantEngine
import br.com.jarvis.assistant.JarvisState
import br.com.jarvis.data.ConversationStore
import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.SettingsRepository
import br.com.jarvis.service.OverlayService
import br.com.jarvis.service.WakeWordService
import br.com.jarvis.voice.TtsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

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
    val aiDiagnostics = AiDiagnosticsStore.state
    val sttDiagnostics = br.com.jarvis.voice.stt.SttDiagnosticsStore.state
    val audioCapturing = JarvisState.audioCapturing
    val audioLevel = JarvisState.audioLevel

    /** Progresso do download do modelo Whisper (null = parado). */
    private val _whisperDownloadProgress = MutableStateFlow<Float?>(null)
    val whisperDownloadProgress: StateFlow<Float?> = _whisperDownloadProgress.asStateFlow()
    private val _whisperDownloadError = MutableStateFlow<String?>(null)
    val whisperDownloadError: StateFlow<String?> = _whisperDownloadError.asStateFlow()

    fun downloadWhisperModel() {
        if (_whisperDownloadProgress.value != null) return
        val size = SettingsRepository.current().whisperModelSize
        _whisperDownloadProgress.value = 0f
        _whisperDownloadError.value = null
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = br.com.jarvis.voice.stt.WhisperModelStore.download(
                getApplication(), size
            ) { p -> _whisperDownloadProgress.value = p }
            _whisperDownloadProgress.value = null
            if (!ok) {
                _whisperDownloadError.value =
                    "Não consegui baixar o modelo agora. Verifique sua conexão e tente de novo."
            }
        }
    }

    private val _aiTestResult = MutableStateFlow<AiTestResult?>(null)
    val aiTestResult: StateFlow<AiTestResult?> = _aiTestResult.asStateFlow()
    private val _aiTesting = MutableStateFlow(false)
    val aiTesting: StateFlow<Boolean> = _aiTesting.asStateFlow()

    private val _voices = MutableStateFlow<List<String>>(emptyList())
    val voices: StateFlow<List<String>> = _voices.asStateFlow()

    init {
        // Voz configurada vale na hora: velocidade/pitch/volume/voz/idioma.
        viewModelScope.launch {
            settings.collect { s ->
                TtsManager.applySettings(s.ttsRate, s.ttsPitch, s.ttsVolume, s.ttsVoiceName, s.languageTag)
            }
        }
        refreshVoices()
    }

    fun refreshVoices() {
        _voices.value = TtsManager.availableVoices()
    }

    fun testAiConnection() {
        if (_aiTesting.value) return
        _aiTesting.value = true
        viewModelScope.launch {
            _aiTestResult.value = AiClient.testConnection(SettingsRepository.current())
            _aiTesting.value = false
        }
    }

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
