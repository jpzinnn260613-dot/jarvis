package br.com.jarvis.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import br.com.jarvis.ai.AiDiagnosticsStore
import br.com.jarvis.assistant.JarvisState
import br.com.jarvis.service.JarvisAccessibilityService
import br.com.jarvis.service.OverlayService
import br.com.jarvis.voice.TtsManager
import br.com.jarvis.voice.WakeWordManager

/** Uma checagem do diagnóstico interno: ok=true, false=problema, null=informativo. */
data class DiagnosticCheck(
    val name: String,
    val ok: Boolean?,
    val detail: String
)

/**
 * Diagnóstico interno do JARVIS 2.0. Cada erro tem mensagem específica
 * (nunca um genérico "não entendi"). Nenhuma chave de API é exposta aqui.
 */
object Diagnostics {

    fun runAll(context: Context, settings: JarvisSettings): List<DiagnosticCheck> {
        val app = context.applicationContext
        fun granted(permission: String) =
            ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

        val checks = mutableListOf<DiagnosticCheck>()

        checks += DiagnosticCheck(
            "Microfone",
            granted(Manifest.permission.RECORD_AUDIO),
            if (granted(Manifest.permission.RECORD_AUDIO)) "Permissão concedida."
            else "Permissão negada — vá em Personalizar/Configurações e permita o microfone."
        )
        checks += DiagnosticCheck(
            "Reconhecimento de voz (sistema)",
            SpeechRecognizer.isRecognitionAvailable(app),
            if (SpeechRecognizer.isRecognitionAvailable(app)) "Serviço de reconhecimento disponível."
            else "Nenhum serviço de reconhecimento de voz encontrado neste aparelho."
        )
        checks += DiagnosticCheck(
            "Síntese de voz (TTS)",
            TtsManager.ready.value && TtsManager.languageError() == null,
            TtsManager.languageError()
                ?: if (TtsManager.ready.value) "Voz ${settings.languageTag} pronta." else "TTS ainda inicializando."
        )
        // --- reconhecimento de voz (STT/Whisper) ---
        val sttDiag = br.com.jarvis.voice.stt.SttDiagnosticsStore.state.value
        val whisperPresent = br.com.jarvis.voice.stt.WhisperModelStore.isDownloaded(app, settings.whisperModelSize)
        val whisperMb = br.com.jarvis.voice.stt.WhisperModelStore.downloadedBytes(app, settings.whisperModelSize) / 1024 / 1024
        checks += DiagnosticCheck(
            "Motor de transcrição",
            null,
            "Configurado: ${settings.sttEngine.displayName} · Em uso: ${sttDiag.effectiveEngine.displayName} · Idioma: ${settings.sttLanguage}" +
                (sttDiag.fallbackReason?.let { "\nFallback: $it" } ?: "")
        )
        checks += DiagnosticCheck(
            "Captura de áudio (16 kHz)",
            br.com.jarvis.voice.AudioCapture.isSupported(),
            "AudioRecord mono PCM16 a 16 kHz suportado neste aparelho." +
                if (sttDiag.capturing) " Capturando agora." else ""
        )
        checks += DiagnosticCheck(
            "Modelo Whisper offline (Sherpa)",
            if (settings.sttEngine == br.com.jarvis.data.SttEngineId.SHERPA_WHISPER) whisperPresent else null,
            if (whisperPresent) "Modelo ${settings.whisperModelSize.name} baixado (${whisperMb} MB) em filesDir/whisper."
            else "Modelo ${settings.whisperModelSize.name} não baixado (~${settings.whisperModelSize.approxMb} MB) — baixe na tela Voz."
        )
        checks += DiagnosticCheck(
            "API Whisper na nuvem",
            if (settings.sttEngine == br.com.jarvis.data.SttEngineId.CLOUD_WHISPER)
                settings.openAiApiKey.isNotBlank() else null,
            if (settings.openAiApiKey.isNotBlank())
                "Chave configurada (oculta) · modelo ${settings.whisperCloudModel}."
            else "Sem chave configurada — o áudio só sai do aparelho com este motor selecionado e chave salva."
        )
        checks += DiagnosticCheck(
            "Última transcrição",
            sttDiag.lastErrorKind?.let { it != br.com.jarvis.voice.stt.SttFailureKind.EMPTY_TRANSCRIPTION },
            buildString {
                sttDiag.lastTranscription?.let { append("“$it” · ${sttDiag.lastProcessingMs}ms") }
                sttDiag.lastErrorKind?.let { append("Erro ${it}: ${sttDiag.lastErrorMessage}") }
                if (isEmpty()) append("Nenhuma transcrição ainda nesta sessão.")
            }
        )

        val modelOk = WakeWordManager.isModelAvailable(app)
        checks += DiagnosticCheck(
            "Modelo offline da palavra de ativação (Vosk)",
            if (settings.wakeWordEnabled) modelOk else null,
            if (modelOk) "Modelo pt-BR presente nos assets."
            else "Modelo Vosk não embutido neste APK — a escuta contínua '${settings.wakeWord}' não acorda em segundo plano."
        )
        checks += DiagnosticCheck(
            "Escuta em segundo plano",
            JarvisState.wakeWordActive.value.takeIf { settings.wakeWordEnabled },
            if (!settings.wakeWordEnabled) "Desligada nas configurações."
            else if (JarvisState.wakeWordActive.value) "Serviço de palavra de ativação ativo."
            else "Ligada nas configurações, mas o serviço não está ativo — abra o app e religue."
        )
        checks += DiagnosticCheck(
            "Acessibilidade (controle do aparelho)",
            JarvisAccessibilityService.isEnabled(app),
            if (JarvisAccessibilityService.isEnabled(app)) "Serviço de acessibilidade habilitado."
            else "Desligado — habilite 'Jarvis' em Configurações do Android > Acessibilidade."
        )
        checks += DiagnosticCheck(
            "Bolha flutuante (sobreposição)",
            OverlayService.canDraw(app),
            if (OverlayService.canDraw(app)) "Permissão de sobreposição concedida."
            else "Sem permissão para desenhar sobre outros apps."
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checks += DiagnosticCheck(
                "Notificações",
                granted(Manifest.permission.POST_NOTIFICATIONS),
                if (granted(Manifest.permission.POST_NOTIFICATIONS)) "Permissão concedida."
                else "Notificações bloqueadas — a escuta em segundo plano precisa delas."
            )
        }
        checks += DiagnosticCheck(
            "Bateria sem otimização",
            (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .isIgnoringBatteryOptimizations(app.packageName),
            "Se estiver otimizando, o Android pode matar a escuta em segundo plano (comum na Motorola)."
        )
        checks += DiagnosticCheck(
            "Internet",
            isConnected(app),
            if (isConnected(app)) "Rede disponível." else "Sem conexão — a IA na nuvem não responde."
        )
        val keyOk = settings.currentApiKey.isNotBlank()
        checks += DiagnosticCheck(
            "Chave de API (${settings.provider.displayName})",
            keyOk,
            if (keyOk) "Configurada (valor oculto) para o modelo ${settings.currentModel}."
            else "Não configurada — cole sua chave na tela Inteligência Artificial."
        )
        val diag = AiDiagnosticsStore.state.value
        checks += DiagnosticCheck(
            "Último teste da IA",
            diag.lastTestOk,
            diag.lastTestAt?.let { at ->
                val whenStr = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale("pt", "BR"))
                    .format(java.util.Date(at))
                buildString {
                    append(if (diag.lastTestOk == true) "OK" else "Falhou")
                    diag.lastHttpCode?.let { append(" · HTTP $it") }
                    diag.lastLatencyMs?.let { append(" · ${it}ms") }
                    append(" · às $whenStr")
                    diag.lastError?.let { append(" · $it") }
                }
            } ?: "Nenhum teste executado ainda — toque em 'Testar conexão'."
        )
        checks += DiagnosticCheck(
            "Assistente padrão do sistema",
            null,
            "Segurar o botão Home abre o Jarvis? Se não, defina-o em Android > Apps > Apps padrão > Assistente digital."
        )
        checks += DiagnosticCheck(
            "Dispositivo",
            null,
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
        )
        return checks
    }

    private fun isConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Atalho para abrir as configurações de acessibilidade do sistema. */
    fun openAccessibilitySettings(context: Context) =
        JarvisAccessibilityService.openSettings(context)

    /** Atalho para sobreposição. */
    fun openOverlaySettings(context: Context) {
        runCatching {
            context.startActivity(
                android.content.Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:${context.packageName}")
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
