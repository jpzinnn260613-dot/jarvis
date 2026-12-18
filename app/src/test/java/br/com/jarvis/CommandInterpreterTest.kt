package br.com.jarvis

import br.com.jarvis.assistant.CommandInterpreter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class CommandInterpreterTest {

    private val now = LocalDateTime.of(2026, 12, 18, 14, 35)

    private fun jsonOf(text: String, wake: String = "Jarvis"): String? =
        (CommandInterpreter.interpret(text, wake, now) as? CommandInterpreter.LocalCommand.DeviceAction)?.json

    @Test fun `voltar uma tela`() {
        assertEquals("{\"acao\": \"voltar\", \"parametros\": {}}", jsonOf("volte uma tela"))
    }

    @Test fun `tela inicial e recentes`() {
        assertTrue(jsonOf("vá para a tela inicial")!!.contains("\"inicio\""))
        assertTrue(jsonOf("mostre os recentes")!!.contains("recentes"))
    }

    @Test fun `abra aplicativo com wake word`() {
        val json = jsonOf("Jarvis, abra o YouTube")!!
        assertTrue(json.contains("\"abrir_app\""))
        assertTrue(json.contains("YouTube"))
    }

    @Test fun `procure aplicativo`() {
        val json = jsonOf("procure o aplicativo Minecraft")!!
        assertTrue(json.contains("abrir_app") && json.contains("Minecraft"))
    }

    @Test fun `lanterna ligar e desligar`() {
        assertTrue(jsonOf("ligue a lanterna")!!.contains("\"ligar\""))
        assertTrue(jsonOf("apague a lanterna")!!.contains("\"desligar\""))
    }

    @Test fun `volume percentual e aumentar`() {
        assertTrue(jsonOf("volume em 40")!!.contains("\"nivel\": 40"))
        assertTrue(jsonOf("aumente o volume")!!.contains("aumentar_volume"))
    }

    @Test fun `toque em texto preserva rotulo`() {
        val json = jsonOf("toque em Entrar")!!
        assertTrue(json.contains("clicar_texto") && json.contains("Entrar"))
    }

    @Test fun `rolar para baixo e para cima`() {
        assertTrue(jsonOf("desce a tela")!!.contains("descer"))
        assertTrue(jsonOf("sobe a tela")!!.contains("subir"))
    }

    @Test fun `hora e data locais sem IA`() {
        val time = CommandInterpreter.interpret("que horas são?", "Jarvis", now)
        assertEquals("Agora são 14:35, senhor.", (time as CommandInterpreter.LocalCommand.Spoken).text)
        val date = CommandInterpreter.interpret("que dia é hoje?", "Jarvis", now)
        val dateText = (date as CommandInterpreter.LocalCommand.Spoken).text
        assertTrue(dateText.contains("18 de dezembro de 2026"))
    }

    @Test fun `bateria e ler tela`() {
        assertTrue(jsonOf("quanto de bateria?")!!.contains("bateria"))
        assertTrue(jsonOf("o que tem na tela?")!!.contains("ler_tela"))
    }

    @Test fun `conversa comum volta Unknown para a IA`() {
        assertEquals(
            CommandInterpreter.LocalCommand.Unknown,
            CommandInterpreter.interpret("me conta uma piada", "Jarvis", now)
        )
        assertEquals(
            CommandInterpreter.LocalCommand.Unknown,
            CommandInterpreter.interpret("qual é a capital da França?", "Jarvis", now)
        )
    }

    @Test fun `wake word personalizada`() {
        val json = jsonOf("Alfredo, abra o WhatsApp", wake = "Alfredo")!!
        assertTrue(json.contains("abrir_app") && json.contains("WhatsApp"))
    }
}
