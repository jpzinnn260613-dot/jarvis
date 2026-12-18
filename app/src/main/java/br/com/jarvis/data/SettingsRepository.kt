package br.com.jarvis.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AiProvider(val displayName: String) {
    GEMINI("Gemini"),
    GROQ("Groq")
}

data class JarvisSettings(
    val provider: AiProvider = AiProvider.GEMINI,
    val geminiApiKey: String = "",
    val groqApiKey: String = "",
    val geminiModel: String = DEFAULT_GEMINI_MODEL,
    val groqModel: String = DEFAULT_GROQ_MODEL,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val wakeWordEnabled: Boolean = false,
    val continuousConversation: Boolean = true,
    val overlayEnabled: Boolean = false
) {
    val currentApiKey: String
        get() = if (provider == AiProvider.GEMINI) geminiApiKey else groqApiKey

    val currentModel: String
        get() = if (provider == AiProvider.GEMINI) geminiModel else groqModel

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        const val DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile"
        const val DEFAULT_SYSTEM_PROMPT =
            "Você é JARVIS, assistente pessoal de voz. Fale em português do Brasil, " +
                "com tom educado, direto e levemente irônico. Responda em no máximo 2 frases, " +
                "pois suas respostas serão faladas em voz alta. Não use markdown, listas nem emojis. " +
                "Quando o usuário pedir uma ação no celular, responda somente com JSON: " +
                "{\"acao\": \"...\", \"parametros\": {...}}. Se faltar informação, faça uma pergunta curta."
    }
}

/**
 * Guarda as configurações — em especial as chaves de API — com
 * [EncryptedSharedPreferences] (AES256-GCM + AES256-SIV via Android Keystore).
 * Se o Keystore do aparelho falhar (raro, mas acontece em alguns emuladores),
 * cai para SharedPreferences comum apenas para não travar o app.
 */
object SettingsRepository {

    private const val TAG = "JarvisSettings"
    private const val FILE = "jarvis_secure"

    private val lock = Any()
    private lateinit var prefs: SharedPreferences

    private val _settings = MutableStateFlow(JarvisSettings())
    val settings: StateFlow<JarvisSettings> = _settings.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(lock) {
            prefs = createPrefs(context.applicationContext)
            _settings.value = JarvisSettings(
                provider = runCatching {
                    AiProvider.valueOf(
                        prefs.getString("provider", AiProvider.GEMINI.name) ?: AiProvider.GEMINI.name
                    )
                }.getOrDefault(AiProvider.GEMINI),
                geminiApiKey = prefs.getString("gemini_key", "") ?: "",
                groqApiKey = prefs.getString("groq_key", "") ?: "",
                geminiModel = prefs.getString("gemini_model", JarvisSettings.DEFAULT_GEMINI_MODEL)
                    ?: JarvisSettings.DEFAULT_GEMINI_MODEL,
                groqModel = prefs.getString("groq_model", JarvisSettings.DEFAULT_GROQ_MODEL)
                    ?: JarvisSettings.DEFAULT_GROQ_MODEL,
                systemPrompt = prefs.getString("system_prompt", JarvisSettings.DEFAULT_SYSTEM_PROMPT)
                    ?: JarvisSettings.DEFAULT_SYSTEM_PROMPT,
                wakeWordEnabled = prefs.getBoolean("wake_enabled", false),
                continuousConversation = prefs.getBoolean("continuous", true),
                overlayEnabled = prefs.getBoolean("overlay_enabled", false)
            )
            initialized = true
        }
    }

    private fun createPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.e(TAG, "EncryptedSharedPreferences indisponível, usando prefs comum", e)
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        }
    }

    fun update(transform: (JarvisSettings) -> JarvisSettings) {
        synchronized(lock) {
            val next = transform(_settings.value)
            _settings.value = next
            prefs.edit()
                .putString("provider", next.provider.name)
                .putString("gemini_key", next.geminiApiKey)
                .putString("groq_key", next.groqApiKey)
                .putString("gemini_model", next.geminiModel)
                .putString("groq_model", next.groqModel)
                .putString("system_prompt", next.systemPrompt)
                .putBoolean("wake_enabled", next.wakeWordEnabled)
                .putBoolean("continuous", next.continuousConversation)
                .putBoolean("overlay_enabled", next.overlayEnabled)
                .apply()
        }
    }

    fun current(): JarvisSettings = _settings.value
}
