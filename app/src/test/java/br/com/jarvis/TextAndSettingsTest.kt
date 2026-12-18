package br.com.jarvis

import br.com.jarvis.ai.AiClient
import br.com.jarvis.ai.AiException
import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.TextTools
import br.com.jarvis.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAndSettingsTest {

    // --- stripWakeWord / normalize / stop ---

    @Test fun `remove prefixo jarvis com virgula`() {
        assertEquals("abra o YouTube", TextTools.stripWakeWord("Jarvis, abra o YouTube"))
    }

    @Test fun `remove ei jarvis`() {
        assertEquals("que horas são", TextTools.stripWakeWord("ei jarvis que horas são"))
    }

    @Test fun `so wake word vira vazio (nada vai para a IA)`() {
        assertEquals("", TextTools.stripWakeWord("Jarvis"))
    }

    @Test fun `wake word personalizada`() {
        assertEquals("abra o WhatsApp", TextTools.stripWakeWord("Alfredo abra o WhatsApp", "Alfredo"))
    }

    @Test fun `texto sem wake word fica intacto`() {
        assertEquals("me liga depois", TextTools.stripWakeWord("me liga depois"))
    }

    @Test fun `normalize remove acentos e caixa`() {
        assertEquals("que horas sao", TextTools.normalize("Que Horas São?"))
    }

    @Test fun `stop commands`() {
        assertTrue(TextTools.isStopCommand("para"))
        assertTrue(TextTools.isStopCommand("Pare!"))
        assertFalse(TextTools.isStopCommand("para o YouTube"))
    }

    // --- prompt / settings ---

    @Test fun `prompt contem nome, usuario, personalidade e contrato JSON`() {
        val s = JarvisSettings(
            assistantName = "Alfredo",
            userName = "Jota",
            personality = "Formal",
            tone = "Profissional"
        )
        val prompt = JarvisSettings.buildSystemPrompt(s)
        assertTrue(prompt.contains("Alfredo"))
        assertTrue(prompt.contains("Jota"))
        assertTrue(prompt.contains("mordomo"))
        assertTrue(prompt.contains("Profissional"))
        assertTrue(prompt.contains("{\"acao\""))
        assertTrue(prompt.contains("português do Brasil"))
    }

    @Test fun `defaults 2_0`() {
        val s = JarvisSettings()
        assertEquals("Jarvis", s.assistantName)
        assertEquals("Jarvis", s.wakeWord)
        assertEquals(ThemeMode.DARK, s.themeMode)
        assertEquals("pt-BR", s.languageTag)
        assertEquals("gemini-2.5-flash", s.geminiModel)
        assertTrue(s.saveHistory)
        assertEquals(1.0f, s.ttsRate, 0.0001f)
    }

    @Test fun `instrucoes extras entram no prompt`() {
        val s = JarvisSettings(systemPrompt = "Nunca fale de política.")
        assertTrue(s.effectiveSystemPrompt.contains("Nunca fale de política."))
    }

    // --- erros de API ---

    @Test fun `mapeamento de erros HTTP`() {
        assertTrue(AiClient.httpErrorMessage(400).contains("recusado"))
        assertTrue(AiClient.httpErrorMessage(401).contains("chave"))
        assertTrue(AiClient.httpErrorMessage(403).contains("chave"))
        assertTrue(AiClient.httpErrorMessage(404).contains("Modelo não encontrado"))
        assertTrue(AiClient.httpErrorMessage(429).contains("Limite"))
        assertTrue(AiClient.httpErrorMessage(503).contains("instável"))
    }

    @Test fun `retry apenas em erro temporario`() {
        assertTrue(AiException("x", 429).isRetryable())
        assertTrue(AiException("x", 500).isRetryable())
        assertTrue(AiException("x", null).isRetryable())
        assertFalse(AiException("x", 400).isRetryable())
        assertFalse(AiException("x", 401).isRetryable())
        assertFalse(AiException("x", 404).isRetryable())
    }
}
