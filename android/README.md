# Clipoteca Android

Prototipo de render local con Compose, Media3 Transformer y voz Supertonic 3
int8 mediante sherpa-onnx 2.0.4. El modelo se instala al primer uso con
consentimiento (123 MiB, Wi-Fi recomendado, licencia OpenRAIL-M).
Puede continuar en silencio si rechaza descargarlo. Las mediciones indican
el motor usado; el silencio no proporciona métricas de síntesis TTS.

## Compilar

JDK 17, SDK Android platform 36, build tools 37.0.0, curl, sha256sum y python3.
El generador en el teléfono suma código nativo: NDK 27.2.12479018 y CMake 3.22.1 (Gradle los
instala si faltan) y cuatro bibliotecas de Qualcomm que se bajan al compilar, con SHA-256 fijado.
Ver docs/android/generador.md.
El enlace Java de ONNX Runtime también se baja al compilar (tools/fetch_onnx_java.py); ver docs/android/calidad.md.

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

1. Abre Clipoteca. Edita el guion o usa los ejemplos.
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

## A2a: guion libre y formatos

La app acepta 1–80 escenas y 300 s reales; el contrato del pipeline sigue
siendo 3–12 escenas y 60 s. Para una sola escena se usa intro. El cálculo
previo es estimado por palabras, velocidad y ajuste al pulso; la voz real
determina el límite definitivo. El editor guarda el borrador local, incluidas
referencias a medios personales; si Android revoca el permiso hay que elegirlos
otra vez. Se importa/exporta JSON, sin exportar las URI privadas. La búsqueda
usa términos de la escena; el identificador de medio importado no garantiza
una resolución exacta por ID.

Formatos: 9:16 (1080×1920), 16:9 (1920×1080) a 6 Mbps y 1:1
(1080×1080) a 4 Mbps; AAC solicitado a 96 kbps. Las fotos se preparan a
1,42 veces la geometría, sin ampliar el original. Los clips se recortan
para llenar el formato. El audio se escribe a archivos PCM por escena,
se mezcla secuencialmente, se mide y limita por bloques de 5 ms con
liberación de 100 ms. Puede hacer pasadas extra para ajustar sonoridad;
la corrección final se aplica al WAV. La tasa efectiva depende del códec.
Los videos largos concatenan clips distintos por escena cuando hay candidatos,
y prefieren los no usados. Si faltan medios, se informa el error. Se estima
espacio antes de iniciar y tras sintetizar; se liberan fuentes, PCM y WAV
al dejar de usarlos; los preparados se conservan hasta la composición.

Dato real A1c, 0.1.8, Galaxy Z Fold7 (Android 17, 10,8 GiB): 3 escenas,
13,5 s de video en 13,088 s. Carga 0,612 s; voz 2,963 s para 9,9 s de audio;
descarga 4,742 s; preparación 2,236 s; mezcla 0,389 s; AAC 0,302 s;
composición 1,770 s; guardar 0,054 s; temperatura 0→0; MP4 14,285 MiB,
−20,293 LUFS y −1,000 dBTP. Banco, frase 3,114 s: 5/2 0,529 s,
8/2 0,723 s, 5/4 0,881 s y 8/4 0,703 s. A2a usa 2 hilos y calentamiento
antes de medir. No se extrapola esta medición como garantía de rendimiento.

Pendiente en teléfono: guiones de 1 y 80 escenas, 300 s, tres formatos,
voz/sonoridad y pico después de AAC, espacio real, cancelación en cada etapa,
reapertura del borrador, permisos revocados, reutilización de biblioteca,
calor sostenido y actualización con confirmación abandonada.
