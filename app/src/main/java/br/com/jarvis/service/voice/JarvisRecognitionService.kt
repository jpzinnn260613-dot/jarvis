package br.com.jarvis.service.voice

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * RecognitionService do Jarvis.
 *
 * Obrigatório para o Android validar o `VoiceInteractionService` e listar o
 * app em Configurações → Apps → Apps padrão → Assistente digital: sem o
 * atributo `android:recognitionService` no voice_interaction_service.xml
 * apontando para uma classe existente, o app simplesmente não aparece.
 *
 * Implementação: proxy para o reconhecedor padrão do sistema (em geral o do
 * Google), encontrado via PackageManager EXCLUINDO este próprio componente
 * — assim não há recursão caso o Jarvis seja também o reconhecedor de voz
 * padrão. O reconhecimento principal do assistente (AssistantEngine) segue
 * usando o SpeechRecognizer diretamente, como antes: nada muda no engine,
 * no Vosk, na IA ou no TTS.
 *
 * O SpeechRecognizer exige criação/operação na thread principal, por isso
 * tudo é postado no Handler da main e o delegate é destruído ao fim de
 * cada sessão (o serviço é stateless por contrato do framework).
 */
class JarvisRecognitionService : RecognitionService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var destroyed = false

    private var delegate: SpeechRecognizer? = null

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        if (listener == null) return
        mainHandler.post {
            if (destroyed) {
                listener.error(SpeechRecognizer.ERROR_CLIENT)
                return@post
            }
            startWithDelegate(recognizerIntent, listener)
        }
    }

    override fun onStopListening(listener: Callback?) {
        // Apenas pedimos o fim da escuta; o resultado (ou erro) ainda é
        // entregue pelo delegate antes de destruí-lo.
        mainHandler.post {
            runCatching { delegate?.stopListening() }
        }
    }

    override fun onCancel(listener: Callback?) {
        mainHandler.post {
            runCatching { delegate?.cancel() }
            destroyDelegate()
        }
    }

    override fun onDestroy() {
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        destroyDelegate()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ delegate

    private fun startWithDelegate(recognizerIntent: Intent?, callback: Callback) {
        destroyDelegate()

        val delegateComponent = findDelegateComponent()
        if (delegateComponent == null) {
            Log.w(TAG, "Nenhum reconhecedor padrão do sistema encontrado")
            callback.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }

        val recognizer = runCatching {
            SpeechRecognizer.createSpeechRecognizer(applicationContext, delegateComponent)
        }.getOrElse {
            Log.w(TAG, "Não consegui criar o SpeechRecognizer delegate", it)
            callback.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        delegate = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                callback.readyForSpeech(params ?: Bundle())
            }

            override fun onBeginningOfSpeech() {
                callback.beginningOfSpeech()
            }

            override fun onRmsChanged(rmsdB: Float) {
                callback.rmsChanged(rmsdB)
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                callback.bufferReceived(buffer)
            }

            override fun onEndOfSpeech() {
                callback.endOfSpeech()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                callback.partialResults(partialResults ?: Bundle())
            }

            override fun onResults(results: Bundle?) {
                callback.results(results ?: Bundle())
                destroyDelegate()
            }

            override fun onError(error: Int) {
                callback.error(error)
                destroyDelegate()
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        runCatching {
            // Repassa a intenção original do chamador (idioma, modelo etc.).
            recognizer.startListening(recognizerIntent ?: defaultIntent())
        }.onFailure {
            Log.w(TAG, "Delegate recusou startListening", it)
            callback.error(SpeechRecognizer.ERROR_CLIENT)
            destroyDelegate()
        }
    }

    /**
     * Primeiro serviço de reconhecimento do sistema que não seja este.
     * A lista já vem ordenada (o padrão atual tende a vir primeiro).
     */
    private fun findDelegateComponent(): ComponentName? {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val candidates = runCatching {
            packageManager.queryIntentServices(intent, 0)
        }.getOrDefault(emptyList())

        return candidates.firstOrNull { info ->
            val activityInfo = info.serviceInfo ?: return@firstOrNull false
            !(activityInfo.packageName == packageName &&
                activityInfo.name == javaClass.name)
        }?.let { info ->
            val activityInfo = info.serviceInfo
            if (activityInfo == null) null
            else ComponentName(activityInfo.packageName, activityInfo.name)
        }
    }

    private fun defaultIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

    private fun destroyDelegate() {
        runCatching { delegate?.destroy() }
        delegate = null
    }

    companion object {
        private const val TAG = "JarvisRecognitionService"
    }
}
