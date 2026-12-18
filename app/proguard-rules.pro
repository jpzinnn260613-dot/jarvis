# O release está com isMinifyEnabled=false por padrão.
# Se ativar o minify, confira estas regras (Vosk/JNA usam JNI/reflexão).
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn org.vosk.**
-dontwarn com.sun.jna.**
