package br.com.jarvis.service.voice

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import br.com.jarvis.assistant.AssistantEngine

/**
 * Sessão do assistente: é aqui que o gesto "segurar Home" vira conversa.
 *
 * A UI é nossa (bolha flutuante + tela de chat), então desabilitamos a UI
 * padrão da sessão com setUiEnabled(false) e encerramos a sessão logo após
 * disparar o AssistantEngine — ele roda no escopo do aplicativo, então
 * sobrevive ao fim da sessão (hide() não cancela a conversa).
 */
class JarvisVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    init {
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        closeSystemDialogs()
        AssistantEngine.startConversation()
        hide()
    }

    override fun onHide() {
        // Nada a limpar: o engine é do processo do app, não desta sessão.
        super.onHide()
    }
}
