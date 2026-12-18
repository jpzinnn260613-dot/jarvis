import java.util.UUID

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "br.com.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.com.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "2.0.0"
        // Sherpa-ONNX (Whisper offline): so ABIs de celular; reduz o APK.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        // 1.5.14 é a versão do Compose Compiler compatível com o Kotlin 1.9.24.
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")

    // Compose (BOM fixa as versões para não misturar bibliotecas incompatíveis)
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // HTTP com streaming (SSE) para Gemini / Groq
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Chaves de API criptografadas em repouso
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Palavra de ativação offline (Vosk + JNA)
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")

    // Whisper offline via Sherpa-ONNX (AAR oficial v2.0.4, baixado no CI
    // para app/libs/ — ver .github/workflows e README). Apache-2.0.
    implementation(files("libs/sherpa-onnx.aar"))

    // Testes JVM (lógica pura: comandos locais, wake word, prompt, erros de API)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// O StorageService.unpack do vosk-android EXIGE um arquivo "uuid" dentro da
// pasta do modelo em assets (ele compara esse uuid com o da cópia em
// armazenamento externo para decidir se precisa copiar de novo). O zip
// oficial do vosk-model-small-pt-0.3 NÃO traz esse arquivo — sem ele, o
// unpack lança FileNotFoundException e a palavra de ativação nunca carrega.
// Esta tarefa gera o uuid a cada build, apenas se a pasta do modelo existir
// (sem modelo local o build continua funcionando, com o aviso por voz).
val generateVoskModelUuid by tasks.registering {
    description = "Gera assets/model/uuid exigido pelo StorageService do Vosk"
    doLast {
        val modelDir = layout.projectDirectory.dir("src/main/assets/model").asFile
        if (modelDir.isDirectory) {
            val uuidFile = modelDir.resolve("uuid")
            uuidFile.writeText(UUID.randomUUID().toString())
            logger.lifecycle("Jarvis: uuid do modelo Vosk gerado em ${uuidFile.path}")
        }
    }
}
tasks.named("preBuild") {
    dependsOn(generateVoskModelUuid)
}
tasks.matching { it.name == "mergeDebugAssets" || it.name == "mergeReleaseAssets" }
    .configureEach {
        dependsOn(generateVoskModelUuid)
    }
