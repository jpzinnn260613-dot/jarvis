package br.com.jarvis.ai

import android.net.Uri
import br.com.jarvis.data.AiProvider
import br.com.jarvis.data.ChatMessage
import br.com.jarvis.data.ChatRole
import br.com.jarvis.data.JarvisSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Erro já traduzido para uma frase falável/compreensível em pt-BR. Nunca contém a chave de API. */
class AiException(
    val userMessage: String,
    val httpCode: Int? = null
) : IOException(userMessage) {
    fun isRetryable(): Boolean = httpCode == null || httpCode == 429 || httpCode in 500..599
}

/** Último estado observável da API (tela de diagnóstico). Sem nenhuma chave. */
data class AiDiagnostics(
    val lastHttpCode: Int? = null,
    val lastError: String? = null,
    val lastLatencyMs: Long? = null,
    val lastTestAt: Long? = null,
    val lastTestOk: Boolean? = null,
    val configured: Boolean = false,
    val model: String = ""
)

object AiDiagnosticsStore {
    private val _state = MutableStateFlow(AiDiagnostics())
    val state: StateFlow<AiDiagnostics> = _state.asStateFlow()

    fun record(settings: JarvisSettings, httpCode: Int?, error: String?, latencyMs: Long, testOk: Boolean? = null) {
        _state.value = AiDiagnostics(
            lastHttpCode = httpCode,
            lastError = error,
            lastLatencyMs = latencyMs,
            lastTestAt = if (testOk != null) System.currentTimeMillis() else _state.value.lastTestAt,
            lastTestOk = testOk ?: _state.value.lastTestOk,
            configured = settings.currentApiKey.isNotBlank(),
            model = settings.currentModel
        )
    }
}

data class AiTestResult(val ok: Boolean, val httpCode: Int?, val latencyMs: Long, val message: String)

/**
 * Cliente da IA na nuvem (sem servidor próprio), com streaming via OkHttp.
 * Timeout e tentativas vêm de [JarvisSettings]; retry só antes do primeiro
 * trecho emitido (depois disso, repetir duplicaria a resposta falada).
 */
