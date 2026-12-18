package br.com.jarvis.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * TextToSpeech nativo em pt-BR.
 *
 * O [AssistantEngine] fala frase por frase conforme o streaming da IA chega:
 * cada frase completa vira uma chamada a [speak] com QUEUE_ADD, então a voz
 * começa antes de a resposta inteira existir.
 */
object TtsManager {

    private const val TAG = "JarvisTTS"
    private val ptBr: Locale = Locale("pt", "BR")

    private var tts: TextToSpeech? = null
    private val pendingUtterances = AtomicInteger(0)
    private val beforeReady = mutableListOf<String>()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    @Volatile
    private var languageError: String? = null

    fun init(context: Context) {
        if (tts != null) return
        val engine = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = runCatching {
                    tts?.setLanguage(ptBr)
                }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                if (result == TextToSpeech.LANG_MISSING_DATA ||
                    result == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    languageError = "Voz em português não disponível neste aparelho."
                    Log.e(TAG, languageError!!)
                }
                tts?.setSpeechRate(1.0f)
                tts?.setPitch(1.0f)
                _ready.value = true
                synchronized(beforeReady) {
                    val queued = beforeReady.toList()
                    beforeReady.clear()
                    queued.forEachIndexed { index, text ->
                        speakInternal(text, flush = index == 0 && queued.size == 1)
                    }
                }
            } else {
                Log.e(TAG, "TextToSpeech falhou na inicialização: $status")
            }
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                utteranceFinished()
            }

            @Deprecated("Compatibilidade com APIs antigas")
            override fun onError(utteranceId: String?) {
                utteranceFinished()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                utteranceFinished()
            }
        })
        tts = engine
    }

    private fun utteranceFinished() {
        val remaining = pendingUtterances.decrementAndGet()
        if (remaining <= 0) {
            pendingUtterances.set(0)
            _speaking.value = false
        }
    }

    /** Fala um trecho. Com [flush] = true interrompe qualquer fala anterior. */
    fun speak(text: String, flush: Boolean = false) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (flush) stop()
        if (!_ready.value) {
            synchronized(beforeReady) { beforeReady.add(clean) }
            _speaking.value = true
            return
        }
        speakInternal(clean, flush = false)
    }

    private fun speakInternal(text: String, flush: Boolean) {
        val engine = tts ?: return
        pendingUtterances.incrementAndGet()
        _speaking.value = true
        val params = Bundle()
        val utteranceId = "jarvis-${System.nanoTime()}"
        val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val result = engine.speak(text, queueMode, params, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            // Não deixar o contador preso: sem isso o engine esperaria para sempre.
            utteranceFinished()
            Log.e(TAG, "Falha ao falar: \"$text\"")
        }
    }

    fun stop() {
        synchronized(beforeReady) { beforeReady.clear() }
        tts?.stop()
        pendingUtterances.set(0)
        _speaking.value = false
    }

    fun isSpeaking(): Boolean = _speaking.value || (tts?.isSpeaking == true)

    /** Espera a fila de falas esvaziar (com teto para nunca travar a conversa). */
    suspend fun waitUntilDone(timeoutMs: Long = 30_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        // Pequena folga: o TTS leva alguns ms entre speak() e começar a falar.
        delay(120)
        while (System.currentTimeMillis() < deadline) {
            if (!isSpeaking()) break
            delay(120)
        }
        if (isSpeaking()) stop()
    }

    suspend fun awaitReady(timeoutMs: Long = 5_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!_ready.value && System.currentTimeMillis() < deadline) {
            delay(100)
        }
    }

    fun languageError(): String? = languageError
}
