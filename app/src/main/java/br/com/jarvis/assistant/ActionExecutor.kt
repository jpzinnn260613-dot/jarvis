package br.com.jarvis.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import br.com.jarvis.service.JarvisAccessibilityService
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer

/**
 * Executa as ações pedidas à IA. O modelo responde somente com
 * `{"acao": "...", "parametros": {...}}` e esta classe traduz isso para
 * Intents do Android.
 *
 * Ações sensíveis (ligar, enviar mensagem) passam por [confirmar], que é a
 * confirmação por voz: o engine fala a pergunta e escuta "sim"/"não".
 */
class ActionExecutor(
    private val context: Context,
    private val confirmar: suspend (pergunta: String) -> Boolean
) {
    private var torchOn = false
    private var torchCameraId: String? = null

    suspend fun execute(rawJson: String): String {
        val root = parseObject(rawJson) ?: return "Não entendi a ação solicitada. Pode repetir?"
        val params = root.optJSONObject("parametros") ?: JSONObject()
        val action = normalize(root.optString("acao"))

        return try {
            when {
                action in setOf("abrir_app", "abrir_aplicativo", "abrir aplicativo", "open_app") ->
                    openApp(params)
                action in setOf("ligar", "call", "ligar_para") ->
                    callContact(params)
                action in setOf("whatsapp", "mensagem_whatsapp", "enviar_whatsapp", "whats") ->
                    whatsappMessage(params)
                action in setOf("alarme", "despertador", "alarm") ->
                    setAlarm(params)
                action in setOf("timer", "temporizador", "cronometro") ->
                    setTimer(params)
                action in setOf("youtube", "video_no_youtube", "ver_youtube") ->
                    openYouTube(params)
                action in setOf("abrir_site", "site", "navegador", "abrir_url", "open_site") ->
                    openSite(params)
                action in setOf("lanterna", "flashlight", "torch") ->
                    toggleFlashlight(params, action)
                action in setOf("volume", "ajustar_volume", "aumentar_volume", "diminuir_volume") ->
                    setVolume(params, action)
                action in setOf("clicar_texto", "tocar_texto", "clicar", "click_text", "tocar_em") ->
                    clickByText(params)
                action in setOf("voltar", "back") ->
                    globalAction(JarvisAccessibilityService.ACTION_BACK, "Voltando.")
                action in setOf("inicio", "tela_inicial", "home") ->
                    globalAction(JarvisAccessibilityService.ACTION_HOME, "Indo para a tela inicial.")
                action in setOf("recentes", "recents") ->
                    globalAction(JarvisAccessibilityService.ACTION_RECENTS, "Abrindo os recentes.")
                action in setOf("ler_tela", "o_que_tem_na_tela", "descreva_a_tela") ->
                    readScreen()
                action in setOf("rolar", "descer", "subir", "scroll") ->
                    scrollScreen(params, action)
                action in setOf("bateria", "battery", "nivel_bateria") -> batteryInfo()
                action in setOf("notificacoes", "notifications", "central_notificacoes") ->
                    globalAction(JarvisAccessibilityService.ACTION_NOTIFICATIONS, "Abrindo as notificações.")
                else -> "Não conheço essa ação ainda, senhor."
            }
        } catch (e: Exception) {
            "Não consegui executar isso agora. Tente de novo."
        }
    }

    // ------------------------------------------------------------------ apps

    private fun openApp(params: JSONObject): String {
        val name = paramString(params, "app", "aplicativo", "nome", "package")
            ?: return "Qual aplicativo você quer abrir?"
        val pm = context.packageManager

        // 1) nome do pacote direto
        pm.getLaunchIntentForPackage(name)?.let { intent ->
            context.startActivity(intent.newTask())
            return "Abrindo $name."
        }

        // 2) busca pelo rótulo (nome que aparece na gaveta)
        val wanted = normalize(name)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launcher, 0)
        val match = resolved.firstOrNull { info ->
            val label = normalize(info.loadLabel(pm).toString())
            label == wanted || label.contains(wanted) || wanted.contains(label)
        } ?: return "Não encontrei o aplicativo $name."

        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "Não consegui abrir $name."
        context.startActivity(intent.newTask())
        return "Abrindo ${match.loadLabel(pm)}."
    }

    // ------------------------------------------------------------- ligações/WhatsApp

    private suspend fun callContact(params: JSONObject): String {
        val rawNumber = paramString(params, "numero", "telefone", "tel")
        val contactName = paramString(params, "contato", "nome", "destinatario")
        val number = rawNumber ?: contactName?.let { resolveContactNumber(it) }

        if (number.isNullOrBlank()) {
            return contactName?.let { "Não encontrei o número de $it nos contatos." }
                ?: "Para quem você quer ligar?"
        }
        val who = contactName ?: number
        return callAfterConfirmation(who, number)
    }

    private suspend fun callAfterConfirmation(who: String, number: String): String {
        if (!confirmar("Posso ligar para $who agora?")) return "Ok, ligação cancelada."
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return "Preciso da permissão de chamadas para ligar. Abra as permissões do Jarvis."
        }
        val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number"))
        context.startActivity(intent.newTask())
        return "Ligando para $who."
    }

    private suspend fun whatsappMessage(params: JSONObject): String {
        val rawNumber = paramString(params, "numero", "telefone", "tel")
        val contactName = paramString(params, "contato", "nome", "destinatario")
        val text = paramString(params, "mensagem", "texto", "msg", "mensagem_texto") ?: ""
        val number = rawNumber ?: contactName?.let { resolveContactNumber(it) }

        if (number.isNullOrBlank()) {
            return contactName?.let { "Não encontrei o número de $it nos contatos." }
                ?: "Para quem você quer mandar o WhatsApp?"
        }
        val who = contactName ?: number
        val question = if (text.isNotBlank()) {
            "Posso enviar pelo WhatsApp para $who a mensagem: $text?"
        } else {
            "Posso abrir o WhatsApp para $who?"
        }
        if (!confirmar(question)) return "Ok, mensagem cancelada."

        val digits = brazilianNumber(number)
        val url = "https://wa.me/$digits" +
            if (text.isNotBlank()) "?text=${URLEncoder.encode(text, "UTF-8")}" else ""
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).newTask()
        // O WhatsApp abre já com o texto pronto; o envio em si é 1 toque do usuário
        // (a API oficial não permite enviar sozinho sem o WhatsApp Business API).
        runCatching { context.startActivity(intent) }
            .recoverCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).newTask()
                        .setPackage("com.whatsapp")
                )
            }
        return if (text.isNotBlank()) {
            "Abrindo o WhatsApp com a mensagem pronta para $who."
        } else {
            "Abrindo o WhatsApp com $who."
        }
    }

    private fun brazilianNumber(number: String): String {
        val digits = number.filter { it.isDigit() }
        return when {
            digits.startsWith("55") && digits.length >= 12 -> digits
            digits.length in 10..11 -> "55$digits" // DDD + número, sem DDI
            else -> digits
        }
    }

    private fun resolveContactNumber(name: String): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            arrayOf("%${name.trim()}%"),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
                if (index >= 0) return cursor.getString(index)?.takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    // ------------------------------------------------------------------ relógio

    private fun setAlarm(params: JSONObject): String {
        val horaTexto = paramString(params, "hora", "horario", "alarm_time")
        val (hour, minute) = parseTime(horaTexto)
            ?: intPair(params, "horas", "hora_int", "hour")?.let { it to (params.optInt("minutos", 0)) }
            ?: return "Para que horas você quer o alarme?"

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            paramString(params, "rotulo", "label", "nome")?.let {
                putExtra(AlarmClock.EXTRA_MESSAGE, it)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Alarme ajustado para %02d:%02d.".format(hour, minute)
    }

    private fun setTimer(params: JSONObject): String {
        val seconds = when {
            params.has("segundos") -> params.optInt("segundos")
            params.has("duracao_segundos") -> params.optInt("duracao_segundos")
            params.has("minutos") -> (params.optDouble("minutos") * 60).toInt()
            params.has("duracao_minutos") -> (params.optDouble("duracao_minutos") * 60).toInt()
            params.has("duracao") -> (params.optDouble("duracao") * 60).toInt()
            else -> 0
        }
        if (seconds <= 0) return "Por quanto tempo você quer o timer?"

        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            paramString(params, "rotulo", "label")?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        val minutes = seconds / 60
        return if (seconds % 60 == 0) "Timer de $minutes minutos iniciado."
        else "Timer de $seconds segundos iniciado."
    }

    private fun parseTime(raw: String?): Pair<Int, Int>? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.trim().split(":", "-").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0].coerceIn(0, 23) to parts[1].coerceIn(0, 59)
            1 -> parts[0].coerceIn(0, 23) to 0
            else -> null
        }
    }

    private fun intPair(params: JSONObject, vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { key ->
            if (params.has(key)) params.optInt(key, -1).takeIf { it >= 0 } else null
        }

    // --------------------------------------------------------------- web/vídeo

    private fun openYouTube(params: JSONObject): String {
        val query = paramString(params, "busca", "query", "video", "termo", "texto")
        val url = if (!query.isNullOrBlank()) {
            "https://www.youtube.com/results?search_query=${URLEncoder.encode(query, "UTF-8")}"
        } else {
            "https://www.youtube.com"
        }
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).newTask())
        return if (!query.isNullOrBlank()) "Abrindo o YouTube com $query." else "Abrindo o YouTube."
    }

    private fun openSite(params: JSONObject): String {
        val raw = paramString(params, "url", "site", "endereco", "link")
            ?: return "Qual site você quer abrir?"
        val url = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            else -> "https://$raw"
        }
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).newTask())
        return "Abrindo $raw."
    }

    // ------------------------------------------------------------ hardware

    private fun toggleFlashlight(params: JSONObject, @Suppress("UNUSED_PARAMETER") action: String): String {
        val desiredRaw = paramString(params, "estado", "acao", "ligar", "valor")?.lowercase()
        val shouldTurnOn = when {
            desiredRaw in setOf("desligar", "apagar", "off", "false", "nao", "não") -> false
            desiredRaw in setOf("ligar", "acender", "on", "true", "sim") -> true
            else -> !torchOn // sem estado explícito, alterna
        }

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return "Este aparelho não tem lanterna acessível."
        val cameraId = torchCameraId ?: manager.cameraIdList.firstOrNull { id ->
            val supported = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val facing = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING)
            supported && facing == CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull()
            ?: return "Não encontrei a lanterna."

        torchCameraId = cameraId
        manager.setTorchMode(cameraId, shouldTurnOn)
        torchOn = shouldTurnOn
        return if (shouldTurnOn) "Lanterna ligada." else "Lanterna desligada."
    }

    private fun setVolume(params: JSONObject, action: String): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Não consegui ajustar o volume."
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return "Não consegui ajustar o volume."

        val levelPercent = when {
            params.has("nivel") -> params.optInt("nivel")
            params.has("percentual") -> params.optInt("percentual")
            params.has("valor") -> params.optInt("valor")
            action == "aumentar_volume" || paramString(params, "direcao") == "aumentar" ->
                ((audio.getStreamVolume(AudioManager.STREAM_MUSIC) + max / 5) * 100 / max)
            action == "diminuir_volume" || paramString(params, "direcao") == "diminuir" ->
                ((audio.getStreamVolume(AudioManager.STREAM_MUSIC) - max / 5) * 100 / max)
            else -> -1
        }
        if (levelPercent !in 0..100) return "Qual nível de volume você quer, de zero a cem?"

        val target = (levelPercent * max / 100).coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        return "Volume ajustado para $levelPercent por cento."
    }

    // ------------------------------------------------- acessibilidade

    private fun accessibility(): JarvisAccessibilityService? = JarvisAccessibilityService.current()

    private fun accessibilityMissing(): String =
        "O controle por acessibilidade esta desligado. Ative o Jarvis em Configuracoes > Acessibilidade e tente de novo."

    private suspend fun clickByText(params: JSONObject): String {
        val target = paramString(params, "texto", "alvo", "botao", "elemento")
            ?: return "Em qual botao devo tocar?"
        val service = accessibility() ?: return accessibilityMissing()
        if (!confirmar("Posso tocar em $target agora?")) return "Ok, nao toquei em nada."
        val clicked = service.clickByText(target)
        return if (clicked != null) "Toquei em $clicked." else "Nao encontrei $target na tela."
    }

    private fun globalAction(action: Int, successText: String): String {
        val service = accessibility() ?: return accessibilityMissing()
        return if (service.global(action)) successText
        else "Nao consegui executar isso agora."
    }

    private fun readScreen(): String {
        val service = accessibility() ?: return accessibilityMissing()
        val texts = service.visibleTexts()
        if (texts.isEmpty()) return "A tela parece vazia agora."
        val joined = texts.joinToString(", ").take(400)
        return "Na tela vejo: $joined."
    }

    private fun scrollScreen(params: JSONObject, action: String): String {
        val service = accessibility() ?: return accessibilityMissing()
        val up = action == "subir" || paramString(params, "direcao") == "subir"
        val hint = paramString(params, "alvo", "lista")
        val ok = service.scroll(hint, forward = !up)
        return if (ok) (if (up) "Rolando para cima." else "Rolando para baixo.")
        else "Nao encontrei nada para rolar na tela."
    }

    private fun batteryInfo(): String {
        val intent = context.registerReceiver(null, android.content.IntentFilter(
            android.content.Intent.ACTION_BATTERY_CHANGED)) ?: return "Não consegui ler a bateria."
        val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
        val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS,
            android.os.BatteryManager.BATTERY_STATUS_UNKNOWN)
        if (level < 0 || scale <= 0) return "Não consegui ler a bateria."
        val pct = level * 100 / scale
        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
        return if (charging) "A bateria está em $pct por cento e carregando."
        else "A bateria está em $pct por cento."
    }

    // ------------------------------------------------------------------ utils

    private fun parseObject(raw: String): JSONObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
            ?: runCatching { JSONObject(raw.trim()) }.getOrNull()
    }

    private fun paramString(params: JSONObject, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            params.optString(key, "").trim().takeIf { it.isNotEmpty() }
        }

    private fun normalize(text: String): String {
        val noAccents = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        return noAccents.replace(Regex("[^a-z0-9]+"), "_").trim('_')
    }

    private fun Intent.newTask(): Intent = apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
