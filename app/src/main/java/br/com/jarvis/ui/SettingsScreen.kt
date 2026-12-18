package br.com.jarvis.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.jarvis.data.AiProvider
import br.com.jarvis.data.JarvisSettings
import br.com.jarvis.service.OverlayService
import br.com.jarvis.voice.WakeWordManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tela de Configurações (também aberta pelo sistema via
 * `android:settingsActivity` do serviço de voz).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: JarvisSettings,
    wakeWordActive: Boolean,
    onUpdate: ((JarvisSettings) -> JarvisSettings) -> Unit,
    onWakeWordToggle: (Boolean) -> Unit,
    onOverlayToggle: (Boolean) -> Unit,
    onTestVoice: () -> Unit,
    onClearHistory: () -> Unit,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current

    var geminiKey by remember { mutableStateOf(settings.geminiApiKey) }
    var groqKey by remember { mutableStateOf(settings.groqApiKey) }
    var geminiModel by remember { mutableStateOf(settings.geminiModel) }
    var groqModel by remember { mutableStateOf(settings.groqModel) }
    var systemPrompt by remember { mutableStateOf(settings.systemPrompt) }

    var pendingWakeAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingOverlayRequest by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.all { it }
        val action = pendingWakeAction
        pendingWakeAction = null
        if (granted) action?.invoke()
    }

    // Ao voltar da tela especial de "sobrepor outros apps", liga a bolha.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, settings.overlayEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                pendingOverlayRequest &&
                OverlayService.canDraw(context)
            ) {
                pendingOverlayRequest = false
                onOverlayToggle(true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val modelAvailable by produceState<Boolean?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { WakeWordManager.isModelAvailable(context) }
    }

    fun requestWakePermissionThen(action: () -> Unit) {
        pendingWakeAction = action
        permissionLauncher.launch(
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Configurações do Jarvis") },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // -------------------------------------------------------- assistente padrão
            SectionCard(title = "Assistente do sistema") {
                Text(
                    "Para o Jarvis abrir ao segurar o botão Home, defina-o como assistente padrão:",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Definir como assistente padrão")
                }
                Text(
                    "No Android, isso fica em Configurações → Apps → Apps padrão → " +
                        "Assistente digital → Jarvis. Se o Jarvis não aparecer, reinstale o app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            // -------------------------------------------------------- IA na nuvem
            SectionCard(title = "Inteligência artificial (nuvem)") {
                Text("Provedor:", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiProvider.values().forEach { provider ->
                        OutlinedButton(
                            onClick = { onUpdate { it.copy(provider = provider) } },
                            enabled = settings.provider != provider
                        ) {
                            Text(
                                provider.displayName +
                                    if (settings.provider == provider) " ✓" else ""
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                if (settings.provider == AiProvider.GEMINI) {
                    OutlinedTextField(
                        value = geminiKey,
                        onValueChange = { value ->
                            geminiKey = value
                            onUpdate { it.copy(geminiApiKey = value.trim()) }
                        },
                        label = { Text("Chave de API do Gemini") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = geminiModel,
                        onValueChange = { value ->
                            geminiModel = value
                            onUpdate { it.copy(geminiModel = value.trim()) }
                        },
                        label = { Text("Modelo Gemini") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Grátis em aistudio.google.com → “Get API key”. Padrão: gemini-2.5-flash.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                } else {
                    OutlinedTextField(
                        value = groqKey,
                        onValueChange = { value ->
                            groqKey = value
                            onUpdate { it.copy(groqApiKey = value.trim()) }
                        },
                        label = { Text("Chave de API do Groq") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = groqModel,
                        onValueChange = { value ->
                            groqModel = value
                            onUpdate { it.copy(groqModel = value.trim()) }
                        },
                        label = { Text("Modelo Groq") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Grátis em console.groq.com → API Keys. Padrão: llama-3.3-70b-versatile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                Text(
                    "A chave fica só neste aparelho, criptografada (EncryptedSharedPreferences).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            // -------------------------------------------------------- voz
            SectionCard(title = "Voz e conversa") {
                SwitchRow(
                    title = "Conversa contínua",
                    subtitle = "Depois de responder, escuta mais alguns segundos sem precisar dizer “Jarvis”.",
                    checked = settings.continuousConversation,
                    onCheckedChange = { enabled ->
                        onUpdate { it.copy(continuousConversation = enabled) }
                    }
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { value ->
                        systemPrompt = value
                        onUpdate { it.copy(systemPrompt = value) }
                    },
                    label = { Text("Personalidade (prompt de sistema)") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onTestVoice,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Testar voz")
                }
            }

            // -------------------------------------------------------- palavra de ativação
            SectionCard(title = "Palavra de ativação offline") {
                SwitchRow(
                    title = "Ouvir “Jarvis” em segundo plano",
                    subtitle = "Vosk offline, com notificação fixa. Funciona com a tela bloqueada " +
                        "depois de ligado aqui (o Android 12+ não deixa nascer do fundo).",
                    checked = settings.wakeWordEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            requestWakePermissionThen { onWakeWordToggle(true) }
                        } else {
                            onWakeWordToggle(false)
                        }
                    }
                )
                val modelText = when (modelAvailable) {
                    true -> "Arquivos do modelo Vosk encontrados nos assets do app. " +
                        "O modelo é copiado e carregado ao ativar a escuta — se falhar, " +
                        "o erro real é falado na hora."
                    false -> "Arquivos do modelo Vosk ausentes ou incompletos nos assets " +
                        "(faltam final.mdl/uuid). Baixe o vosk-model-small-pt-0.3, " +
                        "descompacte em app/src/main/assets/model e recompile (veja o README). " +
                        "Sem ele, o Jarvis avisa por voz ao ligar."
                    null -> "Verificando os arquivos do modelo Vosk..."
                }
                Text(
                    text = modelText + if (wakeWordActive) " Escuta ativa agora." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (modelAvailable == false) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(top = 8.dp)
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { openBatterySettings(context) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Não otimizar bateria para o Jarvis")
                }
                Text(
                    "Em alguns aparelhos é preciso desativar a otimização de bateria, senão o " +
                        "Android mata a escuta em segundo plano.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            // -------------------------------------------------- acessibilidade
            SectionCard(title = "Controle do Android") {
                val a11yOn = remember(settings) {
                    br.com.jarvis.service.JarvisAccessibilityService.isEnabled(context)
                }
                Text(
                    text = if (a11yOn) {
                        "Acessibilidade ATIVA: o Jarvis pode ler a tela, tocar em botoes e rolar listas quando voce pede."
                    } else {
                        "Acessibilidade desligada: toque, leitura de tela e rolagem por comando de voz ficam indisponiveis (abrir apps e ligacoes continuam por Intents)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { br.com.jarvis.service.JarvisAccessibilityService.openSettings(context) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Ativar controle por acessibilidade")
                }
            }

            // -------------------------------------------------------- bolha
            SectionCard(title = "Bolha flutuante") {
                SwitchRow(
                    title = "Mostrar bolha flutuante",
                    subtitle = "Bolha ciano sobre outros apps: toque para falar/parar, arraste para mover.",
                    checked = settings.overlayEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !OverlayService.canDraw(context)) {
                            pendingOverlayRequest = true
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        } else {
                            onOverlayToggle(enabled)
                        }
                    }
                )
            }

            // -------------------------------------------------------- permissões / dados
            SectionCard(title = "Permissões e dados") {
                Text(
                    JarvisPermissions.runtimePermissions.joinToString("\n") { permission ->
                        "• ${JarvisPermissions.explanation(permission)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Abrir permissões do sistema")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onClearHistory,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Limpar histórico da conversa")
                }
            }

            Text(
                "Dica: segure o botão Home (ou faça o gesto) para chamar o Jarvis já como " +
                    "assistente padrão, diga “Jarvis” para acordar de longe, ou toque na bolha.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp)
            )
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 10.dp)
            )
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun openBatterySettings(context: android.content.Context) {
    val powerManager = context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager
    val intent = if (powerManager != null &&
        !powerManager.isIgnoringBatteryOptimizations(context.packageName)
    ) {
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
    } else {
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }
    runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
