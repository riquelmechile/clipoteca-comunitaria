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

Para pruebas aisladas, descarga el artefacto APK del check Android.
Para actualizar conservando datos, utiliza el release `android` firmado
con la clave estable cuando esté disponible.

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

## Actualizaciones dentro de la app (A1c)

La app consulta `latest.json` del release fijo `android` en GitHub:
al abrirla, al volver al primer plano (intervalo mínimo de 15 minutos),
a demanda en Acerca de y cada 12 horas con WorkManager y conexión.
El feed contiene versionCode, versionName, notes (opcional), apkUrl, size
(en bytes) y sha256. Se limita a 64 KiB; la URL debe pertenecer al prefijo
configurado por UPDATES_URL, el APK no puede superar 200 MiB, y se comprueban
tamaño, SHA-256, identidad del paquete y versión antes de entregarlo a Android.
Un 404 significa que no hay publicación. No se descarga automáticamente:
el usuario inicia la descarga y puede cancelarla antes de instalar.
No se instala mientras hay render o medición.

Android solo permite instalar encima de la aplicación si la firma es la misma
y la versión publicada es mayor (el actualizador rechaza versiones iguales
o inferiores). Se conservan los datos privados y el modelo de voz. La primera
vez puede pedir permiso para instalar apps de esta fuente y confirmación;
desde Android 12, las siguientes pueden pasar sin preguntar si Android lo
permite. Los avisos requieren permiso de notificaciones cuando corresponde.

Los APK de los checks de un PR siguen firmados con clave de depuración y
no sirven para actualizar los publicados; los APK del release `android`
sí, cuando estén publicados con firma estable. Firma y publicación se
configuran por separado en CI. Para una futura distribución por Google Play
se necesita una variante sin este actualizador externo.

Gradle toma versionCode de -PversionCode, GITHUB_RUN_NUMBER o 1,
en ese orden; versionName de -PversionName o 0.1.<versionCode>.
-PupdatesUrl reemplaza el prefijo HTTPS del release (terminado en /).
