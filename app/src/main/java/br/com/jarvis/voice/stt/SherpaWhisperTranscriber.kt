package br.com.jarvis.voice.stt

import android.content.Context
import android.util.Log
import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.SttEngineId
import br.com.jarvis.data.WhisperModelSize
import br.com.jarvis.voice.CapturedAudio
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Armazenamento e download do modelo Whisper para o Sherpa-ONNX.
 *
 * Os arquivos são os reais do repositório `csukuangfj/sherpa-onnx-whisper-{tiny,base}`
 * no HuggingFace (conversão ONNX oficial do Whisper, licença do Whisper: MIT;
 * Sherpa-ONNX: Apache-2.0). São baixados UMA vez para o armazenamento interno
 * do app (`filesDir/whisper/<tiny|base>/`) — o APK não carrega o modelo.
 */
object WhisperModelStore {

    private const val TAG = "WhisperModel"

    fun modelDir(context: Context, size: WhisperModelSize): File =
        File(File(context.applicationContext.filesDir, "whisper"), size.name.lowercase())

    fun encoderFile(context: Context, size: WhisperModelSize): File =
        File(modelDir(context, size), size.encoderFile)

    fun decoderFile(context: Context, size: WhisperModelSize): File =
        File(modelDir(context, size), size.decoderFile)

    fun tokensFile(context: Context, size: WhisperModelSize): File =
        File(modelDir(context, size), size.tokensFile)

    /** Modelo completo e íntegro o bastante para carregar (arquivos presentes e não vazios). */
    fun isDownloaded(context: Context, size: WhisperModelSize): Boolean =
        listOf(encoderFile(context, size), decoderFile(context, size), tokensFile(context, size))
            .all { it.isFile && it.length() > 0 }

    fun downloadedBytes(context: Context, size: WhisperModelSize): Long =
        modelDir(context, size).listFiles()?.sumOf { it.length() } ?: 0L

    /**
     * Baixa os 3 arquivos do modelo (com retomada simples: arquivo parcial é
     * removido e refeito). [onProgress] recebe 0..1 do total aproximado.
     */
    suspend fun download(
        context: Context,
        size: WhisperModelSize,
        onProgress: (Float) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        if (isDownloaded(context, size)) return@withContext true
        val dir = modelDir(context, size).apply { mkdirs() }
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
        val files = listOf(size.encoderFile, size.decoderFile, size.tokensFile)
        val totalApprox = size.approxMb.toLong() * 1024 * 1024
        var doneBytes = 0L
        try {
            for (name in files) {
                currentCoroutineContext().ensureActive()
                val target = File(dir, name)
                if (target.isFile && target.length() > 0) {
                    doneBytes += target.length()
                    continue
                }
                val url = "${size.hfBaseUrl()}/$name"
                val request = Request.Builder().url(url).build()
                client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.e(TAG, "Download HTTP ${resp.code} de $url")
                        return@withContext false
                    }
                    val body = resp.body ?: return@withContext false
                    target.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(128 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read < 0) break
                                out.write(buf, 0, read)
                                doneBytes += read
                                onProgress((doneBytes.toFloat() / totalApprox).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                if (!target.isFile || target.length() == 0L) return@withContext false
            }
            isDownloaded(context, size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao baixar modelo ${size.name}", e)
            false
        }
    }
}

/**
 * Transcritor Whisper offline via Sherpa-ONNX (inferência local na CPU).
 * O reconhecedor é criado uma vez por tamanho de modelo e reutilizado;
 * cada transcrição usa um stream próprio, liberado ao final.
 */
class SherpaWhisperTranscriber(context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var recognizerSize: WhisperModelSize? = null

    @Volatile
    private var recognizerLanguage: String? = null

    private val lock = Any()

    val engineId: SttEngineId = SttEngineId.SHERPA_WHISPER

    suspend fun transcribe(audio: CapturedAudio?, settings: JarvisSettings): TranscriptionResult {
        SttGuard.validateAudio(audio, engineId)?.let { return it }
        val captured = audio!!
        val size = settings.whisperModelSize
        if (!WhisperModelStore.isDownloaded(appContext, size)) {
            return TranscriptionResult.Failure(
                SttFailureKind.MODEL_MISSING,
                "Modelo Whisper ${size.name} não baixado em ${WhisperModelStore.modelDir(appContext, size).absolutePath}",
                engine = engineId
            )
        }
        val startedAt = System.currentTimeMillis()
        return withContext(Dispatchers.Default) {
            try {
                val language = settings.sttLanguage.trim().ifBlank { "pt" }
                val rec = synchronized(lock) {
                    if (recognizer == null || recognizerSize != size || recognizerLanguage != language) {
                        recognizer?.release()
                        recognizer = createRecognizer(size, language)
                        recognizerSize = size
                        recognizerLanguage = language
                    }
                    recognizer!!
                }
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(captured.samples, captured.sampleRate)
                    rec.decode(stream)
                    val result = rec.getResult(stream)
                    SttGuard.requireText(
                        rawText = result.text.orEmpty(),
                        engine = engineId,
                        processingMs = System.currentTimeMillis() - startedAt,
                        language = settings.sttLanguage
                    )
                } finally {
                    runCatching { stream.release() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Falha na transcrição Sherpa/Whisper", e)
                TranscriptionResult.Failure(
                    SttFailureKind.UNAVAILABLE,
                    "Sherpa-ONNX: ${e.javaClass.simpleName}: ${e.message}",
                    engine = engineId
                )
            }
        }
    }

    private fun createRecognizer(size: WhisperModelSize, language: String): OfflineRecognizer {
        val encoder = WhisperModelStore.encoderFile(appContext, size).absolutePath
        val decoder = WhisperModelStore.decoderFile(appContext, size).absolutePath
        val tokens = WhisperModelStore.tokensFile(appContext, size).absolutePath
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80, dither = 0f),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = encoder,
                    decoder = decoder,
                    language = language,
                    task = "transcribe"
                ),
                tokens = tokens,
                numThreads = 4,
                modelType = "whisper"
            )
        )
        // AssetManager null => caminhos de arquivo (newFromFile no JNI).
        return OfflineRecognizer(null, config)
    }

    fun release() {
        synchronized(lock) {
            runCatching { recognizer?.release() }
            recognizer = null
            recognizerSize = null
            recognizerLanguage = null
        }
    }

    companion object { private const val TAG = "SherpaWhisper" }
}
