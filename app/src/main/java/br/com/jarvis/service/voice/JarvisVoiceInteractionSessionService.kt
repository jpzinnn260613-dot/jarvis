package br.com.jarvis.service.voice

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Fábrica de sessões: o sistema chama [onNewSession] a cada gesto do
 * assistente (segurar Home / gesto) e usa a sessão retornada.
 * Referenciado em res/xml/voice_interaction_service.xml (sessionService).
 */
class JarvisVoiceInteractionSessionService : VoiceInteractionSessionService() {

    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return JarvisVoiceInteractionSession(this)
    }
}
