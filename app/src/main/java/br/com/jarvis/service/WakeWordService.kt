package br.com.jarvis.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import br.com.jarvis.JarvisApp
import br.com.jarvis.MainActivity
import br.com.jarvis.R
import br.com.jarvis.assistant.AssistantEngine
import br.com.jarvis.assistant.AssistantState
import br.com.jarvis.assistant.JarvisState
import br.com.jarvis.data.SettingsRepository
import br.com.jarvis.voice.TtsManager
import br.com.jarvis.voice.WakeWordManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground Service que ouve "Jarvis" offline (Vosk) em segundo plano,
 * inclusive com a tela bloqueada, com a notificação fixa exigida pelo
 * Android e o tipo `microphone` (Android 14).
 *
 * Atenção (Android 12+): um app não pode iniciar um Foreground Service de
 * microfone a partir do fundo. Por isso o serviço é iniciado pela tela de
 * Configurações (foreground), e depois continua rodando com a tela
 * bloqueada. Reinício automático após reboot exigiria uma exceção do
 * sistema que o Android não concede a esse tipo de serviço.
 */
class WakeWordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeWordManager: WakeWordManager? = null
    private var collectJob: Job? = null

    @Volatile
    private var expectingResume = false

    @Volatile
    private var conversationRunning = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wakeWordManager = WakeWordManager(
            appContext = applicationContext,
            onWakeWord = { onWakeWordHeard() },
            onError = { message -> onWakeWordError(message) },
            onReady = {
                JarvisState.setWakeWordActive(true)
                updateNotification(getString(R.string.wake_notification_text))
            },
            wakeWord = SettingsRepository.current().wakeWord,
            wakeSensitivity = SettingsRepository.current().wakeSensitivity
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SettingsRepository.update { it.copy(wakeWordEnabled = false) }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundCompat(buildNotification(getString(R.string.wake_notification_text)))

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            val message = "Preciso da permissão de microfone para ouvir o Jarvis."
            JarvisState.setError(message)
            updateNotification(message)
            stopSelf()
            return START_NOT_STICKY
        }

        if (collectJob?.isActive != true) {
            collectJob = scope.launch { watchConversationEnd() }
        }
        wakeWordManager?.start()
        return START_STICKY
    }

    override fun onDestroy() {
        collectJob?.cancel()
        wakeWordManager?.close()
        wakeWordManager = null
        JarvisState.setWakeWordActive(false)
        scope.cancel()
        super.onDestroy()
    }

    // -------------------------------------------------------------- fluxos

    private fun onWakeWordHeard() {
        JarvisState.setWakeWordActive(false)
        expectingResume = true
        conversationRunning = false
        // O WakeWordManager já pausou a escuta e liberou o microfone.
        AssistantEngine.startConversation()
    }

    private fun onWakeWordError(message: String) {
        JarvisState.setWakeWordActive(false)
        JarvisState.setError(message)
        updateNotification(message)
        scope.launch {
            TtsManager.awaitReady()
            TtsManager.speak(message, flush = true)
        }
    }

    /**
     * Quando a conversa termina (estado volta para IDLE), a palavra de
     * ativação volta a escutar automaticamente. O Vosk nunca briga pelo
     * microfone com o SpeechRecognizer.
     */
    private suspend fun watchConversationEnd() {
        JarvisState.state.collectLatest { state ->
            if (state != AssistantState.IDLE) {
                if (expectingResume) conversationRunning = true
            } else if (expectingResume && conversationRunning) {
                expectingResume = false
                conversationRunning = false
                delay(400)
                JarvisState.setWakeWordActive(true)
                wakeWordManager?.resume()
            }
        }
    }

    // ---------------------------------------------------------- notificação

    private fun buildNotification(text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            REQUEST_CONTENT,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, JarvisApp.CHANNEL_WAKE_WORD)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(getString(R.string.wake_notification_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .addAction(0, "Parar", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE)
            as android.app.NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_CONTENT = 1
        private const val REQUEST_STOP = 2
        private const val ACTION_STOP = "br.com.jarvis.STOP_WAKE_WORD"

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException (Android 12+) e
                // afins: só dá para começar da tela (foreground). Avisa sem crash.
                JarvisState.setError(
                    "Não consegui ativar a escuta em segundo plano agora. " +
                        "Abra o Jarvis e ligue a palavra de ativação de novo."
                )
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}
