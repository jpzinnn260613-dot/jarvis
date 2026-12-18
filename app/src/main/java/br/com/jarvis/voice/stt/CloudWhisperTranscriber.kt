package br.com.jarvis.voice.stt

import android.util.Log
import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.SttEngineId
import br.com.jarvis.voice.CapturedAudio
import br.com.jarvis.voice.WavEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Whisper na nuvem via API oficial de transcrições de áudio
 * (`POST /v1/audio/transcriptions`, modelo padrão `whisper-1`).
 *
 * Só é usado quando o usuário seleciona esse motor nas configurações —
 * o áudio sai do aparelho apenas nesse caso (consentimento explícito na UI).
 * A chave vem do cofre criptografado de configurações; nunca é logada.
 */
class CloudWhisperTranscriber {

    val engineId: SttEngineId = SttEngineId.CLOUD_WHISPER

    suspend fun transcribe(audio: CapturedAudio?, settings: JarvisSettings): TranscriptionResult {
        SttGuard.validateAudio(audio, engineId)?.let { return it }
        val captured = audio!!
        val apiKey = settings.openAiApiKey.trim()
        if (apiKey.isEmpty()) {
            return TranscriptionResult.Failure(
                SttFailureKind.API_INVALID_KEY, "Chave da API de transcrição não configurada", engine = engineId
            )
        }
        val startedAt = System.currentTimeMillis()
        var attempt = 0
        while (true) {
            val result = transcribeOnce(captured, settings, apiKey, startedAt)
            if (result is TranscriptionResult.Failure &&
                CloudSttErrors.isRetryable(result) && attempt < settings.apiMaxRetries
            ) {
                attempt++
                delay(600L * (1 shl (attempt - 1)))
                continue
            }
            return result
        }
    }

    private suspend fun transcribeOnce(
        audio: CapturedAudio,
        settings: JarvisSettings,
        apiKey: String,
        startedAt: Long
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val wav = WavEncoder.encode(audio)
        val fileBody = wav.toRequestBody("audio/wav".toMediaType())
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "audio.wav", fileBody)
            .addFormDataPart("model", settings.whisperCloudModel.trim().ifBlank { "whisper-1" })
            .addFormDataPart("language", settings.sttLanguage.trim().ifBlank { "pt" })
            .addFormDataPart("response_format", "json")
            .build()
        val timeoutSec = settings.apiTimeoutSec.coerceIn(15, 180).toLong()
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .writeTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec + 30, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url("https://api.openai.com/v1/audio/transcriptions")
            .header("Authorization", "Bearer $apiKey")
            .post(form)
            .build()
        try {
            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext CloudSttErrors.fromHttp(resp.code, engineId)
                }
                val text = runCatching { JSONObject(body).optString("text", "") }.getOrDefault("")
                return@withContext SttGuard.requireText(
                    text, engineId, System.currentTimeMillis() - startedAt, settings.sttLanguage
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            TranscriptionResult.Failure(SttFailureKind.NETWORK, "Sem DNS/rede para a API de transcrição", engine = engineId)
        } catch (e: SocketTimeoutException) {
            TranscriptionResult.Failure(SttFailureKind.NETWORK, "Tempo esgotado na API de transcrição", engine = engineId)
        } catch (e: IOException) {
            if (e.message?.contains("Canceled", ignoreCase = true) == true) throw CancellationException(e.message)
            Log.w(TAG, "Falha de rede na API de transcrição", e)
            TranscriptionResult.Failure(SttFailureKind.NETWORK, "Falha de rede: ${e.javaClass.simpleName}", engine = engineId)
        }
    }

    companion object { private const val TAG = "CloudWhisper" }
}
