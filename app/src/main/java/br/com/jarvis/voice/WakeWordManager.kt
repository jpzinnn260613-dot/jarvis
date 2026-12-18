package br.com.jarvis.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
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
 * O modelo pt-br pequeno é descompactado de `assets/model` (veja README)
 * pelo StorageService — que EXIGE o arquivo `assets/model/uuid` (gerado no
 * build, ver generateVoskModelUuid no app/build.gradle.kts) — e o reconhecedor
 * roda com o modelo ABERTO a 16 kHz: "jarvis" não existe no vocabulário do
 * modelo e o Vosk ignora palavras de gramática fora do vocabulário, então
 * gramática restrita nunca casaria a palavra. Os parciais do modelo aberto
 * são comparados com fuzzy match em [isWakeWord].
 *
 * Se o modelo não estiver no APK, [onError] é chamado uma vez com a mensagem
 * que o WakeWordService fala para o usuário, em vez de falhar em silêncio.
 */
class WakeWordManager(
    private val appContext: Context,
    private val onWakeWord: () -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit = {},
    wakeWord: String = "Jarvis",
    wakeSensitivity: Int = 70
) : RecognitionListener {

    // Sensibilidade 0..100: estrita (<40), padrão (40..79), relaxada (>=80).
    private val fuzzyShortEdits: Int = when {
        wakeSensitivity < 40 -> 1
        else -> 2
    }
    private val fuzzyTokenEdits: Int = when {
        wakeSensitivity >= 80 -> 2
        else -> 1
    }

    /** Palavra de ativação configurada (normalizada), além das variantes de "jarvis". */
    private val customWakeWord: String =
        wakeWord.trim().lowercase().replace(Regex("[^a-zà-ÿ ]"), "").trim()

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var listening = false

    /** true enquanto um unpack está em andamento (evita cópias concorrentes). */
    @Volatile
    private var unpacking = false

    @Volatile
    private var closed = false

    @Volatile
    private var lastWakeAtMs = 0L

    @Volatile
    private var lastLoggedPartial = ""

    fun start() {
        if (closed || listening) return
        val asset = findModelAsset(appContext)
        if (asset == null) {
            onError(MODEL_MISSING_MESSAGE)
            return
        }
        // Pasta existe não basta: sem uuid/final.mdl o unpack vai falhar.
        // Reporta o que falta em vez de disfarçar com a mensagem genérica.
        val missing = missingModelFiles(appContext, asset)
        if (missing.isNotEmpty()) {
            onError(
                "A pasta do modelo Vosk nos assets está incompleta " +
                    "(faltam: ${missing.joinToString(", ")}). " +
                    "Baixe o modelo pequeno em português para assets/model e recompile."
            )
            return
        }
        if (model != null) {
            startListening()
            return
        }
        if (unpacking) return
        unpacking = true
        runCatching { LibVosk.setLogLevel(LogLevel.WARNINGS) }
        // StorageService descompacta o modelo de assets para o armazenamento
        // externo do app (getExternalFilesDir/<MODEL_OUTPUT_DIR>/<asset>) e
        // devolve um Model pronto. Ele EXIGE o arquivo <asset>/uuid nos
        // assets — o build.gradle gera esse arquivo (generateVoskModelUuid).
        StorageService.unpack(
            appContext,
            asset,
            MODEL_OUTPUT_DIR,
            { unpacked: Model? ->
                unpacking = false
                if (closed) {
                    runCatching { unpacked?.close() }
                    return@unpack
                }
                model = unpacked
                if (unpacked == null) {
                    onError(
                        "O StorageService do Vosk retornou um modelo nulo " +
                            "ao preparar o modelo offline. Tente ativar de novo."
                    )
                } else {
                    startListening()
                }
            },
            { exception: Exception? ->
                unpacking = false
                Log.e(TAG, "Falha ao descompactar o modelo Vosk", exception)
                // Erro REAL, sem máscara: classe + mensagem da exceção.
                onError(
                    "Falha ao preparar o modelo Vosk offline: " +
                        "${exception?.javaClass?.simpleName}: ${exception?.message}"
                )
            }
        )
    }

    private fun startListening() {
        if (closed) return
        val currentModel = model ?: run {
            onError(
                "O modelo Vosk ainda não foi carregado. " +
                    "Ative a escuta em segundo plano de novo."
            )
            return
        }
        try {
            // Libera qualquer SpeechService anterior ANTES de criar outro:
            // no máximo uma instância viva por vez (stop + shutdown).
            stopListening()
            if (recognizer == null) {
                // Modelo ABERTO (sem gramática), de propósito: no código
                // nativo do Vosk (UpdateGrammarFst), palavra de gramática
                // fora do vocabulário do modelo é simplesmente ignorada
                // ("Ignoring word missing in vocabulary") — e "jarvis" NÃO
                // existe no vocabulário do modelo pequeno pt-BR. Com a
                // gramática restrita, a escuta nunca casaria a palavra.
                // Aberto, o parcial transcrito é comparado com fuzzy match
                // em isWakeWord(). O custo é decodificar o modelo inteiro;
                // o modelo pequeno aguenta isso com folga.
                recognizer = Recognizer(currentModel, SAMPLE_RATE.toFloat())
            }
            speechService = SpeechService(recognizer, SAMPLE_RATE.toFloat())
            speechService?.startListening(this)
            listening = true
            onReady()
            Log.i(TAG, "Ouvindo palavra de ativação (modelo aberto, 16 kHz)")
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao iniciar o Vosk", e)
            listening = false
            onError(
                "Falha ao iniciar a escuta offline: " +
                    "${e.javaClass.simpleName}: ${e.message}"
            )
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
        closed = true
        unpacking = false
        mainHandler.removeCallbacksAndMessages(null)
        stopListening()
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { model?.close() }
        model = null
    }

    fun isListening(): Boolean = listening

    // ------------------------------------------------------- RecognitionListener

    override fun onPartialResult(hypothesis: String?) {
        val text = extractText(hypothesis)
        // Diagnóstico em campo: logcat -s JarvisWakeWord mostra o que o
        // modelo aberto transcreveu para "Jarvis" no aparelho do usuário.
        if (text.isNotEmpty() && text != lastLoggedPartial) {
            lastLoggedPartial = text
            Log.d(TAG, "parcial Vosk: \"$text\"")
        }
        if (isWakeWord(text)) triggerWakeWord()
    }

    override fun onResult(hypothesis: String?) {
        if (isWakeWord(extractText(hypothesis))) triggerWakeWord()
    }

    override fun onFinalResult(hypothesis: String?) {
        if (isWakeWord(extractText(hypothesis))) triggerWakeWord()
    }

    override fun onError(e: Exception?) {
        Log.e(TAG, "Erro no Vosk", e)
        if (closed) return
        // Libera o SpeechService com erro ANTES de criar outro (nunca dois
        // vivos) e reinicia com 1s de folga: uma falha transitória do
        // microfone não pode virar loop de recriação em sequência.
        stopListening()
        if (model != null) {
            mainHandler.postDelayed({ startListening() }, 1_000L)
        }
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
            .split(" ")
            .filter { it.isNotEmpty() && it != "unk" }
            .joinToString(" ")
        if (normalized.isEmpty()) return false

        // Palavras-alvo: as variantes históricas de "jarvis" + a palavra
        // configurada pelo usuário (com "ei/hey <palavra>").
        val targets = mutableListOf<String>()
        targets += WAKE_VARIANTS
        if (customWakeWord.isNotBlank() && customWakeWord != "jarvis") {
            targets += listOf(customWakeWord, "hey $customWakeWord", "ei $customWakeWord")
            customWakeWord.split(" ").firstOrNull()?.let { targets += it }
        }
        val compact = normalized.replace(" ", "")
        if (targets.any { variant ->
                normalized.contains(variant) || compact.contains(variant.replace(" ", ""))
            }
        ) {
            return true
        }

        // Fuzzy: enunciado curto inteiro (≤2 edições) ou token longo (≤1 edição),
        // contra "jarvis" e contra a palavra personalizada.
        val fuzzyTargets = listOf("jarvis", customWakeWord.replace(" ", ""))
            .filter { it.isNotBlank() }
        if (fuzzyTargets.any { t ->
                compact.length in 5..10 && levenshtein(compact, t) <= fuzzyShortEdits
            }
        ) {
            return true
        }
        return normalized.split(" ").any { token ->
            token.length >= 6 && fuzzyTargets.any { t -> levenshtein(token, t) <= fuzzyTokenEdits }
        }
    }

    /** Distância de Levenshtein clássica (programação dinâmica, texto curto). */
    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val substitutionCost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(
                    previous[j] + 1,
                    current[j - 1] + 1,
                    previous[j - 1] + substitutionCost
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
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

        private val WAKE_VARIANTS = listOf(
            "jarvis", "hey jarvis", "ei jarvis", "jarva", "jardis", "jarvys",
            "jarbas", "jarda"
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

        /**
         * Arquivos que faltam na pasta [asset] para o modelo ser usável:
         * o `uuid` (exigido pelo StorageService) e os arquivos do layout
         * v1 (final.mdl + mfcc.conf na raiz) ou v2 (am/final.mdl +
         * conf/model.conf) que o loader do Vosk procura.
         */
        fun missingModelFiles(context: Context, asset: String): List<String> {
            val entries = runCatching {
                context.assets.list(asset)?.toList().orEmpty()
            }.getOrDefault(emptyList())
            val missing = mutableListOf<String>()

            if ("uuid" !in entries) missing.add("uuid")

            val isV1 = "final.mdl" in entries && "mfcc.conf" in entries
            val isV2 = "am" in entries && "conf" in entries &&
                runCatching {
                    context.assets.list("$asset/am")?.contains("final.mdl") == true &&
                        context.assets.list("$asset/conf")?.contains("model.conf") == true
                }.getOrDefault(false)
            if (!isV1 && !isV2) {
                missing.add("final.mdl+mfcc.conf (layout v1) ou am/final.mdl+conf/model.conf (layout v2)")
            }
            return missing
        }

        /**
         * true somente se os arquivos COMPLETOS do modelo estão nos assets.
         * Atenção: isto NÃO significa modelo carregado — o carregamento
         * (cópia + Model) só acontece em [WakeWordManager.start], e é o
         * callback onReady/onError do serviço que diz se carregou.
         */
        fun isModelAvailable(context: Context): Boolean {
            val asset = findModelAsset(context) ?: return false
            return missingModelFiles(context, asset).isEmpty()
        }
    }
}
