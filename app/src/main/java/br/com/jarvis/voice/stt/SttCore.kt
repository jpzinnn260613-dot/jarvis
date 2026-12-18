package br.com.jarvis.voice.stt

import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.SttEngineId
import br.com.jarvis.voice.AudioAnalysis
import br.com.jarvis.voice.CapturedAudio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Categoria do erro de transcrição — capture, transcrição, rede, chave e modelo NUNCA se misturam. */
enum class SttFailureKind {
    PERMISSION_DENIED, // captura
    EMPTY_AUDIO,           // captura (nada ouvido / só silêncio)
    EMPTY_TRANSCRIPTION,   // transcrição (áudio ok, nenhuma palavra)
    MODEL_MISSING,         // modelo offline ausente/corrompido
    MODEL_DOWNLOAD_FAILED, // download do modelo
    NETWORK,               // conexão (sem internet/timeout)
    API_INVALID_KEY,       // chave da API de transcrição
    API_MODEL_NOT_FOUND,   // modelo da API inexistente
    API_HTTP,              // outro HTTP da API
    UNAVAILABLE            // motor indisponível no aparelho
}

sealed interface TranscriptionResult {
    data class Success(
        val text: String,
        val engine: SttEngineId,
        val processingMs: Long,
        val language: String? = null
    ) : TranscriptionResult

    data class Failure(
        val kind: SttFailureKind,
        val message: String,
        val httpCode: Int? = null,
        val engine: SttEngineId? = null
    ) : TranscriptionResult {

        /** Mensagem específica para falar/mostrar ao usuário. Falha de rede/API nunca vira "não entendi". */
        val userMessage: String get() = when (kind) {
            SttFailureKind.PERMISSION_DENIED ->
                "Preciso da permissão de microfone para ouvir você. Abra as permissões do Jarvis."
            SttFailureKind.EMPTY_AUDIO ->
                "Não captei áudio, senhor. Fale mais perto do microfone e tente de novo."
            SttFailureKind.EMPTY_TRANSCRIPTION ->
                "Ouvi o áudio, mas não reconheci nenhuma palavra. Pode repetir mais perto do microfone?"
            SttFailureKind.MODEL_MISSING ->
                "O modelo de voz offline ainda não foi baixado. Baixe-o na tela de Voz ou use o reconhecimento do sistema."
            SttFailureKind.MODEL_DOWNLOAD_FAILED ->
                "Não consegui baixar o modelo de voz offline agora. Verifique sua conexão e tente de novo."
            SttFailureKind.NETWORK ->
                "Estou sem conexão com a internet para transcrever o áudio agora. Verifique sua rede e tente de novo."
            SttFailureKind.API_INVALID_KEY ->
                "A chave da API de transcrição parece inválida. Confira a chave na tela de Voz."
            SttFailureKind.API_MODEL_NOT_FOUND ->
                "O modelo de transcrição na nuvem não foi encontrado. Confira o nome do modelo na tela de Voz."
            SttFailureKind.API_HTTP ->
                "O serviço de transcrição respondeu com um erro${httpCode?.let { " (HTTP $it)" } ?: ""}. Tente de novo em instantes."
            SttFailureKind.UNAVAILABLE ->
                "O reconhecimento de voz selecionado não está disponível neste aparelho agora."
        }
    }
}

/**
 * Guarda de entrada dos motores Whisper: áudio vazio/curto/silencioso e
 * transcrição vazia são detectados aqui — texto vazio JAMAIS chega ao Gemini.
 */
object SttGuard {

    fun validateAudio(audio: CapturedAudio?, engine: SttEngineId): TranscriptionResult.Failure? {
        if (audio == null || audio.samples.isEmpty()) {
            return TranscriptionResult.Failure(SttFailureKind.EMPTY_AUDIO, "Nenhuma amostra de áudio capturada", engine = engine)
        }
        if (audio.durationMs < 300) {
            return TranscriptionResult.Failure(SttFailureKind.EMPTY_AUDIO, "Áudio curto demais (${audio.durationMs}ms)", engine = engine)
        }
        if (AudioAnalysis.isSilent(audio.rms)) {
            return TranscriptionResult.Failure(SttFailureKind.EMPTY_AUDIO, "Áudio silencioso (RMS=${audio.rms})", engine = engine)
        }
        return null
    }

    fun requireText(rawText: String, engine: SttEngineId, processingMs: Long, language: String?): TranscriptionResult {
        val text = rawText.trim()
        return if (text.isEmpty()) {
            TranscriptionResult.Failure(SttFailureKind.EMPTY_TRANSCRIPTION, "Motor devolveu transcrição vazia", engine = engine)
        } else {
            TranscriptionResult.Success(text, engine, processingMs, language)
        }
    }
}

