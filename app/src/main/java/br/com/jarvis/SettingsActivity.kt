package br.com.jarvis

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Activity de configurações referenciada em
 * res/xml/voice_interaction_service.xml (`android:settingsActivity`):
 * é esta tela que o sistema abre quando o usuário toca no nome do Jarvis
 * em "Apps padrão → Assistente digital". No 2.0 ela delega para a
 * MainActivity na tela de Configurações gerais (mesma experiência).
 */
class SettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_DEST, Dest.GENERAL.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
        finish()
    }
}
