package br.com.jarvis.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class ChatRole { USER, ASSISTANT }

data class ChatMessage(
    val id: Long,
    val role: ChatRole,
    val text: String,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Histórico da conversa.
 *
 * Guardamos até [MAX_STORED] mensagens para a tela de chat, mas o contexto
 * enviado à IA usa apenas as últimas [CONTEXT_LIMIT] (10) — é o que segura
 * o custo/latência e o limite de tokens das APIs gratuitas.
 */
object ConversationStore {

    const val CONTEXT_LIMIT = 10
    private const val MAX_STORED = 50
    private const val FILE = "jarvis_history"
    private const val KEY = "messages"

    private val lock = Any()
    private var prefs: android.content.SharedPreferences? = null

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(lock) {
            prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            _messages.value = decode(prefs?.getString(KEY, null))
            initialized = true
        }
    }

    fun addUser(text: String) = add(ChatRole.USER, text)

    fun addAssistant(text: String) = add(ChatRole.ASSISTANT, text)

    private fun add(role: ChatRole, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            val message = ChatMessage(
                id = System.nanoTime(),
                role = role,
                text = clean
            )
            _messages.value = (_messages.value + message).takeLast(MAX_STORED)
            persistLocked()
        }
    }

    /** Últimas 10 mensagens no formato que as APIs aceitam (inclui a fala atual). */
    fun contextForAi(): List<ChatMessage> = _messages.value.takeLast(CONTEXT_LIMIT)

    fun clear() {
        synchronized(lock) {
            _messages.value = emptyList()
            persistLocked()
        }
    }

    private fun persistLocked() {
        // Privacidade: se o usuário desligou "salvar histórico", a conversa
        // vive só na memória da sessão e não é gravada em disco.
        if (!SettingsRepository.current().saveHistory) return
        val array = JSONArray()
        _messages.value.forEach { message ->
            array.put(
                JSONObject()
                    .put("role", message.role.name)
                    .put("text", message.text)
                    .put("ts", message.timestamp)
            )
        }
        prefs?.edit()?.putString(KEY, array.toString())?.apply()
    }

    private fun decode(raw: String?): List<ChatMessage> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val role = runCatching { ChatRole.valueOf(item.optString("role")) }
                        .getOrNull() ?: continue
                    add(
                        ChatMessage(
                            id = item.optLong("ts", i.toLong()),
                            role = role,
                            text = item.optString("text"),
                            timestamp = item.optLong("ts", 0L)
                        )
                    )
                }
            }.takeLast(MAX_STORED)
        } catch (e: Exception) {
            emptyList()
        }
    }
}
