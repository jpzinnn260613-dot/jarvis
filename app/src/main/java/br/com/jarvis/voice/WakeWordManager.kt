package br.com.jarvis.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Palavra de ativação 100% offline com Vosk.
 *
 * O modelo pt-br pequeno é descompactado de `assets/model` (veja README) e o
 * reconhecedor roda com GRAMÁTICA RESTRITA à palavra de ativação
 * (`["jarvis", "hey jarvis", ..., "[unk]"]`): ele não transcreve conversa,
 * só procura "jarvis" — bem mais leve para a bateria do que o modelo aberto.
 * O `[unk]` é obrigatório: sem ele, sons fora da gramática não geram evento.
 *
 * Se o modelo não estiver no APK, [onError] é chamado uma vez com a mensagem
 * que o WakeWordService fala para o usuário, em vez de falhar em silêncio.
 */
class WakeWordManager(
    private val appContext: Context,
    private val onWakeWord: () -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit = {}
) : RecognitionListener {

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null

    @Volatile
    private var listening = false

    @Volatile
    private var lastWakeAtMs = 0L

    fun start() {
        if (listening) return
        val asset = findModelAsset(appContext)
        if (asset == null) {
            onError(MODEL_MISSING_MESSAGE)
            return
        }
        if (model != null) {
            startListening()
            return
        }
        runCatching { LibVosk.setLogLevel(LogLevel.WARNINGS) }
        // StorageService descompacta o modelo de assets para o cache e devolve
        // um Model pronto (é o caminho oficial do vosk-android).
        StorageService.unpack(
            appContext,
            asset,
            MODEL_OUTPUT_DIR,
            { unpacked: Model? ->
                model = unpacked
                if (unpacked == null) {
                    onError(MODEL_MISSING_MESSAGE)
                } else {
                    startListening()
                }
            },
            { exception: Exception? ->
                Log.e(TAG, "Falha ao descompactar o modelo Vosk", exception)
                onError(MODEL_MISSING_MESSAGE)
            }
        )
    }

    private fun startListening() {
        val currentModel = model ?: run {
            onError(MODEL_MISSING_MESSAGE)
            return
        }
        try {
            if (recognizer == null) {
                recognizer = try {
                    Recognizer(currentModel, SAMPLE_RATE.toFloat(), GRAMMAR)
                } catch (e: Exception) {
                    // Alguns modelos não têm o token da palavra na gramática;
                    // nesse caso o modelo aberto ainda casa o wake word pelo
                    // texto parcial (tratado em onPartialResult/onResult).
                    Log.w(TAG, "Gramática rejeitada, usando modelo aberto", e)
                    Recognizer(currentModel, SAMPLE_RATE.toFloat())
                }
            }
            speechService?.stop()
            speechService?.shutdown()
            speechService = SpeechService(recognizer, SAMPLE_RATE.toFloat())
            speechService?.startListening(this)
            listening = true
            onReady()
            Log.i(TAG, "Ouvindo palavra de ativação (gramática restrita)")
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao iniciar o Vosk", e)
            onError("Não consegui iniciar a escuta offline. Tente de novo.")
        }
    }

    /** Pausa a escuta (ex.: durante a conversa) sem perder o modelo carregado. */
    fun pause() {
        stopListening()
    }

    fun resume() {
        if (!listening) startListening()
    }

    private fun stopListening() {
        listening = false
        runCatching { speechService?.stop() }
        runCatching { speechService?.shutdown() }
        speechService = null
    }

    fun close() {
        stopListening()
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { model?.close() }
        model = null
    }

    fun isListening(): Boolean = listening

    // ------------------------------------------------------- RecognitionListener

    override fun onPartialResult(hypothesis: String?) {
        if (isWakeWord(extractText(hypothesis))) triggerWakeWord()
    }

    override fun onResult(hypothesis: String?) {
        if (isWakeWord(extractText(hypothesis))) triggerWakeWord()
    }

    override fun onFinalResult(hypothesis: String?) {
        if (isWakeWord(extractText(hypothesis))) triggerWakeWord()
    }

    override fun onError(e: Exception?) {
        Log.e(TAG, "Erro no Vosk", e)
        // Reinicia sozinho: uma falha transitória não pode matar a escuta.
        listening = false
        if (model != null) startListening()
    }

    override fun onTimeout() {
        if (listening) {
            runCatching {
                speechService?.stop()
                speechService?.startListening(this)
            }
        }
    }

    // ------------------------------------------------------------ utilidades

    private fun triggerWakeWord() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeAtMs < WAKE_DEBOUNCE_MS) return
        lastWakeAtMs = now
        // Libera o microfone ANTES de abrir a conversa (senão o
        // SpeechRecognizer disputa o microfone com o Vosk).
        pause()
        onWakeWord()
    }

    private fun extractText(hypothesis: String?): String {
        if (hypothesis.isNullOrBlank()) return ""
        return runCatching {
            val json = JSONObject(hypothesis)
            json.optString("partial").ifBlank { json.optString("text") }
        }.getOrDefault(hypothesis)
    }

    private fun isWakeWord(text: String): Boolean {
        val normalized = text.lowercase().replace(Regex("[^a-zà-ÿ ]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty() || normalized.contains("[unk]")) return false
        // Formato com espaços removidos também casa ("heyjarvis", "jar va...").
        val compact = normalized.replace(" ", "")
        return WAKE_VARIANTS.any { variant ->
            normalized.contains(variant) || compact.contains(variant.replace(" ", ""))
        }
    }

    companion object {
        private const val TAG = "JarvisWakeWord"
        private const val SAMPLE_RATE = 16_000
        private const val MODEL_OUTPUT_DIR = "model_pt"
        private const val WAKE_DEBOUNCE_MS = 3_000L

        const val MODEL_MISSING_MESSAGE =
            "O modelo de voz offline não foi encontrado. Baixe o modelo pequeno em português " +
                "e coloque na pasta model dentro dos assets do aplicativo, depois reinstale."

        // ATENÇÃO: StorageService.unpack espera o nome da pasta em assets/.
        private val MODEL_ASSETS = listOf("model", "vosk-model-small-pt-0.3", "vosk-model-small-pt")

        private val GRAMMAR = "[\"jarvis\", \"hey jarvis\", \"ei jarvis\", \"jarva\", \"jarvis jarvis\", \"[unk]\"]"

        private val WAKE_VARIANTS = listOf(
            "jarvis", "hey jarvis", "ei jarvis", "jarva", "jardis", "jarvys"
        )

        /** Pasta do modelo em assets, ou null se o modelo não veio no APK. */
        fun findModelAsset(context: Context): String? {
            return MODEL_ASSETS.firstOrNull { name ->
                runCatching {
                    val entries = context.assets.list(name)
                    !entries.isNullOrEmpty()
                }.getOrDefault(false)
            }
        }

        fun isModelAvailable(context: Context): Boolean = findModelAsset(context) != null
    }
}
