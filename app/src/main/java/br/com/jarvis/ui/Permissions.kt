package br.com.jarvis.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Permissões de runtime do Jarvis, com a explicação mostrada ao usuário
 * ANTES do diálogo do sistema (o Android pede contexto, não só o alerta seco).
 */
object JarvisPermissions {

    /** Permissões perigosas pedidas em runtime (a de sobreposição é especial). */
    val runtimePermissions: List<String>
        get() = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.CALL_PHONE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

    fun missing(context: Context): List<String> =
        runtimePermissions.filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) !=
                PackageManager.PERMISSION_GRANTED
        }

    fun explanation(permission: String): String = when (permission) {
        Manifest.permission.RECORD_AUDIO ->
            "Microfone: para ouvir você e a palavra de ativação “Jarvis”."
        Manifest.permission.POST_NOTIFICATIONS ->
            "Notificações: para mostrar o aviso fixo da escuta em segundo plano."
        Manifest.permission.READ_CONTACTS ->
            "Contatos: para ligar e mandar WhatsApp pelo nome da pessoa."
        Manifest.permission.CALL_PHONE ->
            "Ligações: para completar chamadas pedidas por voz."
        else -> permission
    }
}
