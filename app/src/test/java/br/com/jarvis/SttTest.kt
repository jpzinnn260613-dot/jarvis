package br.com.jarvis

import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.SttEngineId
import br.com.jarvis.data.WhisperModelSize
import br.com.jarvis.voice.AudioAnalysis
import br.com.jarvis.voice.CapturedAudio
import br.com.jarvis.voice.WavEncoder
import br.com.jarvis.voice.stt.CloudSttErrors
import br.com.jarvis.voice.stt.SttEngineResolver
import br.com.jarvis.voice.stt.SttFailureKind
import br.com.jarvis.voice.stt.SttGuard
import br.com.jarvis.voice.stt.TranscriptionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SttTest {

    private fun audioOf(seconds: Float, amplitude: Float = 0.5f): CapturedAudio =
        CapturedAudio(FloatArray((seconds * 16000).toInt()) { amplitude })

    // --- análise de áudio ---

    @Test fun `rms de silencio e de fala`() {
        assertEquals(0f, AudioAnalysis.rms(FloatArray(1600)), 0.0001f)
        assertTrue(AudioAnalysis.rms(FloatArray(1600) { 0.5f }) > 0.49f)
        assertTrue(AudioAnalysis.isSilent(0f))
        assertFalse(AudioAnalysis.isSilent(0.5f))
    }

    @Test fun `guarda barra audio vazio, curto e silencioso`() {
        assertEquals(SttFailureKind.EMPTY_AUDIO, SttGuard.validateAudio(null, SttEngineId.SHERPA_WHISPER)?.kind)
        assertEquals(SttFailureKind.EMPTY_AUDIO, SttGuard.validateAudio(audioOf(0.1f), SttEngineId.SHERPA_WHISPER)?.kind)
        assertEquals(
            SttFailureKind.EMPTY_AUDIO,
            SttGuard.validateAudio(CapturedAudio(FloatArray(16000)), SttEngineId.CLOUD_WHISPER)?.kind
        )
        assertNull(SttGuard.validateAudio(audioOf(2f), SttEngineId.SHERPA_WHISPER))
    }

    @Test fun `transcricao vazia nunca vira sucesso (nada vai ao Gemini)`() {
        val r = SttGuard.requireText("   ", SttEngineId.SHERPA_WHISPER, 10, "pt")
        assertTrue(r is TranscriptionResult.Failure)
        assertEquals(SttFailureKind.EMPTY_TRANSCRIPTION, (r as TranscriptionResult.Failure).kind)
        val ok = SttGuard.requireText(" abra o YouTube ", SttEngineId.SHERPA_WHISPER, 42, "pt")
        assertEquals("abra o YouTube", (ok as TranscriptionResult.Success).text)
        assertEquals(42L, ok.processingMs)
    }

    // --- WAV (frases curtas/longas: cabecalho e tamanhos) ---

    @Test fun `wav tem cabecalho RIFF correto`() {
        val audio = audioOf(1f, 0.25f)
        val wav = WavEncoder.encode(audio)
        assertEquals(44 + 16000 * 2, wav.size)
        assertEquals("RIFF", String(wav.sliceArray(0..3), Charsets.US_ASCII))
        assertEquals("WAVE", String(wav.sliceArray(8..11), Charsets.US_ASCII))
        assertEquals("data", String(wav.sliceArray(36..39), Charsets.US_ASCII))
    }

    @Test fun `wav respeita sample rate e satura amostras`() {
        val wav = WavEncoder.encode(CapturedAudio(FloatArray(160) { 2f }, 16000))
        // primeira amostra de dados (offset 44): 32767 em little-endian = FF 7F
        assertEquals(0xFF.toByte(), wav[44])
        assertEquals(0x7F.toByte(), wav[45])
    }

    // --- resolvedor de motor / alternancia online-offline ---

    @Test fun `sherpa sem modelo cai para sistema com motivo`() {
        val s = JarvisSettings(sttEngine = SttEngineId.SHERPA_WHISPER)
        val r = SttEngineResolver.resolve(s, sherpaModelAvailable = false)
        assertEquals(SttEngineId.SYSTEM, r.engine)
        assertNotNull(r.fallbackReason)
    }

    @Test fun `sherpa com modelo usa whisper offline`() {
        val s = JarvisSettings(sttEngine = SttEngineId.SHERPA_WHISPER)
        assertEquals(SttEngineId.SHERPA_WHISPER, SttEngineResolver.resolve(s, true).engine)
    }

    @Test fun `nuvem sem chave cai para sistema e com chave usa nuvem`() {
        val noKey = JarvisSettings(sttEngine = SttEngineId.CLOUD_WHISPER, openAiApiKey = "")
        assertEquals(SttEngineId.SYSTEM, SttEngineResolver.resolve(noKey, true).engine)
        val key = JarvisSettings(sttEngine = SttEngineId.CLOUD_WHISPER, openAiApiKey = "chave-de-teste")
        assertEquals(SttEngineId.CLOUD_WHISPER, SttEngineResolver.resolve(key, false).engine)
    }

    @Test fun `sistema continua sistema`() {
        val s = JarvisSettings(sttEngine = SttEngineId.SYSTEM)
        assertEquals(SttEngineId.SYSTEM, SttEngineResolver.resolve(s, true).engine)
    }

    // --- erros da API separados por categoria ---

    @Test fun `http da nuvem mapeia por tipo`() {
        assertEquals(SttFailureKind.API_INVALID_KEY, CloudSttErrors.fromHttp(401).kind)
        assertEquals(SttFailureKind.API_INVALID_KEY, CloudSttErrors.fromHttp(403).kind)
        assertEquals(SttFailureKind.API_MODEL_NOT_FOUND, CloudSttErrors.fromHttp(404).kind)
        assertEquals(SttFailureKind.NETWORK, CloudSttErrors.fromHttp(429).kind)
        assertEquals(SttFailureKind.NETWORK, CloudSttErrors.fromHttp(503).kind)
        assertEquals(SttFailureKind.API_HTTP, CloudSttErrors.fromHttp(400).kind)
    }

    @Test fun `retry so em falha temporaria`() {
        assertTrue(CloudSttErrors.isRetryable(CloudSttErrors.fromHttp(429)))
        assertTrue(CloudSttErrors.isRetryable(CloudSttErrors.fromHttp(500)))
        assertFalse(CloudSttErrors.isRetryable(CloudSttErrors.fromHttp(401)))
        assertFalse(CloudSttErrors.isRetryable(CloudSttErrors.fromHttp(404)))
    }

    @Test fun `mensagens especificas, rede nunca vira nao entendi`() {
        val net = TranscriptionResult.Failure(SttFailureKind.NETWORK, "x")
        assertTrue(net.userMessage.contains("internet"))
        assertFalse(net.userMessage.contains("não entendi", ignoreCase = true))
        val key = TranscriptionResult.Failure(SttFailureKind.API_INVALID_KEY, "x")
        assertTrue(key.userMessage.contains("chave"))
        val perm = TranscriptionResult.Failure(SttFailureKind.PERMISSION_DENIED, "x")
        assertTrue(perm.userMessage.contains("permissão de microfone"))
    }

    // --- settings do STT ---

    @Test fun `defaults do motor de voz`() {
        val s = JarvisSettings()
        assertEquals(SttEngineId.SHERPA_WHISPER, s.sttEngine)
        assertEquals("pt", s.sttLanguage)
        assertEquals(WhisperModelSize.BASE, s.whisperModelSize)
        assertEquals("whisper-1", s.whisperCloudModel)
        assertEquals(20, s.maxRecordingSec)
        assertEquals(1200, s.silenceEndMs)
        assertEquals(70, s.wakeSensitivity)
        assertTrue(s.openAiApiKey.isBlank())
    }

    @Test fun `arquivos dos modelos sao os reais do HF`() {
        assertEquals("tiny-encoder.int8.onnx", WhisperModelSize.TINY.encoderFile)
        assertEquals("base-decoder.int8.onnx", WhisperModelSize.BASE.decoderFile)
        assertTrue(WhisperModelSize.BASE.hfBaseUrl().contains("sherpa-onnx-whisper-base"))
    }
}
