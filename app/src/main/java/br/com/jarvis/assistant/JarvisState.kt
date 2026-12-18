package br.com.jarvis.assistant

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AssistantState { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

/**
 * Estado global compartilhado entre tela de chat, bolha flutuante e
 * Foreground Service da palavra de ativação. É um objeto simples (sem Hilt)
 * porque o app tem um único processo e um único "cérebro"/conversa.
 */
object JarvisState {

    private val _state = MutableStateFlow(AssistantState.IDLE)
    val state: StateFlow<AssistantState> = _state.asStateFlow()

    /** Trecho parcial reconhecido enquanto o usuário fala. */
    private val _partialUserText = MutableStateFlow("")
    val partialUserText: StateFlow<String> = _partialUserText.asStateFlow()

    /** Texto da IA chegando por streaming (antes de virar histórico). */
    private val _partialAssistantText = MutableStateFlow("")
    val partialAssistantText: StateFlow<String> = _partialAssistantText.asStateFlow()

    /** true enquanto o WakeWordService está ouvindo "Jarvis" em segundo plano. */
    private val _wakeWordActive = MutableStateFlow(false)
    val wakeWordActive: StateFlow<Boolean> = _wakeWordActive.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun setState(newState: AssistantState) {
        _state.value = newState
    }

    fun setPartialUser(text: String) {
        _partialUserText.value = text
    }

    fun setPartialAssistant(text: String) {
        _partialAssistantText.value = text
    }

    fun setWakeWordActive(active: Boolean) {
        _wakeWordActive.value = active
    }

    fun setError(message: String?) {
        _lastError.value = message
        if (message != null) _state.value = AssistantState.ERROR
    }

    fun resetConversationText() {
        _partialUserText.value = ""
        _partialAssistantText.value = ""
    }
}
