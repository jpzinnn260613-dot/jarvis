package br.com.jarvis.ai

import android.net.Uri
import br.com.jarvis.data.AiProvider
import br.com.jarvis.data.ChatMessage
import br.com.jarvis.data.ChatRole
import br.com.jarvis.data.JarvisSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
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

/** Erro já traduzido para uma frase falável em pt-BR. */
class AiException(
    val userMessage: String,
    val httpCode: Int? = null
) : IOException(userMessage)

/**
 * Cliente da IA na nuvem (sem servidor próprio), com streaming via OkHttp.
 *
 * - Gemini: POST .../models/{modelo}:streamGenerateContent?alt=sse
 *   (header x-goog-api-key; systemInstruction separada das conversas)
 * - Groq:   POST https://api.groq.com/openai/v1/chat/completions (OpenAI-compatível)
 *
 * Emite cada trecho de texto assim que chega, para a voz começar cedo.
 */
object AiClient {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS) // entre chunks do streaming
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun streamChat(
        settings: JarvisSettings,
        history: List<ChatMessage>
    ): Flow<String> = flow {
        val apiKey = settings.currentApiKey.trim()
        if (apiKey.isEmpty()) {
            throw AiException(
                "Você ainda não configurou sua chave de API. Abra as Configurações do Jarvis e cole sua chave do " +
                    settings.provider.displayName + ".",
                httpCode = null
            )
        }
        if (history.none { it.role == ChatRole.USER }) {
            throw AiException("Não ouvi nenhum comando. Pode repetir?", httpCode = null)
        }

        val request = when (settings.provider) {
            AiProvider.GEMINI -> buildGeminiRequest(settings, apiKey, history)
            AiProvider.GROQ -> buildGroqRequest(settings, apiKey, history)
        }
        val extractor: (String) -> String = when (settings.provider) {
            AiProvider.GEMINI -> ::extractGeminiDelta
            AiProvider.GROQ -> ::extractGroqDelta
        }

        val call = http.newCall(request)
        val job: Job? = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion { call.cancel() }
        var response: okhttp3.Response? = null
        try {
            response = call.execute()
            if (!response.isSuccessful) {
                val body = response.body?.string().orEmpty()
                throw httpError(settings.provider, response.code, body)
            }
            val source = response.body?.source()
                ?: throw AiException("A IA respondeu vazia. Tente de novo em instantes.", response.code)

            val eventData = StringBuilder()
            suspend fun flushEvent() {
                if (eventData.isEmpty()) return
                val data = eventData.toString()
                eventData.clear()
                if (data == "[DONE]") return
                val delta = extractor(data)
                if (delta.isNotEmpty()) emit(delta)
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
        } catch (e: AiException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            throw AiException("Sem conexão com a internet. Verifique sua rede e tente de novo.")
        } catch (e: SocketTimeoutException) {
            throw AiException("A IA demorou demais para responder. Tente de novo.")
        } catch (e: IOException) {
            if (e.message?.contains("Canceled", ignoreCase = true) == true) {
                throw CancellationException(e.message)
            }
            throw AiException("Não consegui falar com a IA agora. Tente de novo em instantes.")
        } finally {
            cancelHandle?.dispose()
            response?.close()
        }
    }.flowOn(Dispatchers.IO)

    // ------------------------------------------------------------------ Gemini

    private fun buildGeminiRequest(
        settings: JarvisSettings,
        apiKey: String,
        history: List<ChatMessage>
    ): Request {
        val model = Uri.encode(settings.currentModel.trim().removePrefix("models/"))
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model" +
            ":streamGenerateContent?alt=sse"

        val contents = JSONArray()
        history.forEach { message ->
            contents.put(
                JSONObject()
                    .put("role", if (message.role == ChatRole.USER) "user" else "model")
                    .put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", message.text))
                    )
            )
        }

        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", settings.systemPrompt))
                )
            )
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.4)
                    .put("maxOutputTokens", 800)
            )

        return Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
    }

    private fun extractGeminiDelta(data: String): String {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return ""
        return runCatching {
            val root = JSONObject(trimmed)
            root.optJSONObject("error")?.let { error ->
                throw AiException(
                    error.optString("message", "Erro na API do Gemini."),
                    httpCode = null
                )
            }
            val candidates = root.optJSONArray("candidates") ?: return ""
            val first = candidates.optJSONObject(0) ?: return ""
            val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: return ""
            buildString {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue // thinking interno do modelo
                    append(part.optString("text", ""))
                }
            }
        }.getOrDefault("")
    }

    // -------------------------------------------------------------------- Groq

    private fun buildGroqRequest(
        settings: JarvisSettings,
        apiKey: String,
        history: List<ChatMessage>
    ): Request {
        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", settings.systemPrompt)
        )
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
            .put("stream", true)
            .put("temperature", 0.4)
            .put("max_tokens", 800)

        return Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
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

    private fun httpError(provider: AiProvider, code: Int, body: String): AiException {
        val detail = runCatching {
            JSONObject(body)
                .optJSONObject("error")
                ?.optString("message")
                .orEmpty()
        }.getOrDefault("")

        val userMessage = when (code) {
            400 -> "O pedido foi recusado pela IA. Confira o modelo nas Configurações."
            401, 403 -> "Sua chave de API parece inválida. Confira a chave nas Configurações."
            404 -> "Modelo não encontrado. Confira o nome do modelo nas Configurações."
            429 -> "Limite gratuito da API atingido por enquanto. Tente de novo em alguns instantes."
            in 500..599 -> "A IA está instável no momento. Tente de novo em instantes."
            else -> "A IA respondeu com um erro. Tente de novo."
        }
        val suffix = if (detail.isNotBlank()) " Detalhe: $detail" else ""
        return AiException("$userMessage$suffix", httpCode = code)
    }
}
