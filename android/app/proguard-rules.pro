# La API JNI busca clases y miembros por nombre.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Preservar ML Kit GenAI y sus componentes internos en el APK minificado.
-keep class com.google.mlkit.genai.** { *; }
-keep class com.google.android.gms.internal.mlkit_genai_prompt.** { *; }
-keep class com.google.android.gms.internal.mlkit_genai_common.** { *; }
