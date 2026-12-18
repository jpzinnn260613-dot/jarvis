package br.com.jarvis.service.voice

import android.service.voice.VoiceInteractionService

/**
 * Serviço que marca o Jarvis como assistente digital do sistema.
 *
 * É ele que faz o app aparecer em Configurações → Apps → Apps padrão →
 * Assistente digital. O corpo é propositalmente leve: quem trabalha quando
 * o gesto acontece é a [JarvisVoiceInteractionSession] (via
 * [JarvisVoiceInteractionSessionService]). Não ouvimos o microfone aqui.
 */
class JarvisVoiceInteractionService : VoiceInteractionService() {

    override fun onGetSupportedVoiceActions(voiceActions: Set<String>): Set<String> {
        // Não anunciamos ações estendidas (ex.: as de carro/Android Auto).
        return emptySet()
    }

    override fun onLaunchVoiceAssistFromKeyguard() {
        super.onLaunchVoiceAssistFromKeyguard()
        // Gesto feito com a tela bloqueada: abre a conversa direto; o fluxo
        // de escuta cuida de si (a Activity principal também tem
        // showWhenLocked/turnScreenOn para o caso de a sessão abri-la).
        br.com.jarvis.assistant.AssistantEngine.startConversation()
    }
}
