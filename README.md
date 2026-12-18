# Jarvis — assistente de voz para Android

App Android nativo (Kotlin + Jetpack Compose + Material 3) que substitui o
Google Assistant: segure o botão **Home**, diga **“Jarvis”** (offline, em
segundo plano) ou toque na bolha flutuante. Ele escuta em pt-BR, pensa com
IA na nuvem (Gemini ou Groq, com a **sua** chave gratuita) e responde em voz
alta, também em pt-BR. Quando você pede uma ação, a IA responde em JSON e o
app abre apps, liga, manda WhatsApp, põe alarme/timer, abre YouTube/site,
acende a lanterna e muda o volume.

- `minSdk 26` (Android 8) · `targetSdk/compileSdk 34` (Android 14)
- MVVM + Coroutines/Flow, **sem Hilt**, sem servidor próprio
- Tema escuro estilo HUD do Homem de Ferro, destaque azul-ciano
- Versões travadas e compatíveis: AGP 8.5.2, Kotlin 1.9.24, Compose BOM
  2024.06.00 / Compose Compiler 1.5.14, Gradle 8.9, OkHttp 4.12, Vosk 0.3.47

---

## 1. Pegue sua chave de API grátis (2 minutos)

O Jarvis **não tem servidor**: a chave que você cola nas Configurações fica
só no seu celular (criptografada com `EncryptedSharedPreferences`) e é usada
direto contra a nuvem do provedor, com streaming.

### Gemini (padrão: `gemini-2.5-flash`)
1. Abra <https://aistudio.google.com> e entre com sua conta Google.
2. No menu lateral, **“Get API key”** → **“Create API key”**.
3. Copie a chave e cole no Jarvis: Configurações → provedor **Gemini**.

### Groq (padrão: `llama-3.3-70b-versatile`)
1. Crie a conta em <https://console.groq.com>.
2. **API Keys** → **“Create API Key”**, copie.
3. Cole no Jarvis: Configurações → provedor **Groq**.

Erros são **falados**: sem internet, chave inválida, limite gratuito
atingido e modelo errado viram frases em voz alta (e ficam no histórico).

---

## 2. Modelo da palavra de ativação (Vosk, offline)

Para o “Jarvis” em segundo plano você precisa do modelo pequeno em
português. A escuta usa o modelo aberto a 16 kHz com comparação aproximada
(fuzzy) dos parciais: “jarvis” não existe no vocabulário do modelo pequeno
e o Vosk ignora termos de gramática fora do vocabulário, então gramática
restrita nunca casaria a palavra.

1. Baixe **`vosk-model-small-pt-0.3`** em <https://alphacephei.com/vosk/models>
2. Descompacte o **conteúdo** da pasta (final.mdl, Gr.fst, HCLr.fst,
   mfcc.conf, ivector/…) para dentro de `app/src/main/assets/model/`
3. Recompile/instale.

> Sem esse modelo o APK **compila e funciona normalmente** — só o “Jarvis”
> em segundo plano não acorda, e o app avisa isso por voz. O modelo tem
> dezenas de MB, por isso ele **não vai no Git** (está no `.gitignore`).
> **No GitHub Actions ele é baixado automaticamente** pelo workflow
> (`curl` do zip oficial → descompacta → copia o conteúdo para
> `app/src/main/assets/model/`), então o APK das Actions já sai com o
> modelo embutido — sem você precisar subir o arquivo para o repositório.
>
> **Observação (correção do carregamento):** o `StorageService.unpack` do
> vosk-android exige um arquivo `uuid` dentro da pasta do modelo nos assets
> — o zip oficial não o traz, e sem ele a ativação falhava com “modelo não
> encontrado/carregado” mesmo com a pasta presente. O build gera esse
> `uuid` automaticamente (tarefa `generateVoskModelUuid` no
> `app/build.gradle.kts` e step no workflow); você não precisa criá-lo.

---

## 3. Baixar o APK pronto (GitHub Actions)

1. Faça push deste projeto para um repositório no GitHub (branch `main`).
2. Vá em **Actions → “Build Debug APK”** e espere o job verde.
   O workflow `.github/workflows/build-debug.yml` instala JDK 17, instala o
   Gradle 8.9 com `gradle/actions/setup-gradle@v4` (**sem gradlew nem
   gradle-wrapper.jar**), baixa e descompacta o modelo Vosk pt-BR para
   `app/src/main/assets/model/` e roda `gradle assembleDebug --no-daemon`.
3. Abra o run concluído → seção **Artifacts** → baixe **`jarvis-debug-apk`**.
4. Descompacte o ZIP, transfira o `.apk` para o celular e instale
   (permitindo “instalar de fontes desconhecidas” na primeira vez).

Para compilar no seu PC: abra a pasta no **Android Studio** (Ladybug ou
mais novo, JDK 17) e rode ▶ **Run**, ou use o Gradle 8.9 na linha de
comando: `gradle :app:assembleDebug` (o APK sai em
`app/build/outputs/apk/debug/`).

---

## 4. Definir o Jarvis como assistente padrão

1. No celular: **Configurações → Apps → Apps padrão → Assistente digital**.
2. Escolha **Jarvis**.
3. Teste: segure o **botão Home** (ou o gesto de baixo da tela) — o Jarvis
   deve aparecer e começar a escutar. Funciona também com a tela bloqueada
   (`supportsLaunchVoiceAssistFromKeyguard`).
