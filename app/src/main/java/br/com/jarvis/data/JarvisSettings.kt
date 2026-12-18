package br.com.jarvis.data

import java.text.Normalizer

enum class AiProvider(val displayName: String) {
    GEMINI("Gemini"),
    GROQ("Groq")
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Motor de transcrição (STT). O padrão é o Whisper offline; sem modelo baixado, o AssistantEngine cai para o sistema com aviso no diagnóstico. */
enum class SttEngineId(val displayName: String) {
    SHERPA_WHISPER("Whisper offline (Sherpa)"),
    CLOUD_WHISPER("Whisper na nuvem"),
    SYSTEM("Sistema Android")
}

/** Tamanho do modelo Whisper offline (arquivos reais do repositório csukuangfj/sherpa-onnx-whisper-* no HuggingFace). */
enum class WhisperModelSize(val label: String, val encoderFile: String, val decoderFile: String, val tokensFile: String, val approxMb: Int) {
    TINY("Tiny — rápido (~103 MB)", "tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt", 103),
    BASE("Base — mais preciso em pt-BR (~160 MB)", "base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt", 160);

    fun hfBaseUrl(): String = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-${name.lowercase()}/resolve/main"
}

/** Opções de personalidade/tom oferecidas na tela de personalização. */
object PersonalityPresets {
    val personalities = listOf("Equilibrado", "Formal", "Amigável", "Irônico", "Direto", "Divertido")
    val tones = listOf("Educado", "Descontraído", "Profissional", "Bem-humorado")
    fun personalityInstruction(name: String): String = when (name) {
        "Formal" -> "Seja formal e preciso, como um mordomo britânico clássico."
        "Amigável" -> "Seja amigável e acolhedor, com leveza nas respostas."
        "Irônico" -> "Seja educado, direto e levemente irônico."
        "Direto" -> "Seja direto e objetivo, sem rodeios."
        "Divertido" -> "Seja bem-humorado e leve, sem perder a objetividade."
        else -> "Seja educado, direto e equilibrado."
    }
}

data class JarvisSettings(
    // --- identidade / personalização ---
    val assistantName: String = "Jarvis",
    val userName: String = "",
    val wakeWord: String = "Jarvis",
    val personality: String = "Equilibrado",
    val tone: String = "Educado",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accentColor: Long = 0xFF00E5FF,
    val animationsEnabled: Boolean = true,
    val languageTag: String = "pt-BR",
    val saveHistory: Boolean = true,
    // --- voz ---
    val ttsRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val ttsVolume: Float = 1.0f,
    val ttsVoiceName: String = "",
    // --- IA ---
    val provider: AiProvider = AiProvider.GEMINI,
    val geminiApiKey: String = "",
    val groqApiKey: String = "",
    val geminiModel: String = DEFAULT_GEMINI_MODEL,
    val groqModel: String = DEFAULT_GROQ_MODEL,
    val systemPrompt: String = "",
    val apiTimeoutSec: Int = 60,
    val apiMaxRetries: Int = 1,
    // --- reconhecimento de voz (STT) ---
    val sttEngine: SttEngineId = SttEngineId.SHERPA_WHISPER,
    val sttLanguage: String = "pt",
    val whisperModelSize: WhisperModelSize = WhisperModelSize.BASE,
    val openAiApiKey: String = "",
    val whisperCloudModel: String = "whisper-1",
    val maxRecordingSec: Int = 20,
    val silenceEndMs: Int = 1200,
    val wakeSensitivity: Int = 70,
    // --- comportamento ---
    val wakeWordEnabled: Boolean = false,
    val continuousConversation: Boolean = true,
    val overlayEnabled: Boolean = false
) {
    val currentApiKey: String
        get() = if (provider == AiProvider.GEMINI) geminiApiKey else groqApiKey

    val currentModel: String
        get() = if (provider == AiProvider.GEMINI) geminiModel else groqModel

    /** Prompt efetivo enviado à IA, montado da personalização + instruções extras do usuário. */
    val effectiveSystemPrompt: String get() = buildSystemPrompt(this)

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        const val DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile"
        val GEMINI_MODELS = listOf(
            "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash", "gemini-2.0-flash-lite"
        )
        val GROQ_MODELS = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant")

        fun buildSystemPrompt(s: JarvisSettings): String {
            val name = s.assistantName.trim().ifBlank { "Jarvis" }
            val userPart = s.userName.trim().takeIf { it.isNotBlank() }
                ?.let { " O usuário se chama $it; trate-o pelo nome quando natural." } ?: ""
            val extra = s.systemPrompt.trim().takeIf { it.isNotBlank() }
                ?.let { " Instruções adicionais: $it" } ?: ""
            return "Você é $name, assistente pessoal de voz do usuário. Fale em português do Brasil. " +
                "${PersonalityPresets.personalityInstruction(s.personality)} Tom: ${s.tone}." +
                "$userPart Responda em no máximo 2 frases curtas, pois suas respostas serão faladas " +
                "em voz alta. Não use markdown, listas nem emojis. " +
                "Quando o usuário pedir uma ação no celular (abrir app, ligar, WhatsApp, alarme, timer, " +
                "YouTube, site, lanterna, volume, tocar em texto na tela, voltar, tela inicial, recentes, " +
                "notificações, ler a tela, rolar a tela, bateria), responda somente com JSON: " +
                "{\"acao\": \"...\", \"parametros\": {...}}. " +
                "Se faltar informação para a ação, faça uma pergunta curta em vez do JSON.$extra"
        }
    }
}

/** Normalização pt-BR compartilhada (sem acento/caixa), usada por comandos e wake word. */
object TextTools {
    fun normalize(text: String): String {
        val noAccents = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        return noAccents.replace(Regex("[^a-z0-9 ]+"), " ").replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Remove o prefixo de ativação falado ("Jarvis, abra o YouTube" -> "abra o YouTube").
     * Aceita a palavra configurada e variantes comuns ("ei/hey/olá <palavra>").
     */
    fun stripWakeWord(text: String, wakeWord: String = "Jarvis"): String {
        var result = text.trim()
        val word = wakeWord.trim().ifBlank { "Jarvis" }
        val normalizedWord = normalize(word)
        val prefixes = listOf(
            "hey $normalizedWord", "ei $normalizedWord", "ola $normalizedWord",
            "ok $normalizedWord", normalizedWord
        )
        val lowerNormalized = normalize(result)
        for (prefix in prefixes) {
            if (lowerNormalized == prefix) return ""
            if (lowerNormalized.startsWith("$prefix ")) {
                // remove a mesma quantidade de palavras do texto original
                val wordsToDrop = prefix.split(" ").size
                result = result.split(Regex("\\s+")).drop(wordsToDrop).joinToString(" ")
                    .trimStart(' ', ',', ':', '.', '-')
                break
            }
        }
        return result.trim()
    }

    fun isStopCommand(text: String): Boolean =
        normalize(text) in STOP_WORDS

    val STOP_WORDS = setOf(
        "para", "pare", "parar", "interromper", "cancela", "cancelar", "chega", "tchau"
    )
}
