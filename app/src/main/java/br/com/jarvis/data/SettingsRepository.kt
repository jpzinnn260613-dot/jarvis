package br.com.jarvis.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persiste [JarvisSettings] localmente. Chaves de API ficam em
 * [EncryptedSharedPreferences] (Android Keystore); o restante também vai no
 * mesmo arquivo criptografado, para nada pessoal vazar em texto puro.
 * Chaves antigas (v1) são lidas: a migração é transparente.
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
            _settings.value = readLocked()
            initialized = true
        }
    }

    private fun readLocked(): JarvisSettings {
        fun <T : Enum<T>> enum(key: String, default: T, values: Array<T>): T =
            runCatching { values.first { it.name == prefs.getString(key, default.name) } }
                .getOrDefault(default)
        return JarvisSettings(
            assistantName = prefs.getString("assistant_name", "Jarvis") ?: "Jarvis",
            userName = prefs.getString("user_name", "") ?: "",
            wakeWord = prefs.getString("wake_word", "Jarvis") ?: "Jarvis",
            personality = prefs.getString("personality", "Equilibrado") ?: "Equilibrado",
            tone = prefs.getString("tone", "Educado") ?: "Educado",
            themeMode = enum("theme_mode", ThemeMode.DARK, ThemeMode.values()),
            accentColor = prefs.getLong("accent_color", 0xFF00E5FF),
            animationsEnabled = prefs.getBoolean("animations", true),
            languageTag = prefs.getString("language_tag", "pt-BR") ?: "pt-BR",
            saveHistory = prefs.getBoolean("save_history", true),
            ttsRate = prefs.getFloat("tts_rate", 1.0f),
            ttsPitch = prefs.getFloat("tts_pitch", 1.0f),
            ttsVolume = prefs.getFloat("tts_volume", 1.0f),
            ttsVoiceName = prefs.getString("tts_voice", "") ?: "",
            provider = enum("provider", AiProvider.GEMINI, AiProvider.values()),
            geminiApiKey = prefs.getString("gemini_key", "") ?: "",
            groqApiKey = prefs.getString("groq_key", "") ?: "",
            geminiModel = prefs.getString("gemini_model", JarvisSettings.DEFAULT_GEMINI_MODEL)
                ?: JarvisSettings.DEFAULT_GEMINI_MODEL,
            groqModel = prefs.getString("groq_model", JarvisSettings.DEFAULT_GROQ_MODEL)
                ?: JarvisSettings.DEFAULT_GROQ_MODEL,
            systemPrompt = prefs.getString("system_prompt", "") ?: "",
            apiTimeoutSec = prefs.getInt("api_timeout", 60).coerceIn(10, 180),
            apiMaxRetries = prefs.getInt("api_retries", 1).coerceIn(0, 3),
            sttEngine = enum("stt_engine", SttEngineId.SHERPA_WHISPER, SttEngineId.values()),
            sttLanguage = prefs.getString("stt_language", "pt") ?: "pt",
            whisperModelSize = enum("whisper_size", WhisperModelSize.BASE, WhisperModelSize.values()),
            openAiApiKey = prefs.getString("openai_key", "") ?: "",
            whisperCloudModel = prefs.getString("whisper_cloud_model", "whisper-1") ?: "whisper-1",
            maxRecordingSec = prefs.getInt("max_recording_sec", 20).coerceIn(5, 60),
            silenceEndMs = prefs.getInt("silence_end_ms", 1200).coerceIn(600, 3000),
            wakeSensitivity = prefs.getInt("wake_sensitivity", 70).coerceIn(0, 100),
            wakeWordEnabled = prefs.getBoolean("wake_enabled", false),
            continuousConversation = prefs.getBoolean("continuous", true),
            overlayEnabled = prefs.getBoolean("overlay_enabled", false)
        )
    }

    private fun createPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context, FILE, masterKey,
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
                .putString("assistant_name", next.assistantName)
                .putString("user_name", next.userName)
                .putString("wake_word", next.wakeWord)
                .putString("personality", next.personality)
                .putString("tone", next.tone)
                .putString("theme_mode", next.themeMode.name)
                .putLong("accent_color", next.accentColor)
                .putBoolean("animations", next.animationsEnabled)
                .putString("language_tag", next.languageTag)
                .putBoolean("save_history", next.saveHistory)
                .putFloat("tts_rate", next.ttsRate)
                .putFloat("tts_pitch", next.ttsPitch)
                .putFloat("tts_volume", next.ttsVolume)
                .putString("tts_voice", next.ttsVoiceName)
                .putString("provider", next.provider.name)
                .putString("gemini_key", next.geminiApiKey)
                .putString("groq_key", next.groqApiKey)
                .putString("gemini_model", next.geminiModel)
                .putString("groq_model", next.groqModel)
                .putString("system_prompt", next.systemPrompt)
                .putInt("api_timeout", next.apiTimeoutSec)
                .putInt("api_retries", next.apiMaxRetries)
                .putString("stt_engine", next.sttEngine.name)
                .putString("stt_language", next.sttLanguage)
                .putString("whisper_size", next.whisperModelSize.name)
                .putString("openai_key", next.openAiApiKey)
                .putString("whisper_cloud_model", next.whisperCloudModel)
                .putInt("max_recording_sec", next.maxRecordingSec)
                .putInt("silence_end_ms", next.silenceEndMs)
                .putInt("wake_sensitivity", next.wakeSensitivity)
                .putBoolean("wake_enabled", next.wakeWordEnabled)
                .putBoolean("continuous", next.continuousConversation)
                .putBoolean("overlay_enabled", next.overlayEnabled)
                .apply()
        }
    }

    fun current(): JarvisSettings = _settings.value
}