4. Alternative path: Configurações do Jarvis → **“Definir como assistente
   padrão”** abre a mesma tela do sistema.

Depois, ligue **“Ouvir ‘Jarvis’ em segundo plano”** nas Configurações do
app (peça as permissões: microfone, notificações, contatos, ligações).
A notificação fixa é obrigatória no Android; o Android 12+ só deixa o
serviço de microfone nascer com o app em primeiro plano, então ligue-o com
o Jarvis aberto — depois ele continua com a tela bloqueada. Em alguns
aparelhos, desative **otimização de bateria** para o Jarvis (botão na
própria tela de Configurações).

---

## 5. Como conversar (exemplos)

- “Jarvis, que horas são em Tóquio?” → responde em voz alta (2 frases).
- “Abre o WhatsApp” / “Abre o YouTube e procura lo-fi” → ação em JSON.
- “Liga para a Maria” → **pede confirmação por voz** antes de ligar.
- “Manda um WhatsApp para o Carlos dizendo que já chego” → confirma antes.
- “Alarme às 7h30”, “Timer de 10 minutos”, “Lanterna”, “Volume em 40”.
- **Interromper**: toque na bolha/botão vermelho — ou diga “para” na
  escuta contínua. (Enquanto o Jarvis está falando, o microfone não escuta,
  para não ouvir a própria voz; por isso o toque na bolha é o atalho.)
- **Conversa contínua**: depois de responder, ele escuta de novo por alguns
  segundos — não precisa dizer “Jarvis” de novo (até 3 rodadas).

Ações sensíveis (ligar, enviar mensagem) sempre pedem **“Posso …?”** e só
seguem com “sim”. O WhatsApp abre já com a mensagem pronta (a API oficial
não permite enviar sem uso do WhatsApp Business API).

## 6. O JSON de ações

O prompt de sistema (editável em Configurações) manda a IA responder, para
pedidos de ação, **somente** com:

```json
{"acao": "ligar", "parametros": {"contato": "Maria"}}
```

Ações aceitas (`parametros` entre parênteses):
`abrir_app` (app) · `ligar` (contato|numero) · `whatsapp`
(contato|numero, mensagem) · `alarme` (hora "07:30", rotulo) · `timer`
(minutos) · `youtube` (busca) · `abrir_site` (url) · `lanterna`
(estado: ligar|desligar) · `volume` (nivel 0–100).

---

## Limitações honestas

- O reconhecimento de voz usa o `SpeechRecognizer` do Android: a qualidade
  pt-BR depende do serviço de reconhecimento do aparelho (em geral o do
  Google) e pode precisar de internet.
- A escuta “Jarvis” usa gramática restrita do Vosk só com a palavra de
  ativação (+ variantes aproximadas). Se o seu modelo não reconhecer bem,
  fale mais perto do microfone e teste ambientes silenciosos; dá para
  ajustar as variantes em `voice/WakeWordManager.kt`.
- Começar a escuta de microfone em segundo plano após reiniciar o celular
  é bloqueado pelo Android 14 para este tipo de serviço — ligue uma vez
  nas Configurações com o app aberto após cada reinício.
- Bolha flutuante exige a permissão especial “sobrepor outros apps”.

## Estrutura do projeto

```
app/src/main/java/br/com/jarvis/
├─ JarvisApp.kt                 Application: singletons + canal de notificação
├─ MainActivity.kt              Chat (tela principal / lock screen)
├─ SettingsActivity.kt          Configurações aberta pelo sistema
├─ ui/                          Compose (tema HUD, ChatScreen, SettingsScreen,
│                               JarvisViewModel MVVM sem Hilt, permissões)
├─ data/                        SettingsRepository (chaves criptografadas) e
│                               ConversationStore (histórico; IA usa as últimas 10)
├─ ai/AiClient.kt               Gemini/Groq com OkHttp + streaming SSE
├─ voice/                       TtsManager · SpeechManager (pt-BR) ·
│                               WakeWordManager (Vosk + gramática restrita)
├─ assistant/                   AssistantEngine (conversa contínua, fala por
│                               frases, interrompe) · ActionExecutor (JSON →
│                               Intents) · JarvisState (StateFlows da UI/bolha)
└─ service/                     WakeWordService (Foreground Service, tipo
                                microphone) · OverlayService (bolha) ·
                                voice/ (VoiceInteractionService +
                                VoiceInteractionSessionService + Session)
res/xml/voice_interaction_service.xml   sessionService + settingsActivity
                                        + supportsAssist/supportsLaunchVoiceAssistFromKeyguard
```

## Solução de problemas

| Sintoma | O que fazer |
|---|---|
| “Chave de API inválida” falado | Recopie a chave nas Configurações (sem espaços). |
| “Limite da API atingido” | Aguarde alguns minutos/min no plano gratuito ou troque de provedor/modelo. |
| “Modelo Vosk não encontrado” | Veja o passo 2 (pasta `assets/model`) e reinstale. |
| Segurar Home abre o Google | Refazer o passo 4 (assistente padrão = Jarvis). |
| “Jarvis” não acorda de longe | Microfone perto, ambiente silencioso, permissões OK e bateria sem otimização. |
| Bolha não aparece | Configurações → botão liga → conceda “sobrepor outros apps”. |
