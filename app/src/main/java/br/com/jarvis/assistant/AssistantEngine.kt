package br.com.jarvis.assistant

import android.content.Context
import android.speech.SpeechRecognizer
import android.util.Log
import br.com.jarvis.ai.AiClient
import br.com.jarvis.ai.AiException
import br.com.jarvis.data.ConversationStore
import br.com.jarvis.data.SettingsRepository
import br.com.jarvis.voice.SpeechManager
import br.com.jarvis.voice.TtsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer

/**
 * Cérebro da conversa: escuta → pergunta à IA (streaming) → fala por frases →
 * executa a ação em JSON, se houver → escuta de novo por alguns segundos
 * (conversa contínua, sem precisar dizer "Jarvis" outra vez).
 *
 * Interrupção: tocar na bolha/BOTÃO cancela a conversa na hora. Falar
 * "para" funciona na escuta contínua (o microfone não escuta enquanto o
 * TTS fala para não ouvir a própria voz — esse é o motivo do toque).
 */
object AssistantEngine {

    private const val TAG = "JarvisEngine"
    private const val MAX_ROUNDS = 3
    private const val LISTEN_TIMEOUT_MS = 15_000L

    private lateinit var appContext: Context
    private lateinit var speech: SpeechManager
    private lateinit var executor: ActionExecutor
    private lateinit var capture: br.com.jarvis.voice.AudioCapture
    private lateinit var sherpaTranscriber: br.com.jarvis.voice.stt.SherpaWhisperTranscriber
    private lateinit var cloudTranscriber: br.com.jarvis.voice.stt.CloudWhisperTranscriber

    /** Última falha de transcrição (para falar a mensagem específica, nunca um genérico). */
    @Volatile
    private var lastSttFailure: br.com.jarvis.voice.stt.TranscriptionResult.Failure? = null

