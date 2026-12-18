package br.com.jarvis.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.jarvis.BuildConfig
import br.com.jarvis.assistant.AssistantState
import br.com.jarvis.data.AiProvider
import br.com.jarvis.data.DiagnosticCheck
import br.com.jarvis.data.Diagnostics
import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.data.PersonalityPresets
import br.com.jarvis.data.ThemeMode
import br.com.jarvis.service.JarvisAccessibilityService
import br.com.jarvis.service.OverlayService
import br.com.jarvis.ui.theme.AccentChoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Componentes compartilhados das telas novas
// ---------------------------------------------------------------------------

@Composable
fun HubSection(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
fun HubSwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun NavRow(title: String, subtitle: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Abrir $title",
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ChipRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    FilterChip(
                        selected = option == selected,
                        onClick = { onSelect(option) },
                        label = { Text(option) }
                    )
                }
            }
        }
    }
}

/** Lança permissões de runtime e executa [action] se concedidas. */
@Composable
fun rememberPermissionRequest(onGranted: () -> Unit): (Array<String>) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) onGranted()
    }
    return { perms: Array<String> ->
        if (perms.all { p ->
                ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
            }
        ) onGranted() else launcher.launch(perms)
    }
}

// ---------------------------------------------------------------------------
// 1) Início
// ---------------------------------------------------------------------------

