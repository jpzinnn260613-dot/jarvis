MODELO VOSK (palavra de ativação offline)
==========================================
Baixe o modelo pequeno em português "vosk-model-small-pt-0.3" em
https://alphacephei.com/vosk/models

Descompacte o conteúdo (final.mdl, Gr.fst, HCLr.fst, mfcc.conf,
ivector/ etc. — este modelo 0.3 não tem pasta conf/) para:

    app/src/main/assets/model/

e recompilhe. O app confere essa pasta (e também
"vosk-model-small-pt-0.3") na inicialização da palavra de ativação.
O arquivo "uuid" dentro da pasta NÃO precisa ser criado à mão: o Gradle
(tarefa generateVoskModelUuid) e o workflow do GitHub Actions geram um a
cada build — o StorageService.unpack do Vosk exige esse arquivo, e era a
ausência dele que impedia o modelo de carregar.

Sem o modelo, o APK compila e o resto do Jarvis funciona — apenas o
"Jarvis" em segundo plano avisa por voz que o modelo está ausente
(veja o README.md). NÃO commite o modelo no Git (dezenas de MB); ele já
está no .gitignore. No GitHub Actions, o workflow baixa o zip oficial,
descompacta e copia o conteúdo para esta pasta antes do build — o APK
das Actions, portanto, já sai com o modelo embutido (sem gradlew).