object AiClient {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private fun httpClient(timeoutSec: Int): OkHttpClient {
        val t = timeoutSec.coerceIn(10, 180).toLong()
        return OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(t, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(t + 30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun streamChat(settings: JarvisSettings, history: List<ChatMessage>): Flow<String> = flow {
        val apiKey = settings.currentApiKey.trim()
        if (apiKey.isEmpty()) {
            throw AiException(
                "Você ainda não configurou sua chave de API. Abra a tela Inteligência Artificial " +
                    "do Jarvis e cole sua chave do " + settings.provider.displayName + ".",
                httpCode = null
            )
        }
        if (history.none { it.role == ChatRole.USER }) {
            throw AiException("Não ouvi nenhum comando. Pode repetir?", httpCode = null)
        }
        var attempt = 0
        var emitted = false
        while (true) {
            try {
                streamOnce(settings, apiKey, history) { delta ->
                    emitted = true
                    emit(delta)
                }
                break
            } catch (e: AiException) {
                if (!emitted && attempt < settings.apiMaxRetries && e.isRetryable()) {
                    attempt++
                    delay(600L * (1 shl (attempt - 1)))
                    continue
                }
                throw e
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun streamOnce(
        settings: JarvisSettings,
        apiKey: String,
        history: List<ChatMessage>,
        emitDelta: suspend (String) -> Unit
    ) {
        val startedAt = System.currentTimeMillis()
        val request = when (settings.provider) {
            AiProvider.GEMINI -> buildGeminiRequest(settings, apiKey, history, streaming = true)
            AiProvider.GROQ -> buildGroqRequest(settings, apiKey, history, streaming = true)
        }
        val extractor: (String) -> String = when (settings.provider) {
            AiProvider.GEMINI -> ::extractGeminiDelta
            AiProvider.GROQ -> ::extractGroqDelta
        }
        val call = httpClient(settings.apiTimeoutSec).newCall(request)
        val job: Job? = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion { call.cancel() }
        var response: okhttp3.Response? = null
        try {
            response = call.execute()
            val code = response.code
            if (!response.isSuccessful) {
                val body = response.body?.string().orEmpty()
                val ex = httpError(settings.provider, code, body)
                AiDiagnosticsStore.record(settings, code, ex.userMessage, System.currentTimeMillis() - startedAt)
                throw ex
            }
            val source = response.body?.source()
                ?: throw AiException("A IA respondeu vazia. Tente de novo em instantes.", code)
            val eventData = StringBuilder()
            suspend fun flushEvent() {
                if (eventData.isEmpty()) return
                val data = eventData.toString()
                eventData.clear()
                if (data == "[DONE]") return
                val delta = extractor(data)
                if (delta.isNotEmpty()) emitDelta(delta)
            }
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                when {
                    line.isBlank() -> flushEvent()
                    line.startsWith("data:") -> {
                        if (eventData.isNotEmpty()) eventData.append('\n')
                        eventData.append(line.removePrefix("data:").trim())
                    }
                }
            }
            flushEvent()
            AiDiagnosticsStore.record(settings, code, null, System.currentTimeMillis() - startedAt)
        } catch (e: AiException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            val ex = AiException("Sem conexão com a internet. Verifique sua rede e tente de novo.")
            AiDiagnosticsStore.record(settings, null, ex.userMessage, System.currentTimeMillis() - startedAt)
            throw ex
        } catch (e: SocketTimeoutException) {
            val ex = AiException("A IA demorou demais para responder. Tente de novo.")
            AiDiagnosticsStore.record(settings, null, ex.userMessage, System.currentTimeMillis() - startedAt)
            throw ex
        } catch (e: IOException) {
            if (e.message?.contains("Canceled", ignoreCase = true) == true) {
                throw CancellationException(e.message)
            }
            val ex = AiException("Não consegui falar com a IA agora. Tente de novo em instantes.")
            AiDiagnosticsStore.record(settings, null, ex.userMessage, System.currentTimeMillis() - startedAt)
            throw ex
        } finally {
            cancelHandle?.dispose()
            response?.close()
        }
    }

    /** Teste curto e barato de conexão/modelo para a tela de diagnóstico. Não registra a chave. */
    suspend fun testConnection(settings: JarvisSettings): AiTestResult =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val apiKey = settings.currentApiKey.trim()
            if (apiKey.isEmpty()) {
                val msg = "Chave de API não configurada."
                AiDiagnosticsStore.record(settings, null, msg, 0, testOk = false)
                return@withContext AiTestResult(false, null, 0, msg)
            }
            val probe = listOf(ChatMessage(0, ChatRole.USER, "Responda apenas: ok"))
            val testSettings = settings.copy(systemPrompt = "Responda de forma curtíssima.")
            val request = when (settings.provider) {
                AiProvider.GEMINI -> buildGeminiRequest(testSettings, apiKey, probe, streaming = false)
                AiProvider.GROQ -> buildGroqRequest(testSettings, apiKey, probe, streaming = false)
            }
            var httpCode: Int? = null
            try {
                httpClient(settings.apiTimeoutSec).newCall(request).execute().use { resp ->
                    httpCode = resp.code
                    val body = resp.body?.string().orEmpty()
                    val latency = System.currentTimeMillis() - startedAt
                    if (resp.isSuccessful) {
                        AiDiagnosticsStore.record(settings, resp.code, null, latency, testOk = true)
                        AiTestResult(true, resp.code, latency, "Conexão OK com o modelo ${settings.currentModel}.")
                    } else {
                        val ex = httpError(settings.provider, resp.code, body)
                        AiDiagnosticsStore.record(settings, resp.code, ex.userMessage, latency, testOk = false)
                        AiTestResult(false, resp.code, latency, ex.userMessage)
                    }
                }
            } catch (e: Exception) {
                val latency = System.currentTimeMillis() - startedAt
                val msg = when (e) {
                    is UnknownHostException -> "Sem conexão com a internet."
                    is SocketTimeoutException -> "Tempo esgotado ao chamar a IA."
                    else -> "Falha de rede ao chamar a IA: ${e.javaClass.simpleName}"
                }
                AiDiagnosticsStore.record(settings, httpCode, msg, latency, testOk = false)
                AiTestResult(false, httpCode, latency, msg)
            }
        }

    // ------------------------------------------------------------------ Gemini

    private fun buildGeminiRequest(
        settings: JarvisSettings, apiKey: String, history: List<ChatMessage>, streaming: Boolean
    ): Request {
        val model = Uri.encode(settings.currentModel.trim().removePrefix("models/"))
        val suffix = if (streaming) ":streamGenerateContent?alt=sse" else ":generateContent"
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model$suffix"
        val contents = JSONArray()
        history.forEach { message ->
            contents.put(
                JSONObject()
                    .put("role", if (message.role == ChatRole.USER) "user" else "model")
                    .put("parts", JSONArray().put(JSONObject().put("text", message.text)))
            )
        }
        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", settings.effectiveSystemPrompt))
                )
            )
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", 800))
        return Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .header("Accept", if (streaming) "text/event-stream" else "application/json")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
    }

    private fun extractGeminiDelta(data: String): String {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return ""
        return runCatching {
            val root = JSONObject(trimmed)
            val candidates = root.optJSONArray("candidates") ?: return ""
            val first = candidates.optJSONObject(0) ?: return ""
            val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: return ""
            buildString {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    append(part.optString("text", ""))
                }
            }
        }.getOrDefault("")
    }

