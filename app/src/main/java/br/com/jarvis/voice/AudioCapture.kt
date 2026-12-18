package br.com.jarvis.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Áudio capturado: amostras float em [-1, 1], mono. */
data class CapturedAudio(
    val samples: FloatArray,
    val sampleRate: Int = SAMPLE_RATE_HZ
) {
    val durationMs: Long get() = samples.size * 1000L / sampleRate
    val rms: Float get() = AudioAnalysis.rms(samples)
    override fun equals(other: Any?): Boolean =
        other is CapturedAudio && sampleRate == other.sampleRate && samples.contentEquals(other.samples)
    override fun hashCode(): Int = 31 * sampleRate + samples.contentHashCode()

    companion object { const val SAMPLE_RATE_HZ = 16_000 }
}

sealed interface CaptureResult {
    data class Success(val audio: CapturedAudio) : CaptureResult
    data object PermissionDenied : CaptureResult
    data object EmptyAudio : CaptureResult
    data class InitFailed(val detail: String) : CaptureResult
}

/** Análise pura de áudio (testável em JVM, sem Android). */
object AudioAnalysis {

    /** RMS normalizado [0, 1] de amostras float. */
    fun rms(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): Float {
        if (length <= 0) return 0f
        var sum = 0.0
        val end = minOf(samples.size, offset + length)
        for (i in offset until end) { val v = samples[i].toDouble(); sum += v * v }
        val count = (end - offset).coerceAtLeast(1)
        return kotlin.math.sqrt(sum / count).toFloat()
    }

    /** RMS de um trecho PCM 16-bit (valores -32768..32767) normalizado [0, 1]. */
    fun rmsPcm16(data: ShortArray, offset: Int = 0, length: Int = data.size - offset): Float {
        if (length <= 0) return 0f
        var sum = 0.0
        val end = minOf(data.size, offset + length)
        for (i in offset until end) { val v = data[i] / 32768.0; sum += v * v }
        val count = (end - offset).coerceAtLeast(1)
        return kotlin.math.sqrt(sum / count).toFloat()
    }

    /** Limiar abaixo do qual um trecho é tratado como silêncio (ruído ambiente baixo). */
    const val SILENCE_RMS_THRESHOLD = 0.012f

    fun isSilent(rms: Float): Boolean = rms < SILENCE_RMS_THRESHOLD

    /** Áudio aproveitável para STT: duração mínima e energia acima do silêncio. */
    fun isUsable(audio: CapturedAudio, minDurationMs: Long = 300): Boolean =
        audio.durationMs >= minDurationMs && !isSilent(audio.rms)
}

/** Codifica amostras float como WAV PCM16 mono (para a API Whisper na nuvem). Puro/testável. */
object WavEncoder {

    fun encode(audio: CapturedAudio): ByteArray {
        val pcm = ByteArray(audio.samples.size * 2)
        val buffer = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in audio.samples) {
            val v = (sample.coerceIn(-1f, 1f) * 32767f).toInt()
            buffer.putShort(v.toShort())
        }
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun ascii(s: String) { out.write(s.toByteArray(Charsets.US_ASCII)) }
        fun u32(v: Int) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()) }
        fun u16(v: Int) { out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()) }
        ascii("RIFF"); u32(36 + pcm.size); ascii("WAVE")
        ascii("fmt "); u32(16); u16(1); u16(1)
        u32(audio.sampleRate); u32(audio.sampleRate * 2); u16(2); u16(16)
        ascii("data"); u32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}

/**
 * Captura de áudio via [AudioRecord]: 16 kHz, mono, PCM 16 bits — o formato
 * esperado por Whisper/Sherpa e pela API na nuvem.
 *
 * Encerra quando: o tempo máximo é atingido, OU silêncio sustentado por
 * [silenceEndMs] após alguma fala (nunca corta no meio por silêncio inicial
 * curto). Expõe nível instantâneo via [onLevel] para a UI mostrar que o
 * microfone está capturando. Nada é enviado a lugar algum aqui: a captura
 * só devolve as amostras em memória.
 */
class AudioCapture(private val context: Context) {

    private val appContext = context.applicationContext

    suspend fun record(
        maxDurationMs: Long,
        silenceEndMs: Long,
        onLevel: (Float) -> Unit = {}
    ): CaptureResult = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext CaptureResult.PermissionDenied
        }

        val sampleRate = CapturedAudio.SAMPLE_RATE_HZ
        val minBufferBytes = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufferBytes <= 0) {
            return@withContext CaptureResult.InitFailed(
                "getMinBufferSize inválido ($minBufferBytes) para ${sampleRate}Hz/mono/PCM16"
            )
        }
        val chunkSamples = sampleRate / 5 // janelas de 200 ms
        val bufferBytes = maxOf(minBufferBytes, chunkSamples * 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (e: Exception) {
            return@withContext CaptureResult.InitFailed("AudioRecord indisponível: ${e.javaClass.simpleName}")
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            val state = recorder.state
            runCatching { recorder.release() }
            return@withContext CaptureResult.InitFailed("AudioRecord não inicializou (state=$state)")
        }

        val collected = mutableListOf<Short>()
        val chunk = ShortArray(chunkSamples)
        var speechSeen = false
        var silenceMsAccum = 0L
        var elapsedMs = 0L
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return@withContext CaptureResult.InitFailed(
                    "startRecording recusado (recordingState=${recorder.recordingState})"
                )
            }
            while (elapsedMs < maxDurationMs) {
                currentCoroutineContext().ensureActive()
                val read = recorder.read(chunk, 0, chunk.size)
                if (read <= 0) {
                    Log.w(TAG, "AudioRecord.read retornou $read")
                    break
                }
                for (i in 0 until read) collected.add(chunk[i])
                val level = AudioAnalysis.rmsPcm16(chunk, 0, read)
                onLevel(level)
                val windowMs = read * 1000L / sampleRate
                elapsedMs += windowMs
                if (!AudioAnalysis.isSilent(level)) {
                    speechSeen = true
                    silenceMsAccum = 0
                } else if (speechSeen) {
                    silenceMsAccum += windowMs
                    if (silenceMsAccum >= silenceEndMs) break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Falha durante a captura", e)
            return@withContext CaptureResult.InitFailed("Falha na captura: ${e.javaClass.simpleName}")
        } finally {
            runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
            runCatching { recorder.release() }
            onLevel(0f)
        }

        if (collected.isEmpty()) return@withContext CaptureResult.EmptyAudio
        val floats = FloatArray(collected.size) { collected[it] / 32768f }
        val audio = CapturedAudio(floats, sampleRate)
        if (!AudioAnalysis.isUsable(audio)) return@withContext CaptureResult.EmptyAudio
        CaptureResult.Success(audio)
    }

    companion object {
        private const val TAG = "AudioCapture"

        /** O aparelho consegue capturar em 16 kHz mono PCM16? (diagnóstico) */
        fun isSupported(): Boolean =
            AudioRecord.getMinBufferSize(
                CapturedAudio.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ) > 0
    }
}
