package br.com.jarvis

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import br.com.jarvis.assistant.AssistantEngine
import br.com.jarvis.data.ConversationStore
import br.com.jarvis.data.SettingsRepository

/**
 * Ponto de entrada do processo. Inicializa os singletons simples do app
 * (sem Hilt) e o canal de notificação do Foreground Service da palavra de
 * ativação.
 */
class JarvisApp : Application() {

    override fun onCreate() {
        super.onCreate()
        SettingsRepository.init(this)
        ConversationStore.init(this)
        AssistantEngine.init(this)
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        // Gelo: canais de notificação só existem a partir do Android 8 (API 26),
        // que é o nosso minSdk — nenhum if de versão necessário.
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_WAKE_WORD,
                "Palavra de ativação",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Notificação fixa enquanto o Jarvis ouve \"Jarvis\" offline" }
        )
    }

    companion object {
        const val CHANNEL_WAKE_WORD = "jarvis_wake_word"
    }
}