@Composable
fun HomeScreen(vm: JarvisViewModel, onNavigate: (String) -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.assistantState.collectAsStateWithLifecycle()
    val wakeActive by vm.wakeWordActive.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val error by vm.lastError.collectAsStateWithLifecycle()
    val capturing by vm.audioCapturing.collectAsStateWithLifecycle()
    val audioLevel by vm.audioLevel.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val missing = JarvisPermissions.missing(context)

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Text(
            "Olá${settings.userName.ifBlank { "" }.let { if (it.isBlank()) "" else ", $it" }}!",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Text(
            when (state) {
                AssistantState.LISTENING -> "Estou ouvindo… fale agora."
                AssistantState.THINKING -> "Processando…"
                AssistantState.SPEAKING -> "Falando… toque no microfone para interromper."
                AssistantState.ERROR -> error ?: "Algo não saiu como esperado."
                AssistantState.IDLE -> if (wakeActive) "Em escuta contínua: diga “${settings.wakeWord}”."
                    else "Toque no microfone ou diga “${settings.wakeWord}” com a escuta ligada."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        // Indicadores de estado
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusPill("Escuta", state == AssistantState.LISTENING || wakeActive)
            StatusPill("Processando", state == AssistantState.THINKING)
            StatusPill("Falando", state == AssistantState.SPEAKING)
            if (capturing) {
                StatusPill("Gravando ${(audioLevel * 100).toInt()}%", true)
            }
        }

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            IconButton(
                onClick = { vm.onMicrophoneTap() },
                modifier = Modifier.size(96.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
            ) {
                Icon(
                    if (state == AssistantState.IDLE) Icons.Filled.Mic else Icons.Filled.Close,
                    contentDescription = if (state == AssistantState.IDLE) "Falar com o ${settings.assistantName}" else "Interromper",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                )
            }
        }
        Text(
            if (state == AssistantState.IDLE) "Toque e fale" else "Interromper",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
        )

        if (missing.isNotEmpty()) {
            HubSection("Permissões pendentes") {
                missing.forEach { p ->
                    Text("• ${JarvisPermissions.explanation(p)}", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { onNavigate("android") }) { Text("Ver na tela Controle do Android") }
            }
        }

        HubSection("Acesso rápido") {
            NavRow("Conversar", "Tela de conversa completa") { onNavigate("chat") }
            NavRow("Personalizar", "Nome, personalidade, tema e voz") { onNavigate("personalize") }
            NavRow("Inteligência Artificial", "Chave, modelo e diagnóstico do provedor") { onNavigate("ai") }
            NavRow("Reconhecimento de voz", "Microfone, palavra de ativação e fala") { onNavigate("voice") }
            NavRow("Controle do Android", "Acessibilidade, apps instalados e permissões") { onNavigate("android") }
            NavRow("Diagnóstico", "Verificação completa do sistema") { onNavigate("diagnostics") }
        }

        if (messages.isNotEmpty()) {
            HubSection("Recente") {
                messages.takeLast(3).forEach { m ->
                    Text(
                        (if (m.role.name == "USER") "Você: " else "${settings.assistantName}: ") + m.text,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
                TextButton(onClick = { onNavigate("history") }) { Text("Ver histórico completo") }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, active: Boolean) {
    val bg = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier.clip(CircleShape).background(bg).padding(horizontal = 14.dp, vertical = 7.dp)
    ) { Text(label, color = fg, style = MaterialTheme.typography.labelMedium) }
}

// ---------------------------------------------------------------------------
// 3) Personalização
// ---------------------------------------------------------------------------

@Composable
fun PersonalizationScreen(vm: JarvisViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        HubSection("Identidade") {
            var assistant by remember(s.assistantName) { mutableStateOf(s.assistantName) }
            var userName by remember(s.userName) { mutableStateOf(s.userName) }
            var wake by remember(s.wakeWord) { mutableStateOf(s.wakeWord) }
            OutlinedTextField(
                value = assistant, onValueChange = {
                    assistant = it
                    vm.updateSettings { st -> st.copy(assistantName = it.trim().ifBlank { "Jarvis" }) }
                },
                label = { Text("Nome do assistente") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = userName, onValueChange = {
                    userName = it
                    vm.updateSettings { st -> st.copy(userName = it.trim()) }
                },
                label = { Text("Como deve chamar você (opcional)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = wake, onValueChange = {
                    wake = it
                    vm.updateSettings { st -> st.copy(wakeWord = it.trim().ifBlank { "Jarvis" }) }
                },
                label = { Text("Frase/palavra de ativação") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "A palavra vale para o texto falado e para a escuta offline. " +
                    "Se mudar com a escuta ligada, desligue e religue a escuta na tela de Voz. " +
                    "Palavras fora do vocabulário do modelo Vosk podem ser transcritas de forma aproximada — o casamento é aproximado (fuzzy).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        HubSection("Personalidade") {
            Text("Estilo", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            ChipRow(PersonalityPresets.personalities, s.personality) { p ->
                vm.updateSettings { it.copy(personality = p) }
            }
            Spacer(Modifier.height(12.dp))
            Text("Tom de voz", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            ChipRow(PersonalityPresets.tones, s.tone) { t ->
                vm.updateSettings { it.copy(tone = t) }
            }
        }

        HubSection("Aparência") {
            Text("Tema", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            ChipRow(listOf("Sistema", "Claro", "Escuro"), themeLabel(s.themeMode)) { label ->
                vm.updateSettings {
                    it.copy(themeMode = when (label) {
                        "Claro" -> ThemeMode.LIGHT
                        "Escuro" -> ThemeMode.DARK
                        else -> ThemeMode.SYSTEM
                    })
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Cor de destaque", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AccentChoices.forEach { (name, color) ->
                    val selected = s.accentColor == colorOf(color)
                    Box(
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(color)
                            .border(if (selected) 3.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                CircleShape)
                            .clickable { vm.updateSettings { st -> st.copy(accentColor = colorOf(color)) } },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) Icon(Icons.Filled.Check, contentDescription = name,
                            tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            HubSwitchRow("Animações", "Efeitos visuais da interface", s.animationsEnabled) { v ->
                vm.updateSettings { it.copy(animationsEnabled = v) }
            }
        }

        HubSection("Idioma e privacidade") {
            Text("Idioma", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            val langs = listOf("pt-BR" to "Português (BR)", "en-US" to "English (US)", "es-ES" to "Español")
            ChipRow(langs.map { it.second }, langs.firstOrNull { it.first == s.languageTag }?.second ?: "Português (BR)") { label ->
                val tag = langs.first { it.second == label }.first
                vm.updateSettings { it.copy(languageTag = tag) }
            }
            Spacer(Modifier.height(10.dp))
            HubSwitchRow(
                "Salvar histórico de conversas",
                "Se desligar, nada novo é gravado em disco e o histórico atual é apagado",
                s.saveHistory
            ) { v ->
                vm.updateSettings { it.copy(saveHistory = v) }
                if (!v) vm.clearHistory()
            }
        }
        Text(
            "As configurações ficam salvas no aparelho (chaves criptografadas) e permanecem após fechar o app.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

private fun themeLabel(mode: ThemeMode) = when (mode) {
    ThemeMode.SYSTEM -> "Sistema"; ThemeMode.LIGHT -> "Claro"; ThemeMode.DARK -> "Escuro"
}

private fun colorOf(c: Color): Long {
    fun b(v: Float) = (v * 255f).roundToInt().toLong()
    return (b(c.alpha) shl 24) or (b(c.red) shl 16) or (b(c.green) shl 8) or b(c.blue)
}

// ---------------------------------------------------------------------------
// 5) Inteligência Artificial (Gemini/Groq)
// ---------------------------------------------------------------------------

@Composable
fun AiSettingsScreen(vm: JarvisViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val testResult by vm.aiTestResult.collectAsStateWithLifecycle()
    val testing by vm.aiTesting.collectAsStateWithLifecycle()
    val diag by vm.aiDiagnostics.collectAsStateWithLifecycle()
    var newKey by remember(s.provider) { mutableStateOf("") }
    var customModel by remember(s.currentModel, s.provider) { mutableStateOf(s.currentModel) }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        HubSection("Provedor de IA") {
            ChipRow(listOf("Gemini", "Groq"), s.provider.displayName) { label ->
                vm.updateSettings {
                    it.copy(provider = if (label == "Gemini") AiProvider.GEMINI else AiProvider.GROQ)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (s.provider == AiProvider.GEMINI)
                    "Gemini: crie a chave em aistudio.google.com → Get API key. Padrão ${JarvisSettings.DEFAULT_GEMINI_MODEL}."
                else
                    "Groq: crie a chave em console.groq.com → API Keys. Padrão ${JarvisSettings.DEFAULT_GROQ_MODEL}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        HubSection("Chave de API") {
            Text(
                if (s.currentApiKey.isNotBlank()) "Chave configurada (valor oculto, guardada criptografada no aparelho)."
                else "Nenhuma chave configurada.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = newKey, onValueChange = { newKey = it },
                label = { Text("Digite para ${if (s.currentApiKey.isNotBlank()) "trocar" else "salvar"} a chave do ${s.provider.displayName}") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        vm.updateSettings { st ->
                            if (st.provider == AiProvider.GEMINI) st.copy(geminiApiKey = newKey.trim())
                            else st.copy(groqApiKey = newKey.trim())
                        }
                        newKey = ""
                    },
                    enabled = newKey.isNotBlank()
                ) { Text("Salvar chave") }
                if (s.currentApiKey.isNotBlank()) {
                    OutlinedButton(onClick = {
                        vm.updateSettings { st ->
                            if (st.provider == AiProvider.GEMINI) st.copy(geminiApiKey = "") else st.copy(groqApiKey = "")
                        }
                    }) { Text("Remover") }
                }
            }
        }

        HubSection("Modelo") {
            val models = if (s.provider == AiProvider.GEMINI) JarvisSettings.GEMINI_MODELS else JarvisSettings.GROQ_MODELS
            ChipRow(models, s.currentModel) { m ->
                customModel = m
                vm.updateSettings { st ->
                    if (st.provider == AiProvider.GEMINI) st.copy(geminiModel = m) else st.copy(groqModel = m)
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = customModel, onValueChange = { customModel = it },
                label = { Text("Modelo personalizado") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = {
                vm.updateSettings { st ->
                    if (st.provider == AiProvider.GEMINI) st.copy(geminiModel = customModel.trim())
                    else st.copy(groqModel = customModel.trim())
                }
            }) { Text("Usar modelo personalizado") }
            Text("A disponibilidade é confirmada no teste de conexão abaixo (HTTP 404 = modelo inexistente).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp))
        }

        HubSection("Conexão") {
            Text("Tempo limite: ${s.apiTimeoutSec}s")
            Slider(
                value = s.apiTimeoutSec.toFloat(),
                onValueChange = { v -> vm.updateSettings { it.copy(apiTimeoutSec = v.toInt().coerceIn(15, 180)) } },
                valueRange = 15f..180f, steps = 10
            )
            Text("Tentativas automáticas em erro temporário (429/5xx/rede): ${s.apiMaxRetries}")
            Spacer(Modifier.height(6.dp))
            ChipRow(listOf("0", "1", "2", "3"), s.apiMaxRetries.toString()) { v ->
                vm.updateSettings { it.copy(apiMaxRetries = v.toInt()) }
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = { vm.testAiConnection() }, enabled = !testing) {
                Text(if (testing) "Testando…" else "Testar conexão")
            }
            testResult?.let { r ->
                Spacer(Modifier.height(8.dp))
                Text(
                    "${if (r.ok) "OK" else "Falhou"} · HTTP ${r.httpCode ?: "—"} · ${r.latencyMs}ms\n${r.message}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (r.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
            if (diag.lastHttpCode != null || diag.lastError != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Último estado: modelo=${diag.model} · HTTP=${diag.lastHttpCode ?: "—"} · ${diag.lastLatencyMs ?: 0}ms" +
                        (diag.lastError?.let { "\n$it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        HubSection("Instruções adicionais ao prompt") {
            var extra by remember(s.systemPrompt) { mutableStateOf(s.systemPrompt) }
            OutlinedTextField(
                value = extra, onValueChange = { extra = it },
                label = { Text("Instruções extras (opcional)") },
                modifier = Modifier.fillMaxWidth().height(110.dp)
            )
            Spacer(Modifier.height(6.dp))
            Button(onClick = { vm.updateSettings { it.copy(systemPrompt = extra.trim()) } }) {
                Text("Salvar instruções")
            }
            Text("Nome, personalidade e tom são montados na tela Personalizar.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// 6) Reconhecimento de voz
// ---------------------------------------------------------------------------

@Composable
fun VoiceSettingsScreen(vm: JarvisViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val wakeActive by vm.wakeWordActive.collectAsStateWithLifecycle()
    val voices by vm.voices.collectAsStateWithLifecycle()
    val sttDiag by vm.sttDiagnostics.collectAsStateWithLifecycle()
    val downloadProgress by vm.whisperDownloadProgress.collectAsStateWithLifecycle()
    val downloadError by vm.whisperDownloadError.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val requestWake = rememberPermissionRequest { vm.setWakeWordEnabled(true) }
    var cloudKey by remember(s.openAiApiKey) { mutableStateOf("") }
    var cloudModel by remember(s.whisperCloudModel) { mutableStateOf(s.whisperCloudModel) }
    val modelBytes by produceState(0L, s.whisperModelSize, downloadProgress) {
        value = withContext(Dispatchers.IO) {
            br.com.jarvis.voice.stt.WhisperModelStore.downloadedBytes(context, s.whisperModelSize)
        }
    }
    val modelReady = modelBytes > 0

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        HubSection("Motor de reconhecimento (transcrição)") {
            Text("Whisper offline transcreve no próprio aparelho, sem internet. O modelo é baixado uma vez e fica salvo no app.")
            Spacer(Modifier.height(8.dp))
            ChipRow(
                listOf("Whisper offline (Sherpa)", "Whisper na nuvem", "Sistema Android"),
                s.sttEngine.displayName
            ) { label ->
                val engine = br.com.jarvis.data.SttEngineId.values().first { it.displayName == label }
                vm.updateSettings { it.copy(sttEngine = engine) }
            }
            sttDiag.fallbackReason?.let { reason ->
                Spacer(Modifier.height(8.dp))
                Text(reason, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(10.dp))
            Text("Idioma da transcrição", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            ChipRow(listOf("pt", "en", "es"), s.sttLanguage) { tag ->
                vm.updateSettings { it.copy(sttLanguage = tag) }
            }

            if (s.sttEngine == br.com.jarvis.data.SttEngineId.SHERPA_WHISPER) {
                Spacer(Modifier.height(14.dp))
                Text("Modelo Whisper offline", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                ChipRow(
                    br.com.jarvis.data.WhisperModelSize.values().map { it.label },
                    s.whisperModelSize.label
                ) { label ->
                    val size = br.com.jarvis.data.WhisperModelSize.values().first { it.label == label }
                    vm.updateSettings { it.copy(whisperModelSize = size) }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (modelReady) "Modelo ${s.whisperModelSize.name} baixado (${modelBytes / 1024 / 1024} MB no aparelho)."
                    else "Modelo ${s.whisperModelSize.name} ainda não baixado (~${s.whisperModelSize.approxMb} MB, uma vez só). Enquanto isso o Jarvis usa o reconhecimento do sistema.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                if (downloadProgress != null) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { downloadProgress ?: 0f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Baixando… ${((downloadProgress ?: 0f) * 100).toInt()}%")
                } else {
                    Button(onClick = { vm.downloadWhisperModel() }, enabled = s.sttLanguage.isNotBlank()) {
                        Text(if (modelReady) "Baixar/concluir download" else "Baixar modelo")
                    }
                }
                downloadError?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Recomendado: Wi-Fi. O Base entende melhor o português falado naturalmente; o Tiny é mais rápido e leve.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp))
            }

            if (s.sttEngine == br.com.jarvis.data.SttEngineId.CLOUD_WHISPER) {
                Spacer(Modifier.height(14.dp))
                Text(
                    "Atenção: com este motor, o áudio do comando é enviado à API de transcrição que você configurar. Só selecione se concordar com isso.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (s.openAiApiKey.isNotBlank()) "Chave configurada (valor oculto, guardada criptografada)."
                    else "Nenhuma chave configurada.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cloudKey, onValueChange = { cloudKey = it },
                    label = { Text("Chave da API de transcrição") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cloudModel, onValueChange = { cloudModel = it },
                    label = { Text("Modelo (ex.: whisper-1)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            vm.updateSettings {
                                it.copy(openAiApiKey = cloudKey.trim(), whisperCloudModel = cloudModel.trim())
                            }
                            cloudKey = ""
                        },
                        enabled = cloudKey.isNotBlank()
                    ) { Text("Salvar chave e modelo") }
                    if (s.openAiApiKey.isNotBlank()) {
                        OutlinedButton(onClick = { vm.updateSettings { it.copy(openAiApiKey = "") } }) {
                            Text("Remover")
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("Tempo máximo de gravação: ${s.maxRecordingSec}s")
            Slider(
                value = s.maxRecordingSec.toFloat(),
                onValueChange = { v -> vm.updateSettings { it.copy(maxRecordingSec = v.toInt().coerceIn(5, 60)) } },
                valueRange = 5f..60f, steps = 10
            )
            Text("Pausa para encerrar a gravação: ${(s.silenceEndMs / 100f) / 10f}s")
            Slider(
                value = s.silenceEndMs.toFloat(),
                onValueChange = { v -> vm.updateSettings { it.copy(silenceEndMs = v.toInt().coerceIn(600, 3000)) } },
                valueRange = 600f..3000f, steps = 11
            )
            Text("Sensibilidade da palavra de ativação: ${s.wakeSensitivity}")
            Slider(
                value = s.wakeSensitivity.toFloat(),
                onValueChange = { v -> vm.updateSettings { it.copy(wakeSensitivity = v.toInt().coerceIn(0, 100)) } },
                valueRange = 0f..100f
            )
            Text("Baixa = menos falsos positivos. Alta = acorda mais fácil, mas pode acordar à toa. Vale quando a escuta é ligada.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            sttDiag.lastTranscription?.let { last ->
                Spacer(Modifier.height(10.dp))
                Text(
                    "Última transcrição (${sttDiag.effectiveEngine.displayName}, ${sttDiag.lastProcessingMs ?: 0}ms): $last",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            sttDiag.lastErrorMessage?.let { err ->
                Text("Último erro de transcrição: $err (${sttDiag.lastErrorKind})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
        }

        HubSection("Palavra de ativação — “${s.wakeWord}” (offline, Vosk)") {
            HubSwitchRow(
                "Ouvir “${s.wakeWord}” em segundo plano",
                if (wakeActive) "Ativo agora" else "Desligado",
                s.wakeWordEnabled
            ) { enabled ->
                if (enabled) {
                    requestWake(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                } else vm.setWakeWordEnabled(false)
            }
            Text(
                "Detecção da palavra é separada da transcrição: o Vosk ouve amostras locais e só então o SpeechRecognizer transcreve o comando. " +
                    "No Android 12+, ligue com o app aberto; depois continua com a tela bloqueada. Após reiniciar, religue uma vez.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        HubSection("Transcrição (Speech-to-Text)") {
            Text("Idioma: ${s.languageTag} (definido em Personalizar). A qualidade depende do serviço de reconhecimento do aparelho (em geral o do Google) e pode precisar de internet. Texto vazio nunca é enviado à IA.")
            Spacer(Modifier.height(8.dp))
            HubSwitchRow("Conversa contínua", "Depois de responder, escuta de novo por alguns segundos sem precisar dizer “${s.wakeWord}”", s.continuousConversation) { v ->
                vm.updateSettings { it.copy(continuousConversation = v) }
            }
        }

        HubSection("Síntese de voz (Text-to-Speech)") {
            Button(onClick = { vm.testVoice() }) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp)); Text("Testar voz")
            }
            Spacer(Modifier.height(14.dp))
            Text("Velocidade da fala: ${"%.2f".format(s.ttsRate)}x")
            Slider(s.ttsRate, { v -> vm.updateSettings { it.copy(ttsRate = v) } }, valueRange = 0.5f..2f)
            Text("Tom (pitch): ${"%.2f".format(s.ttsPitch)}")
            Slider(s.ttsPitch, { v -> vm.updateSettings { it.copy(ttsPitch = v) } }, valueRange = 0.5f..2f)
            Text("Volume: ${(s.ttsVolume * 100).toInt()}%")
            Slider(s.ttsVolume, { v -> vm.updateSettings { it.copy(ttsVolume = v) } }, valueRange = 0.1f..1f)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Voz do aparelho", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.refreshVoices() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Atualizar vozes")
                }
            }
            if (voices.isEmpty()) {
                Text("Nenhuma voz listada ainda — o TTS pode estar inicializando. Toque em atualizar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                // Lista rolável enxuta com as vozes do idioma configurado
                Column(modifier = Modifier.height(180.dp).verticalScroll(rememberScrollState())) {
                    voices.forEach { voiceName ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { vm.updateSettings { it.copy(ttsVoiceName = voiceName) } }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                voiceName, modifier = Modifier.weight(1f),
                                fontWeight = if (voiceName == s.ttsVoiceName) FontWeight.Bold else FontWeight.Normal
                            )
                            if (voiceName == s.ttsVoiceName) Icon(Icons.Filled.Check, contentDescription = "Selecionada")
                        }
                    }
                }
                if (s.ttsVoiceName.isNotBlank()) {
                    TextButton(onClick = { vm.updateSettings { it.copy(ttsVoiceName = "") } }) {
                        Text("Voltar à voz padrão do idioma")
                    }
                }
            }
            Text("Para interromper a fala: toque no microfone/bolha ou diga “para” na escuta contínua.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// 7) Controle do Android
// ---------------------------------------------------------------------------

@Composable
fun AndroidControlScreen(vm: JarvisViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val a11yEnabled = JarvisAccessibilityService.isEnabled(context)
    val canDraw = OverlayService.canDraw(context)
    var appQuery by remember { mutableStateOf("") }
    var appResults by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        HubSection("Acessibilidade") {
            Text(
                if (a11yEnabled) "Serviço de acessibilidade habilitado: o ${s.assistantName} pode ler a tela, tocar em botões e rolar listas quando você pede."
                else "Desligado: sem ele, comandos como 'volte', 'toque em…' e 'leia a tela' não funcionam. Nada é executado sem o seu comando.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { Diagnostics.openAccessibilitySettings(context) }) {
                Text(if (a11yEnabled) "Revisar acessibilidade" else "Habilitar acessibilidade")
            }
        }

        HubSection("Bolha flutuante") {
            HubSwitchRow(
                "Mostrar bolha flutuante",
                if (canDraw) "Permissão concedida" else "Precisa da permissão de sobreposição",
                s.overlayEnabled
            ) { v ->
                if (v && !canDraw) Diagnostics.openOverlaySettings(context)
                else vm.setOverlayEnabled(v)
            }
        }

        HubSection("Permissões") {
            val missing = JarvisPermissions.missing(context)
            if (missing.isEmpty()) Text("Todas as permissões de runtime concedidas.")
            else missing.forEach { p ->
                Text("• ${JarvisPermissions.explanation(p)}", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 2.dp))
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                runCatching {
                    context.startActivity(Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("Abrir permissões do app") }
        }

        HubSection("Assistente padrão e bateria") {
            NavRow("Definir como assistente padrão", "Segurar o botão Home abre o ${s.assistantName}") {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            NavRow("Otimização de bateria", "Motoro­la pode matar a escuta — deixe sem otimização") {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }

        HubSection("Procurar aplicativo instalado") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = appQuery, onValueChange = { appQuery = it },
                    label = { Text("Nome do app") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = {
                    searched = true
                    appResults = findApps(context, appQuery)
                }) { Icon(Icons.Filled.Search, contentDescription = "Procurar") }
            }
            if (searched && appResults.isEmpty()) Text("Nenhum aplicativo encontrado para “$appQuery”.")
            appResults.forEach { (label, pkg) ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        context.packageManager.getLaunchIntentForPackage(pkg)?.let {
                            context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                        Text(pkg, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Abrir $label")
                }
            }
        }

        HubSection("Exemplos de comandos") {
            listOf(
                "“${s.wakeWord}, abra o YouTube”",
                "“Volte uma tela” · “Vá para a tela inicial” · “Mostre os recentes”",
                "“Abra minhas configurações”",
                "“Toque em Entrar” (com acessibilidade ligada)",
                "“Desce a tela” · “O que tem na tela?”",
                "“Quanto de bateria?” · “Que horas são?”",
                "“Liga a lanterna” · “Volume em 40”",
                "Ações sensíveis (ligar, WhatsApp, tocar) pedem confirmação por voz."
            ).forEach {
                Text("• $it", style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 3.dp))
            }
        }
    }
}

private fun findApps(context: android.content.Context, query: String): List<Pair<String, String>> {
    if (query.isBlank()) return emptyList()
    val q = query.lowercase()
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        .filter { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
        .distinctBy { it.second }
        .take(20)
}

// ---------------------------------------------------------------------------
// 8) Histórico
// ---------------------------------------------------------------------------

@Composable
fun HistoryScreen(vm: JarvisViewModel) {
    val messages by vm.messages.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    val timeFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("${messages.size} mensagens", style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f))
            Button(onClick = { confirmClear = true }, enabled = messages.isNotEmpty()) {
                Text("Limpar histórico")
            }
        }
        if (messages.isEmpty()) {
            Text(
                "Nenhuma conversa ainda. toque no microfone na tela inicial e diga “${s.wakeWord}, …”.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                items(messages.reversed(), key = { it.id }) { m ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (m.role.name == "USER")
                                MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                (if (m.role.name == "USER") "Você" else s.assistantName) +
                                    " · " + timeFmt.format(m.timestamp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(m.text, style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Limpar histórico") },
            text = { Text("Apagar todas as mensagens salvas neste aparelho? Isso não pode ser desfeito.") },
            confirmButton = {
                TextButton(onClick = { vm.clearHistory(); confirmClear = false }) { Text("Limpar") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancelar") }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// 9) Diagnóstico
// ---------------------------------------------------------------------------

@Composable
fun DiagnosticsScreen(vm: JarvisViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val testResult by vm.aiTestResult.collectAsStateWithLifecycle()
    val testing by vm.aiTesting.collectAsStateWithLifecycle()
    var refreshTick by remember { mutableStateOf(0) }

    val checks: List<DiagnosticCheck> by produceState(initialValue = emptyList(), refreshTick, s) {
        value = withContext(Dispatchers.IO) { Diagnostics.runAll(context, s) }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Verificação do sistema", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f))
            IconButton(onClick = { refreshTick++ }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Reexecutar diagnóstico")
            }
        }
        if (checks.isEmpty()) {
            Text("Executando verificações…", modifier = Modifier.padding(16.dp))
        } else {
            HubSection("Resultados") {
                checks.forEach { check ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top) {
                        Icon(
                            imageVector = when (check.ok) {
                                true -> Icons.Filled.Check
                                false -> Icons.Filled.Warning
                                null -> Icons.Filled.Info
                            },
                            contentDescription = null,
                            tint = when (check.ok) {
                                true -> MaterialTheme.colorScheme.primary
                                false -> MaterialTheme.colorScheme.error
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp).padding(top = 2.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(check.name, style = MaterialTheme.typography.bodyLarge)
                            Text(check.detail, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        HubSection("Teste da API (${s.provider.displayName} · ${s.currentModel})") {
            Button(onClick = { vm.testAiConnection(); refreshTick++ }, enabled = !testing) {
                Text(if (testing) "Testando…" else "Testar conexão agora")
            }
            testResult?.let { r ->
                Spacer(Modifier.height(8.dp))
                Text(
                    "${if (r.ok) "OK" else "Falhou"} · HTTP ${r.httpCode ?: "—"} · ${r.latencyMs}ms\n${r.message}",
                    color = if (r.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
            if (s.currentApiKey.isBlank()) {
                Text("Configure a chave na tela Inteligência Artificial para testar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Hub de ajustes (Configurações) + Sobre
// ---------------------------------------------------------------------------

@Composable
fun SettingsHubScreen(vm: JarvisViewModel, onNavigate: (String) -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        HubSection("Configurações") {
            NavRow("Configurações gerais", "Provedor, escuta, bolha e permissões") { onNavigate("general") }
            NavRow("Inteligência Artificial", "${s.provider.displayName} · ${s.currentModel}") { onNavigate("ai") }
            NavRow("Reconhecimento de voz", "Palavra de ativação, transcrição e síntese de voz") { onNavigate("voice") }
            NavRow("Controle do Android", "Acessibilidade, apps instalados, assistente padrão") { onNavigate("android") }
            NavRow("Histórico", "Conversas salvas neste aparelho") { onNavigate("history") }
            NavRow("Diagnóstico", "Microfone, modelo, API, permissões e mais") { onNavigate("diagnostics") }
            NavRow("Sobre o aplicativo", "Versão ${BuildConfig.VERSION_NAME} e capacidades") { onNavigate("about") }
        }
        HubSection("Comportamento") {
            HubSwitchRow("Conversa contínua", "Escutar de novo logo após responder", s.continuousConversation) { v ->
                vm.updateSettings { it.copy(continuousConversation = v) }
            }
            Spacer(Modifier.height(8.dp))
            HubSwitchRow("Bolha flutuante", "Toque rápido para falar de qualquer tela", s.overlayEnabled) { v ->
                if (v && !OverlayService.canDraw(context)) Diagnostics.openOverlaySettings(context)
                else vm.setOverlayEnabled(v)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            HubSection("Notificações") {
                Text("As notificações são necessárias para a escuta em segundo plano.")
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    runCatching {
                        context.startActivity(Intent(
                            Settings.ACTION_APP_NOTIFICATION_SETTINGS
                        ).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text("Abrir ajustes de notificação") }
            }
        }
    }
}

@Composable
fun AboutScreen(vm: JarvisViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        HubSection("${s.assistantName} 2.0") {
            Text("Versão ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            Text(
                "Assistente pessoal Android com voz em português: palavra de ativação offline (Vosk), " +
                    "transcrição por SpeechRecognizer, respostas faladas por TTS, inteligência na nuvem " +
                    "(Gemini/Groq com a sua chave) e controle do aparelho por APIs oficiais e " +
                    "AccessibilityService — sempre com confirmação nas ações sensíveis.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        HubSection("Capacidades") {
            listOf(
                "Conversar por voz ou texto, com histórico contextual",
                "Abrir aplicativos pelo nome (sem precisar de IA)",
                "Voltar, tela inicial, recentes e notificações (acessibilidade)",
                "Tocar em elementos da tela pelo nome e rolar listas",
                "Ler a tela atual sob pedido",
                "Ligações e WhatsApp com confirmação por voz",
                "Alarme, timer, lanterna, volume e bateria",
                "Personalização completa salva no aparelho"
            ).forEach {
                Text("• $it", style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 3.dp))
            }
        }
        HubSection("Privacidade e limites honestos") {
            Text(
                "• Suas chaves de API ficam só neste aparelho, criptografadas; nada vai para servidor do projeto.\n" +
                    "• A transcrição depende do serviço de voz do aparelho (Google) e pode usar internet.\n" +
                    "• O Android 12+ só permite iniciar a escuta de microfone em segundo plano com o app aberto; após reiniciar o aparelho, religue uma vez.\n" +
                    "• Motorola pode encerrar serviços em segundo plano: deixe o app sem otimização de bateria.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        HubSection("Tecnologias") {
            Text(
                "Kotlin · Jetpack Compose (Material 3) · Coroutines · OkHttp (SSE) · " +
                    "Android SpeechRecognizer/TTS · Vosk (offline) · EncryptedSharedPreferences",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