/** Mapeamento puro de HTTP da API de transcrição para o tipo de falha. */
object CloudSttErrors {
    fun fromHttp(code: Int, engine: SttEngineId = SttEngineId.CLOUD_WHISPER): TranscriptionResult.Failure =
        when (code) {
            401, 403 -> TranscriptionResult.Failure(SttFailureKind.API_INVALID_KEY, "HTTP $code da API de transcrição", code, engine)
            404 -> TranscriptionResult.Failure(SttFailureKind.API_MODEL_NOT_FOUND, "HTTP 404 da API de transcrição", code, engine)
            429, in 500..599 -> TranscriptionResult.Failure(SttFailureKind.NETWORK, "HTTP $code (temporário) da API de transcrição", code, engine)
            else -> TranscriptionResult.Failure(SttFailureKind.API_HTTP, "HTTP $code da API de transcrição", code, engine)
        }

    fun isRetryable(f: TranscriptionResult.Failure): Boolean =
        f.kind == SttFailureKind.NETWORK || (f.httpCode != null && (f.httpCode == 429 || f.httpCode in 500..599))
}

/** Motor efetivamente usado, com o motivo quando houve fallback automático. */
data class ResolvedSttEngine(val engine: SttEngineId, val fallbackReason: String? = null)

/**
 * Resolve o motor pedido nas configurações:
 * - Whisper offline pedido mas modelo ausente -> Sistema (com motivo no diagnóstico)
 * - Whisper na nuvem pedido mas sem chave -> Sistema (com motivo)
 * - Sistema pedido -> Sistema
 */
object SttEngineResolver {

    fun resolve(settings: JarvisSettings, sherpaModelAvailable: Boolean): ResolvedSttEngine =
        when (settings.sttEngine) {
            SttEngineId.SYSTEM -> ResolvedSttEngine(SttEngineId.SYSTEM)
            SttEngineId.SHERPA_WHISPER ->
                if (sherpaModelAvailable) ResolvedSttEngine(SttEngineId.SHERPA_WHISPER)
                else ResolvedSttEngine(
                    SttEngineId.SYSTEM,
                    "Motor Whisper offline selecionado, mas o modelo ${settings.whisperModelSize.label} ainda não foi baixado — usando o reconhecimento do sistema até baixar."
                )
            SttEngineId.CLOUD_WHISPER ->
                if (settings.openAiApiKey.isNotBlank()) ResolvedSttEngine(SttEngineId.CLOUD_WHISPER)
                else ResolvedSttEngine(
                    SttEngineId.SYSTEM,
                    "Motor Whisper na nuvem selecionado, mas nenhuma chave de API foi configurada — usando o reconhecimento do sistema."
                )
        }
}

/** Estado observável da transcrição para diagnóstico (sem dados privados além da última frase do próprio usuário). */
data class SttDiagnostics(
    val configuredEngine: SttEngineId = SttEngineId.SHERPA_WHISPER,
    val effectiveEngine: SttEngineId = SttEngineId.SYSTEM,
    val fallbackReason: String? = null,
    val capturing: Boolean = false,
    val sherpaModelPresent: Boolean = false,
    val lastTranscription: String? = null,
    val lastProcessingMs: Long? = null,
    val lastErrorKind: SttFailureKind? = null,
    val lastErrorMessage: String? = null,
    val lastAtMs: Long? = null
)

object SttDiagnosticsStore {
    private val _state = MutableStateFlow(SttDiagnostics())
    val state: StateFlow<SttDiagnostics> = _state.asStateFlow()

    fun update(transform: (SttDiagnostics) -> SttDiagnostics) {
        _state.value = transform(_state.value)
    }

    fun onSuccess(configured: SttEngineId, effective: SttEngineId, fallbackReason: String?, modelPresent: Boolean, result: TranscriptionResult.Success) {
        update {
            it.copy(
                configuredEngine = configured, effectiveEngine = effective,
                fallbackReason = fallbackReason, capturing = false,
                sherpaModelPresent = modelPresent,
                lastTranscription = result.text.take(160),
                lastProcessingMs = result.processingMs,
                lastErrorKind = null, lastErrorMessage = null,
                lastAtMs = System.currentTimeMillis()
            )
        }
    }

    fun onFailure(configured: SttEngineId, effective: SttEngineId, fallbackReason: String?, modelPresent: Boolean, failure: TranscriptionResult.Failure) {
        update {
            it.copy(
                configuredEngine = configured, effectiveEngine = effective,
                fallbackReason = fallbackReason, capturing = false,
                sherpaModelPresent = modelPresent,
                lastProcessingMs = null,
                lastErrorKind = failure.kind, lastErrorMessage = failure.message,
                lastAtMs = System.currentTimeMillis()
            )
        }
    }
}
