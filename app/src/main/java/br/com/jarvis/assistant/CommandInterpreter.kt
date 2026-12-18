package br.com.jarvis.assistant

import br.com.jarvis.data.TextTools
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Interpretador LOCAL de comandos do aparelho (pt-BR), executado ANTES da IA.
 *
 * Motivo: "volte uma tela", "abra o YouTube", "que horas são" não devem
 * depender de rede, chave de API nem custo de tokens — são determinísticos.
 * O que não casa aqui volta como [LocalCommand.Unknown] e segue para a IA.
 * Função pura (sem Android), testável em JVM.
 */
object CommandInterpreter {

    sealed interface LocalCommand {
        /** JSON no mesmo formato que o [ActionExecutor] já entende. */
        data class DeviceAction(val json: String) : LocalCommand
        /** Resposta pronta para falar, sem IA. */
        data class Spoken(val text: String) : LocalCommand
        data object Unknown : LocalCommand
    }

    private val ptBr = Locale("pt", "BR")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", ptBr)
    private val dateFmt = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'de' yyyy", ptBr)

    fun interpret(
        rawText: String,
        wakeWord: String = "Jarvis",
        now: LocalDateTime = LocalDateTime.now()
    ): LocalCommand {
        val text = TextTools.stripWakeWord(rawText, wakeWord)
        if (text.isBlank()) return LocalCommand.Unknown
        val n = TextTools.normalize(text)

        // --- hora/data: resposta local, sem IA ---
        if (n.contains("que horas") || n == "hora" || n.contains("horas sao") ||
            n.contains("qual e a hora") || n.contains("me diga a hora")
        ) {
            return LocalCommand.Spoken("Agora são ${now.format(timeFmt)}, senhor.")
        }
        if (n.contains("que dia") || n.contains("data de hoje") || n == "data" ||
            n.contains("dia e hoje")
        ) {
            val date = now.format(dateFmt).replaceFirstChar { it.titlecase(ptBr) }
            return LocalCommand.Spoken("Hoje é $date.")
        }

        // --- navegação do sistema (exigem AccessibilityService no executor) ---
        if (n in setOf("volte", "volta", "voltar", "volte uma tela", "voltar uma tela",
                "volte para mim", "botao voltar", "pressione voltar") ||
            n.startsWith("volte ") || n.startsWith("voltar ")
        ) return action("voltar")
        if (n.contains("tela inicial") || n == "inicio" || n.contains("va para o inicio") ||
            n.contains("botao home") || n == "home"
        ) return action("inicio")
        if (n.contains("recentes") || n.contains("multitarefa") ||
            n.contains("aplicativos recentes")
        ) return action("recentes")
        if (n.contains("notificac") && (n.contains("abra") || n.contains("abrir") ||
                n.contains("mostra") || n.contains("mostrar") || n.contains("puxa") ||
                n.contains("desliza"))
        ) return action("notificacoes")
        if (n.contains("o que tem na tela") || n.contains("descreva a tela") ||
            n.contains("leia a tela") || n.contains("o que esta na tela")
        ) return action("ler_tela")
        if (n.contains("bateria")) return action("bateria")

        // --- rolagem / clique por texto ---
        if (n.startsWith("role") || n.startsWith("rola") || n.contains("desce a tela") ||
            n.contains("sobe a tela") || n.contains("descer a tela") || n.contains("subir a tela")
        ) {
            val up = n.contains("sob") || n.contains("sub") || n.contains("cima")
            return action("rolar", "\"direcao\": \"${if (up) "subir" else "descer"}\"")
        }
        val clickTarget = listOf("toque em ", "clica em ", "clique em ", "aperte ", "toque no ", "toque na ")
            .firstNotNullOfOrNull { prefix ->
                if (n.startsWith(prefix)) n.removePrefix(prefix).trim() else null
            }
        // "toque em" precisa vir do texto ORIGINAL para preservar o rótulo falado
        if (clickTarget != null) {
            val originalTarget = originalAfter(text, clickTarget)
            return action("clicar_texto", "\"texto\": ${jsonString(originalTarget)}")
        }

        // --- lanterna (antes de "ligue", que é ligação) ---
        if (n.contains("lanterna")) {
            val off = n.contains("deslig") || n.contains("apag")
            return action("lanterna", "\"estado\": \"${if (off) "desligar" else "ligar"}\"")
        }

        // --- volume ---
        if (n.contains("volume") || n.contains("silencio") && n.contains("celular")) {
            val pct = Regex("(\\d+)\\s*(%|por cento)?").find(n)?.groupValues?.get(1)?.toIntOrNull()
            return when {
                n.contains("silenc") -> action("volume", "\"nivel\": 0")
                n.contains("aument") -> action(if (pct != null) "volume" else "aumentar_volume",
                    if (pct != null) "\"nivel\": $pct" else "")
                n.contains("diminu") || n.contains("abaix") ->
                    action(if (pct != null) "volume" else "diminuir_volume",
                        if (pct != null) "\"nivel\": $pct" else "")
                pct != null -> action("volume", "\"nivel\": $pct")
                else -> LocalCommand.Unknown
            }
        }

        // --- abrir aplicativo pelo nome ---
        val appName = openAppTarget(n)
        if (appName != null) {
            val displayName = originalAfter(text, appName) ?: appName
            return action("abrir_app", "\"app\": ${jsonString(displayName)}")
        }

        return LocalCommand.Unknown
    }

    private fun openAppTarget(n: String): String? {
        val verbs = listOf("abra o aplicativo ", "abra o app ", "abrir o aplicativo ", "abrir o app ",
            "abra o ", "abra a ", "abrir ", "abra ", "inicie o ", "inicie a ", "inicia o ",
            "execute o ", "execute a ", "procure o aplicativo ", "procure o app ",
            "procure por ", "buscar o aplicativo ", "buscar por ", "quero abrir o ", "quero abrir a ")
        for (verb in verbs) {
            if (n.startsWith(verb)) {
                val rest = n.removePrefix(verb).trim()
                    .removePrefix("aplicativo ").removePrefix("app ").trim()
                if (rest.isNotBlank() && rest.length <= 40) return rest
            }
        }
        return null
    }

    /** Recupera o nome com a capitalização original a partir do nome normalizado. */
    private fun originalAfter(original: String, normalizedTarget: String): String {
        val normWords = TextTools.normalize(original).split(" ")
        val targetWords = normalizedTarget.split(" ").filter { it.isNotBlank() }
        if (targetWords.isEmpty()) return original.trim()
        val origWords = original.trim().split(Regex("\\s+"))
        val start = normWords.indexOf(targetWords.first())
        if (start < 0) return normalizedTarget
        return origWords.drop(start).take(targetWords.size).joinToString(" ")
            .trim(' ', ',', '.', '!', '?')
    }

    private fun action(name: String, params: String = ""): LocalCommand.DeviceAction =
        LocalCommand.DeviceAction(
            if (params.isBlank()) "{\"acao\": \"$name\", \"parametros\": {}}"
            else "{\"acao\": \"$name\", \"parametros\": {$params}}"
        )

    private fun jsonString(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
