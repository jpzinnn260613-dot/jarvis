package br.com.jarvis.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import br.com.jarvis.assistant.JarvisState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Reconhecimento de voz do Android (SpeechRecognizer) em pt-BR.
 *
 * Encapsula o ciclo de vida do SpeechRecognizer (que precisa viver na
 * thread principal e ser destruído após cada uso) numa função suspensível:
 * escuta até o silêncio do usuário e devolve o texto (ou null em erro/silêncio).
 */
class SpeechManager(
    context: Context,
    private val languageTag: () -> String = { PT_BR_TAG }
) {

    private val appContext = context.applicationContext

    /** Último código de erro do SpeechRecognizer (SpeechRecognizer.ERROR_*). */
    @Volatile
    var lastErrorCode: Int? = null
        private set

    suspend fun listen(): String? = withContext(Dispatchers.Main) {
        lastErrorCode = null
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            Log.e(TAG, "SpeechRecognizer não disponível neste aparelho")
            lastErrorCode = SpeechRecognizer.ERROR_CLIENT
            return@withContext null
        }

        suspendCancellableCoroutine<String?> { continuation ->
            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            var resumed = false

            fun finish(text: String?) {
                if (resumed) return
                resumed = true
                runCatching { recognizer.destroy() }
                if (continuation.isActive) continuation.resume(text)
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag())
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag())
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                // Encerra após ~1,5s de silêncio: é o "até o silêncio" do pedido.
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    if (!text.isNullOrEmpty()) JarvisState.setPartialUser(text)
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    finish(text?.takeIf { it.isNotEmpty() })
                }

                override fun onError(error: Int) {
                    lastErrorCode = error
                    Log.w(TAG, "SpeechRecognizer erro=$error")
                    finish(null)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            continuation.invokeOnCancellation {
                resumed = true
                runCatching { recognizer.cancel() }
                runCatching { recognizer.destroy() }
            }

            runCatching {
                recognizer.startListening(intent)
            }.onFailure {
                Log.e(TAG, "Falha ao iniciar SpeechRecognizer", it)
                finish(null)
            }
        }
    }

    companion object {
        private const val TAG = "JarvisSpeech"
        val PT_BR: Locale = Locale("pt", "BR")
        const val PT_BR_TAG = "pt-BR"
    }
}
