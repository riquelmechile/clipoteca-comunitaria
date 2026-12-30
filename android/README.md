# Clipoteca Android A1b

Prototipo de render local con Compose, Media3 Transformer y voz Supertonic 3
int8 mediante sherpa-onnx 2.0.4. El modelo se instala al primer uso con
consentimiento (123 MiB, Wi-Fi recomendado, licencia OpenRAIL-M).
Puede continuar en silencio si rechaza descargarlo. Las mediciones indican
el motor usado; el silencio no proporciona métricas de síntesis TTS.

## Compilar

JDK 17, SDK Android platform 36, build tools 37.0.0, curl y sha256sum.

```sh
cd android
chmod +x gradlew
./gradlew :core:test :app:assembleRelease
```

Gradle 9.9.3 y el AAR oficial sherpa-onnx se descargan con SHA-256 fijado.
El AAR pesa 58.117.176 bytes y su digest es
1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc.
El APK solo contiene arm64-v8a; R8 conserva clases JNI y se excluyen
las API C/C++ no usadas. checkNoEspeak comprueba huellas reales de eSpeak,
no menciones de fonemizadores externos en mensajes de aviso.

## Instalar y medir

En GitHub Actions, abre la corrida Android del PR, descarga el artefacto
APK y extrae el archivo .apk. Cada compilación del CI firma con una clave
de depuración nueva: para instalar una versión más nueva, desinstala la
anterior (se borrarán sus datos privados, incluido el modelo).

```sh
adb uninstall io.github.riquelmechile.clipoteca
adb install app-release.apk
```

1. Abre Clipoteca. Edita las tres escenas o usa los ejemplos.
2. Selecciona biblioteca, video o foto. La biblioteca busca por términos y
   valida duración, tamaño y SHA-256; no importa clips.
3. Renderiza y acepta la licencia del modelo si corresponde. Puedes cancelar.
4. Reproduce el MP4 y comparte timings.json. En Android 10+ se guarda en
   Movies/Clipoteca; en Android 8/9 queda en almacenamiento privado.
5. Usa Medir voz para 5/8 pasos y 2/4 hilos, con segundos, RTF y estado térmico.
6. En el Fold7, repite en frío/caliente y plegado/desplegado.

Tamaño del APK A1b: pendiente de CI. Instalación, alineación 16 KiB final,
voz real, velocidad, temperatura, cancelación y salida audiovisual en
teléfono aún no verificadas. Ver docs/android/A1_PROTOTIPO.md.
