package br.com.jarvis.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import br.com.jarvis.assistant.AssistantState
import br.com.jarvis.data.ChatMessage
import br.com.jarvis.data.ChatRole
import br.com.jarvis.ui.theme.HudCyan
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    assistantState: AssistantState,
    partialUserText: String,
    partialAssistantText: String,
    wakeWordActive: Boolean,
    missingPermissions: List<String>,
    onRequestPermissions: () -> Unit,
    onMicrophoneTap: () -> Unit,
    onSendText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf("") }
    val showStreaming = partialAssistantText.isNotBlank() &&
        (assistantState == AssistantState.THINKING || assistantState == AssistantState.SPEAKING)
    val showPartialUser = partialUserText.isNotBlank() &&
        assistantState == AssistantState.LISTENING

    val itemCount = messages.size + (if (showStreaming) 1 else 0) + (if (showPartialUser) 1 else 0)
    val listState = rememberLazyListState()
    LaunchedEffect(itemCount, partialAssistantText, partialUserText) {
        if (itemCount > 0) {
            runCatching { listState.animateScrollToItem(itemCount - 1) }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        JarvisOrb(
            state = assistantState,
            wakeWordActive = wakeWordActive,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 12.dp)
        )

        if (missingPermissions.isNotEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "Faltam permissões para o Jarvis funcionar direito:",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    missingPermissions.forEach { explanation ->
                        Text(
                            "• $explanation",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    Button(
                        onClick = onRequestPermissions,
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        Text("Permitir agora")
                    }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty() && !showStreaming && !showPartialUser) {
                item(key = "empty") {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        modifier = Modifier.border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outline,
                            shape = MaterialTheme.shapes.large
                        )
                    ) {
                        Text(
                            text = "Diga “Jarvis” ou toque no microfone e fale em português.\n\n" +
                                "Você também pode segurar o botão Home depois de definir o Jarvis " +
                                "como assistente padrão (Configurações → Assistente digital).\n\n" +
                                "Primeiro, cole sua chave de API gratuita nas Configurações.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            items(messages, key = { it.id }) { message ->
                MessageBubble(message)
            }

            if (showStreaming) {
                item(key = "streaming") {
                    AssistantBubble(text = partialAssistantText, streaming = true)
                }
            }
            if (showPartialUser) {
                item(key = "partial-user") {
                    UserBubble(text = partialUserText)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Falar com o Jarvis...") },
                singleLine = false,
                maxLines = 3,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilledIconButton(
                onClick = {
                    val text = draft.trim()
                    if (text.isNotEmpty()) {
                        draft = ""
                        onSendText(text)
                    }
                },
                enabled = draft.isNotBlank()
            ) {
                Icon(Icons.Filled.Send, contentDescription = "Enviar texto")
            }
            Spacer(modifier = Modifier.width(8.dp))
            val busy = assistantState == AssistantState.LISTENING ||
                assistantState == AssistantState.THINKING ||
                assistantState == AssistantState.SPEAKING
            FilledIconButton(
                onClick = onMicrophoneTap,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (busy) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            ) {
                if (busy) {
                    Icon(Icons.Filled.Stop, contentDescription = "Interromper")
                } else {
                    Icon(Icons.Filled.Mic, contentDescription = "Falar com o Jarvis")
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    if (message.role == ChatRole.USER) {
        UserBubble(text = message.text)
    } else {
        AssistantBubble(text = message.text, streaming = false)
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            ),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Text(text = text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun AssistantBubble(text: String, streaming: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                    shape = MaterialTheme.shapes.large
                )
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    "JARVIS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (streaming) "$text …" else text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

/** Orbe HUD animado: pulsa ao escutar, gira ao falar, acende ao pensar. */
@Composable
private fun JarvisOrb(
    state: AssistantState,
    wakeWordActive: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "jarvis-pulse")
    val duration = if (state == AssistantState.SPEAKING || state == AssistantState.LISTENING) {
        650
    } else {
        1_400
    }
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = duration),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val ringColor = when (state) {
        AssistantState.LISTENING -> HudCyan
        AssistantState.SPEAKING -> Color(0xFF00FFAA)
        AssistantState.THINKING -> Color(0xFFFFC107)
        AssistantState.ERROR -> Color(0xFFFF5252)
        AssistantState.IDLE -> HudCyan.copy(alpha = if (wakeWordActive) 0.85f else 0.45f)
    }
    val status = when (state) {
        AssistantState.LISTENING -> "Ouvindo... diga para interromper"
        AssistantState.THINKING -> "Pensando..."
        AssistantState.SPEAKING -> "Falando... toque em parar para interromper"
        AssistantState.ERROR -> "Algo deu errado"
        AssistantState.IDLE ->
            if (wakeWordActive) "Ouvindo “Jarvis” em segundo plano" else "Pronto. Toque no microfone ou diga “Jarvis”"
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(116.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxRadius = size.minDimension / 2f

                // halo externo pulsante (escuta/fala)
                if (state == AssistantState.LISTENING || state == AssistantState.SPEAKING) {
                    drawCircle(
                        color = ringColor.copy(alpha = 0.35f * (1f - pulse) + 0.08f),
                        radius = maxRadius * (0.78f + 0.20f * pulse),
                        center = center,
                        style = Stroke(width = 4f)
                    )
                }
                drawCircle(
                    color = ringColor.copy(alpha = 0.16f),
                    radius = maxRadius * 0.72f,
                    center = center
                )
                drawCircle(
                    color = ringColor,
                    radius = maxRadius * 0.80f,
                    center = center,
                    style = Stroke(width = 5f)
                )
                drawCircle(
                    color = ringColor.copy(alpha = 0.55f + 0.45f * pulse),
                    radius = maxRadius * 0.58f,
                    center = center,
                    style = Stroke(width = 3f)
                )
                // ticks; giram enquanto fala
                val rotation = if (state == AssistantState.SPEAKING) pulse * 360f else 0f
                for (i in 0 until 8) {
                    val angle = Math.toRadians((i * 45 + rotation).toDouble())
                    val inner = maxRadius * 0.80f
                    val outer = maxRadius * 0.94f
                    drawLine(
                        color = ringColor,
                        start = Offset(
                            center.x + cos(angle).toFloat() * inner,
                            center.y + sin(angle).toFloat() * inner
                        ),
                        end = Offset(
                            center.x + cos(angle).toFloat() * outer,
                            center.y + sin(angle).toFloat() * outer
                        ),
                        strokeWidth = 5f
                    )
                }
                drawCircle(
                    color = ringColor.copy(alpha = 0.85f),
                    radius = maxRadius * (0.20f + 0.05f * pulse),
                    center = center
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(Color.Transparent)
            )
        }
        Text(
            text = if (state == AssistantState.IDLE && !wakeWordActive) {
                "Pronto. Toque no microfone ou diga “Jarvis”"
            } else {
                status
            },
            style = MaterialTheme.typography.labelLarge,
            color = ringColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
        )
    }
}