    // -------------------------------------------------------------------- Groq

    private fun buildGroqRequest(
        settings: JarvisSettings, apiKey: String, history: List<ChatMessage>, streaming: Boolean
    ): Request {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", settings.effectiveSystemPrompt))
        history.forEach { message ->
            messages.put(
                JSONObject()
                    .put("role", if (message.role == ChatRole.USER) "user" else "assistant")
                    .put("content", message.text)
            )
        }
        val payload = JSONObject()
            .put("model", settings.currentModel.trim())
            .put("messages", messages)
            .put("stream", streaming)
            .put("temperature", 0.4)
            .put("max_tokens", 800)
        return Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", if (streaming) "text/event-stream" else "application/json")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
    }

    private fun extractGroqDelta(data: String): String {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return ""
        return runCatching {
            val root = JSONObject(trimmed)
            val choices = root.optJSONArray("choices") ?: return ""
            val first = choices.optJSONObject(0) ?: return ""
            first.optJSONObject("delta")?.optString("content", "").orEmpty()
        }.getOrDefault("")
    }

    // -------------------------------------------------------------------- erros

    /** Mapeamento puro HTTP -> mensagem (testável em JVM). */
    fun httpErrorMessage(code: Int): String = when (code) {
        400 -> "O pedido foi recusado pela IA. Confira o modelo e o conteúdo nas Configurações."
        401, 403 -> "Sua chave de API parece inválida ou sem permissão. Confira a chave nas Configurações."
        404 -> "Modelo não encontrado. Confira o nome do modelo selecionado."
        429 -> "Limite gratuito da API atingido por enquanto. Tente de novo em alguns instantes."
        in 500..599 -> "A IA está instável no momento. Tente de novo em instantes."
        else -> "A IA respondeu com um erro ($code). Tente de novo."
    }

    private fun httpError(provider: AiProvider, code: Int, body: String): AiException {
        val detail = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
        val suffix = if (detail.isNotBlank()) " Detalhe: $detail" else ""
        return AiException("${httpErrorMessage(code)}$suffix", httpCode = code)
    }
}
