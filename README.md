# JARVIS 2.0 — assistente de voz para Android

App Android nativo (Kotlin + Jetpack Compose + Material 3) que substitui o
Google Assistant: segure o botão **Home**, diga a palavra de ativação
offline em segundo plano (Vosk, pt-BR) ou toque na bolha/microfone.
Ele escuta, executa comandos locais do aparelho sem depender de rede,
pergunta à IA (Gemini/Groq com a **sua** chave) no que é conversa e
responde em voz alta, com personalidade configurável.

- `minSdk 26` · `compileSdk/targetSdk 35` (Android 15; roda em Android 14/15/16, incl. Motorola)
- MVVM + Coroutines/Flow, sem Hilt, sem servidor próprio
- AGP 8.5.2, Kotlin 1.9.24, Compose BOM 2024.06.00, Gradle **Wrapper 8.9** (versionado)
- Testes JVM: `./gradlew testDebugUnitTest` · APK: `./gradlew assembleDebug`

## O que há de novo na 2.0

- **10 telas**: Início (orbe de estado escuta/processando/falando, recentes,
  acesso rápido), Conversa, Personalização, Configurações, Inteligência
  Artificial, Voz, Controle do Android, Histórico, Diagnóstico e Sobre.
- **Personalização persistida**: nome do assistente, seu nome, palavra de
  ativação, personalidade/tom, tema claro/escuro/sistema, cor de destaque,
  animações, idioma, salvar histórico (privacidade), velocidade/pitch/
  volume/voz do TTS.
- **Comandos locais determinísticos** (sem IA/rede): "volte uma tela",
  "tela inicial", "recentes", "notificações", "abra o YouTube",
  "lanterna", "volume em 40", "toque em Entrar", "desce a tela",
  "o que tem na tela", "quanto de bateria", "que horas são", "que dia é hoje".
  O resto vai para a IA, que pode responder com JSON de ação.
- **Diagnóstico interno**: microfone, STT, TTS, modelo Vosk, escuta em
  segundo plano, acessibilidade, sobreposição, notificações, bateria,
  internet, chave configurada (oculta) e último teste da API
  (HTTP/tempo/erro) — cada problema com mensagem específica.
- **IA robusta**: timeout e tentativas configuráveis, retry em 429/5xx/rede
  antes da primeira resposta, erros 400/401/403/404/429/5xx traduzidos e
  teste de conexão/modelo na tela de IA.

## Chave de API (grátis, fica só no seu aparelho)

A chave é digitada no app (tela **Inteligência Artificial**), guardada com
`EncryptedSharedPreferences` e **nunca** aparece no código, em logs ou na
interface (a UI mostra apenas "configurada").

- **Gemini (padrão `gemini-2.5-flash`)**: <https://aistudio.google.com> → Get API key
- **Groq (padrão `llama-3.3-70b-versatile`)**: <https://console.groq.com> → API Keys

## Reconhecimento de voz (Whisper)

A transcrição tem 3 motores selecionáveis em **Voz** (a palavra de ativação
continua sendo o Vosk, separada da transcrição):

1. **Whisper offline (Sherpa-ONNX)** — padrão. Inferência local na CPU com o
   AAR oficial do Sherpa-ONNX (Apache-2.0). O modelo é **baixado uma vez no
   aparelho** (Wi-Fi recomendado): Tiny ~103 MB (rápido) ou **Base ~160 MB**
   (melhor pt-BR), arquivos reais de `csukuangfj/sherpa-onnx-whisper-{tiny,base}`
   no HuggingFace (Whisper: MIT). Sem modelo baixado, o Jarvis usa o motor
   do sistema e avisa no diagnóstico.
2. **Whisper na nuvem** — API oficial de transcrições (`whisper-1` padrão).
   Sua chave fica criptografada no aparelho. **O áudio sai do aparelho
   apenas com este motor selecionado.**
3. **Sistema Android** — `SpeechRecognizer` (comportamento original).

A captura dos motores Whisper usa `AudioRecord` 16 kHz/mono/PCM16, com
indicador de microfone ativo, tempo máximo e pausa para encerrar
configuráveis. Transcrição vazia nunca é enviada ao Gemini; erros de
captura, transcrição, rede, chave e modelo são separados e mostrados no
**Diagnóstico**.

Para compilar localmente, baixe antes o AAR do Sherpa para
`app/libs/sherpa-onnx.aar` (o CI faz isso automaticamente).

## Build

```bash
./gradlew testDebugUnitTest assembleDebug   # JDK 17 + Android SDK 35
```

O modelo Vosk pt-BR (`vosk-model-small-pt-0.3`) não vai para o git
(dezenas de MB): baixe de <https://alphacephei.com/vosk/models> e copie o
**conteúdo** para `app/src/main/assets/model/`. O GitHub Actions baixa
automaticamente. O arquivo `uuid` dentro da pasta é gerado pelo build
(exigido pelo `StorageService.unpack` do Vosk). Sem o modelo, o app compila
e funciona — só não acorda por voz em segundo plano.

## Assistente padrão e palavra de ativação

1. Android → Apps → Apps padrão → **Assistente digital** → Jarvis.
2. Segure **Home** para abrir. Em **Voz**, ligue "Ouvir 'Jarvis' em segundo
   plano" (app em primeiro plano no Android 12+; peça microfone/notificações).
3. Em aparelhos Motorola, deixe o Jarvis **sem otimização de bateria**.

## Limitações honestas

- A transcrição usa o `SpeechRecognizer` do sistema: qualidade pt-BR (e
  possível uso de internet) dependem do serviço do aparelho.
- A palavra de ativação é detectada pelo Vosk com casamento aproximado
  (fuzzy): palavras personalizadas fora do vocabulário do modelo pequeno
  podem ser transcritas de forma aproximada.
- Reinício do aparelho: o Android 14+ não deixa serviço de microfone nascer
  sozinho do fundo — religue a escuta uma vez com o app aberto.
- Testes físicos em aparelho não constam desta entrega: há testes
  automatizados de JVM (comandos, wake word, prompt, erros de API,
  captura/análise de áudio, WAV, resolvedor de motor e erros do STT).
  Voz/STT/acessibilidade — incluindo a inferência do Whisper offline —
  precisam de validação no seu celular.

## Estrutura

```
app/src/main/java/br/com/jarvis/
├─ JarvisApp.kt               Application: singletons + canal de notificação
├─ MainActivity.kt            Navegação das 10 telas (single-activity)
├─ SettingsActivity.kt        Entrada do sistema → tela de configurações
├─ data/                      JarvisSettings (+TextTools) · SettingsRepository
│                               (criptografado) · ConversationStore · Diagnostics
├─ ai/AiClient.kt             Gemini/Groq streaming SSE, retry, AiDiagnosticsStore
├─ assistant/                 AssistantEngine · CommandInterpreter (local)
│                               ActionExecutor (JSON→Intents) · JarvisState
├─ voice/                     SpeechManager (STT pt-BR) · TtsManager · WakeWordManager (Vosk)
├─ service/                   WakeWordService · JarvisAccessibilityService ·
│                               OverlayService · voice/ (VoiceInteraction*)
└─ ui/                        ChatScreen · Screens2 (novas telas) · SettingsScreen
                              (geral) · JarvisViewModel · theme (claro/escuro/cor)
```