    // Escopo próprio do app: sobrevive à Activity e à VoiceInteractionSession
    // (o hide() da sessão encerra a sessão, mas não esta conversa).
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var job: Job? = null

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        TtsManager.init(appContext)
        SettingsRepository.current().let { s ->
            TtsManager.applySettings(s.ttsRate, s.ttsPitch, s.ttsVolume, s.ttsVoiceName, s.languageTag)
        }
        speech = SpeechManager(appContext) { SettingsRepository.current().languageTag }
        capture = br.com.jarvis.voice.AudioCapture(appContext)
        sherpaTranscriber = br.com.jarvis.voice.stt.SherpaWhisperTranscriber(appContext)
        cloudTranscriber = br.com.jarvis.voice.stt.CloudWhisperTranscriber()
        executor = ActionExecutor(appContext) { prompt -> askConfirmation(prompt) }
        initialized = true
    }

    fun isActive(): Boolean = job?.isActive == true

    /** Começa (ou continua) uma conversa ouvindo pelo microfone. */
    fun startConversation() {
        if (!initialized || isActive()) return
        job = scope.launch { runConversation(initialText = null) }
    }

    /** Começa uma conversa a partir de um texto digitado no chat. */
    fun sendText(text: String) {
        if (!initialized) return
        interrupt()
        job = scope.launch { runConversation(initialText = text) }
    }

    /** Toque na bolha flutuante / botão de microfone: interrompe ou começa. */
    fun onBubbleTap() {
        if (isActive()) interrupt() else startConversation()
    }

    fun interrupt() {
        job?.cancel()
        job = null
        TtsManager.stop()
        JarvisState.setState(AssistantState.IDLE)
        JarvisState.resetConversationText()
    }

    /** Botão "testar voz" das Configurações. */
    fun testVoice() {
        if (!initialized || isActive()) return
        job = scope.launch {
            try {
                val s = SettingsRepository.current()
                val name = s.assistantName.ifBlank { "Jarvis" }
                val who = s.userName.ifBlank { "senhor" }
                speakAndWait("Olá, $who. Sou o $name. Sua voz está funcionando.")
            } catch (e: CancellationException) {
                throw e
            } finally {
                JarvisState.setState(AssistantState.IDLE)
                JarvisState.resetConversationText()
            }
        }
    }

    // ------------------------------------------------------------ conversa

    private suspend fun runConversation(initialText: String?) {
        var currentText = initialText
        var rounds = 0
        try {
            while (true) {
                rounds++
                val heard = currentText ?: listenOnce()
                currentText = null
                if (heard == null) {
                    // Falha de escuta/transcrição na 1a rodada: fala o motivo
                    // ESPECÍFICO (captura, transcrição, rede, chave, modelo) —
                    // nunca um "não entendi" genérico para falha técnica.
                    if (rounds == 1 && initialText == null) {
                        val msg = lastSttFailure?.userMessage
                            ?: speech.lastErrorCode?.let { speechErrorMessage(it) }
                        if (msg != null) runCatching { speakAndWait(msg) }
                    }
                    break
                }

                val userText = stripWakeWord(heard)
                if (userText.isBlank()) break
                if (isStopCommand(userText)) {
                    TtsManager.stop()
                    break
                }

                // 1) Comandos determinísticos do aparelho/hora: sem IA, sem rede.
                // 2) O resto vai para a IA (que pode devolver JSON de ação).
                val settingsNow = SettingsRepository.current()
                val reply: String? = when (val local = CommandInterpreter.interpret(heard, settingsNow.wakeWord)) {
                    is CommandInterpreter.LocalCommand.DeviceAction -> {
                        ConversationStore.addUser(userText)
                        val result = executor.execute(local.json)
                        ConversationStore.addAssistant(result)
                        speakAndWait(result)
                        result
                    }
                    is CommandInterpreter.LocalCommand.Spoken -> {
                        ConversationStore.addUser(userText)
                        val spoken = settingsNow.userName.ifBlank { null }
                            ?.let { local.text.replace("senhor", it) } ?: local.text
                        ConversationStore.addAssistant(spoken)
                        speakAndWait(spoken)
                        spoken
                    }
                    CommandInterpreter.LocalCommand.Unknown -> {
                        ConversationStore.addUser(userText)
                        askAiAndSpeak()
                    }
                }
                if (reply == null) break // erro já falado (chave, rede, limite...)

                if (!SettingsRepository.current().continuousConversation) break
                if (rounds >= MAX_ROUNDS) break
                delay(250) // conversa contínua: já volta a escutar, sem "Jarvis"
            }
        } catch (e: CancellationException) {
            TtsManager.stop()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro inesperado na conversa", e)
            runCatching { speakAndWait("Algo deu errado, senhor. Tente de novo.") }
        } finally {
            if (JarvisState.state.value != AssistantState.ERROR) {
                JarvisState.setState(AssistantState.IDLE)
            }
            JarvisState.resetConversationText()
        }
    }

    /** Detecta resposta-ação mesmo se o modelo envolver em cerca de codigo. */
    private fun isJsonStart(text: String): Boolean {
        val clean = text.trimStart().removePrefix("```json").removePrefix("```").trimStart()
        return clean.startsWith("{")
    }

    private fun speechErrorMessage(code: Int): String? = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "Nao captei o que voce disse, senhor. Tente de novo."
        SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_CLIENT ->
            "Tive um problema com o microfone agora. Tente de novo."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Estou sem conexao para ouvir voce agora."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Preciso da permissao de microfone para ouvir voce. Abra as permissoes do Jarvis."
        else -> null
    }

    /**
     * Escuta um comando pelo motor resolvido:
     * - SYSTEM: SpeechRecognizer (com parciais ao vivo, comportamento original);
     * - SHERPA_WHISPER / CLOUD_WHISPER: captura via AudioCapture (com indicador
     *   de microfone ativo) e transcreve o áudio completo.
     * Transcrição vazia nunca é devolvida — vira [lastSttFailure] específico.
     */
    private suspend fun listenOnce(): String? {
        JarvisState.setState(AssistantState.LISTENING)
        JarvisState.setPartialUser("")
        lastSttFailure = null
        val settings = SettingsRepository.current()
        val modelPresent = br.com.jarvis.voice.stt.WhisperModelStore.isDownloaded(
            appContext, settings.whisperModelSize
        )
        val resolved = br.com.jarvis.voice.stt.SttEngineResolver.resolve(settings, modelPresent)
        br.com.jarvis.voice.stt.SttDiagnosticsStore.update {
            it.copy(
                configuredEngine = settings.sttEngine,
                effectiveEngine = resolved.engine,
                fallbackReason = resolved.fallbackReason,
                sherpaModelPresent = modelPresent
            )
        }

        if (resolved.engine == br.com.jarvis.data.SttEngineId.SYSTEM) {
            val heard = withTimeoutOrNull(LISTEN_TIMEOUT_MS) { speech.listen() }
            JarvisState.setPartialUser("")
            val text = heard?.trim()?.takeIf { it.isNotEmpty() }
            if (text != null) {
                br.com.jarvis.voice.stt.SttDiagnosticsStore.onSuccess(
                    settings.sttEngine, resolved.engine, resolved.fallbackReason, modelPresent,
                    br.com.jarvis.voice.stt.TranscriptionResult.Success(
                        text, br.com.jarvis.data.SttEngineId.SYSTEM, 0, settings.sttLanguage
                    )
                )
            }
            return text
        }

        // Motores Whisper: captura completa primeiro, transcrição depois.
        JarvisState.setAudioCapturing(true)
        JarvisState.setPartialUser("Gravando áudio…")
        br.com.jarvis.voice.stt.SttDiagnosticsStore.update { it.copy(capturing = true) }
        val captureResult = try {
            capture.record(
                maxDurationMs = settings.maxRecordingSec.coerceIn(5, 60) * 1000L,
                silenceEndMs = settings.silenceEndMs.coerceIn(600, 3000).toLong(),
                onLevel = { JarvisState.setAudioLevel(it) }
            )
        } catch (e: CancellationException) {
            JarvisState.setAudioCapturing(false)
            br.com.jarvis.voice.stt.SttDiagnosticsStore.update { it.copy(capturing = false) }
            throw e
        }
        JarvisState.setAudioCapturing(false)
        br.com.jarvis.voice.stt.SttDiagnosticsStore.update { it.copy(capturing = false) }
        JarvisState.setPartialUser("")

        val audio = when (captureResult) {
            is br.com.jarvis.voice.CaptureResult.Success -> captureResult.audio
            br.com.jarvis.voice.CaptureResult.PermissionDenied -> {
                failStt(settings, resolved, modelPresent, br.com.jarvis.voice.stt.SttFailureKind.PERMISSION_DENIED, "Permissão de microfone negada na captura")
                return null
            }
            br.com.jarvis.voice.CaptureResult.EmptyAudio -> {
                failStt(settings, resolved, modelPresent, br.com.jarvis.voice.stt.SttFailureKind.EMPTY_AUDIO, "Captura sem fala audível")
                return null
            }
            is br.com.jarvis.voice.CaptureResult.InitFailed -> {
                failStt(settings, resolved, modelPresent, br.com.jarvis.voice.stt.SttFailureKind.UNAVAILABLE, captureResult.detail)
                return null
            }
        }

        val result = if (resolved.engine == br.com.jarvis.data.SttEngineId.SHERPA_WHISPER) {
            sherpaTranscriber.transcribe(audio, settings)
        } else {
            cloudTranscriber.transcribe(audio, settings)
        }
        return when (result) {
            is br.com.jarvis.voice.stt.TranscriptionResult.Success -> {
                br.com.jarvis.voice.stt.SttDiagnosticsStore.onSuccess(
                    settings.sttEngine, resolved.engine, resolved.fallbackReason, modelPresent, result
                )
                result.text
            }
            is br.com.jarvis.voice.stt.TranscriptionResult.Failure -> {
                lastSttFailure = result
                br.com.jarvis.voice.stt.SttDiagnosticsStore.onFailure(
                    settings.sttEngine, resolved.engine, resolved.fallbackReason, modelPresent, result
                )
                Log.w(TAG, "STT falhou (${result.kind}): ${result.message}")
                null
            }
        }
    }

    private fun failStt(
        settings: br.com.jarvis.data.JarvisSettings,
        resolved: br.com.jarvis.voice.stt.ResolvedSttEngine,
        modelPresent: Boolean,
        kind: br.com.jarvis.voice.stt.SttFailureKind,
        detail: String
    ) {
        val failure = br.com.jarvis.voice.stt.TranscriptionResult.Failure(kind, detail, engine = resolved.engine)
        lastSttFailure = failure
        br.com.jarvis.voice.stt.SttDiagnosticsStore.onFailure(
            settings.sttEngine, resolved.engine, resolved.fallbackReason, modelPresent, failure
        )
        Log.w(TAG, "STT falhou (${failure.kind}): ${failure.message}")
    }

    /**
     * Pergunta à IA com streaming. Fala cada frase completa assim que ela
     * chega; se a resposta for um JSON de ação, executa a ação em vez de
     * falar o JSON. Devolve a resposta final (já falada) ou null em erro.
     */
    private suspend fun askAiAndSpeak(): String? {
        val settings = SettingsRepository.current()
        val history = ConversationStore.contextForAi()

        JarvisState.setState(AssistantState.THINKING)
        JarvisState.setPartialAssistant("")

        val full = StringBuilder()
        val pendingSentence = StringBuilder()
        var jsonMode = false

        try {
            AiClient.streamChat(settings, history).collect { delta ->
                currentCoroutineContext().ensureActive()
                full.append(delta)
                JarvisState.setPartialAssistant(full.toString().trim())

                if (!jsonMode) {
                    if (isJsonStart(full.toString())) {
                        // Resposta de ação: não falar; o JSON será executado no fim.
                        jsonMode = true
                    } else {
                        pendingSentence.append(delta)
                        drainSentences(pendingSentence, force = false).forEach { sentence ->
                            JarvisState.setState(AssistantState.SPEAKING)
                            TtsManager.speak(sentence)
                        }
                    }
                }
            }
        } catch (e: AiException) {
            Log.w(TAG, "Erro da IA (${e.httpCode}): ${e.userMessage}")
            JarvisState.setState(AssistantState.ERROR)
            JarvisState.setError(e.userMessage)
            ConversationStore.addAssistant(e.userMessage)
            JarvisState.setPartialAssistant("")
            runCatching { speakAndWait(e.userMessage) }
            return null
        }

        val answer = full.toString().trim()
        if (answer.isBlank()) {
            val message = "Não consegui obter uma resposta. Tente de novo."
            ConversationStore.addAssistant(message)
            runCatching { speakAndWait(message) }
            return null
        }

        if (jsonMode || isJsonStart(answer)) {
            JarvisState.setState(AssistantState.THINKING)
            val result = executor.execute(answer)
            ConversationStore.addAssistant(result)
            JarvisState.setPartialAssistant(result)
            speakAndWait(result)
            return result
        }

        // Fala o que sobrou do buffer (última frase sem pontuação final).
        drainSentences(pendingSentence, force = true).forEach { sentence ->
            JarvisState.setState(AssistantState.SPEAKING)
            TtsManager.speak(sentence)
        }
        if (pendingSentence.isNotBlank()) {
            JarvisState.setState(AssistantState.SPEAKING)
            TtsManager.speak(pendingSentence.toString().trim())
            pendingSentence.clear()
        }

        ConversationStore.addAssistant(answer)
        JarvisState.setState(AssistantState.SPEAKING)
        TtsManager.waitUntilDone()
        return answer
    }

    /** Confirmação por voz para ações sensíveis ("Posso ligar para...? Sim/não"). */
    private suspend fun askConfirmation(prompt: String): Boolean {
        JarvisState.setPartialAssistant(prompt)
        speakAndWait(prompt)
        val answer = listenOnce() ?: return false
        val normalized = normalizeText(answer)
        return normalized.startsWith("sim") ||
            normalized.startsWith("pode") ||
            normalized.startsWith("confirma") ||
            normalized == "yes" ||
            normalized.startsWith("claro")
    }

    private suspend fun speakAndWait(text: String) {
        if (text.isBlank()) return
        JarvisState.setState(AssistantState.SPEAKING)
        TtsManager.awaitReady()
        TtsManager.speak(text, flush = true)
        TtsManager.waitUntilDone()
    }

    // ------------------------------------------------------------- utilidades

    /** Extrai frases completas do buffer; com [force], devolve também o resto. */
    private fun drainSentences(buffer: StringBuilder, force: Boolean): List<String> {
        val sentences = mutableListOf<String>()
        var index = 0
        while (index < buffer.length) {
            val char = buffer[index]
            if (char == '.' || char == '!' || char == '?') {
                val next = buffer.getOrNull(index + 1)
                // Só corta se vier espaço depois (protege "3.5" e "...").
                if (next == null && !force) break
                if (next == ' ' || next == '\n' || next == '\t' || force) {
                    val sentence = buffer.substring(0, index + 1).trim()
                    if (sentence.isNotEmpty()) sentences.add(sentence)
                    buffer.delete(0, index + 1)
                    index = 0
                    continue
                }
            }
            index++
        }
        if (force && buffer.isNotBlank()) {
            sentences.add(buffer.toString().trim())
            buffer.clear()
        }
        return sentences
    }

    private fun stripWakeWord(text: String): String =
        br.com.jarvis.data.TextTools.stripWakeWord(
            text, SettingsRepository.current().wakeWord
        )

    private fun isStopCommand(text: String): Boolean =
        br.com.jarvis.data.TextTools.isStopCommand(text)

    private fun normalizeText(text: String): String =
        br.com.jarvis.data.TextTools.normalize(text)
}
