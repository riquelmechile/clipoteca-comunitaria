# A1: prototipo Android medible

## Alcance

Solo android/ y docs/android/. Sin cambios al pipeline, Worker o MCP, sin secretos
ni contribución de medios. Kotlin 2.5.0, AGP 9.6.0, API 26/36, Media3 1.11.2.
Guion serializable con carga de ejemplos en pruebas, timeline cuantizado a beats
(0,3 s de entrada, 0,6/1,2 s de relleno, mínimos y máximo 60 s), palabras
proporcionales. Movimiento de foto con 42 % de zoom y desplazamiento horizontal.
PCM mono K-weighting y gating BS.1770; true peak estimado por interpolación 4x,
normalización con reducción de ganancia si el techo impediría alcanzar -14 LUFS.

App: tres escenas, picker de sistema, biblioteca HTTPS sin importación, cache
acotada, límites de foto y conversión a PNG de píxeles sin EXIF, recorte Media3,
composición de video y audio, CanvasOverlay de título y subtítulo, servicio en
primer plano, reproductor y recibo JSON sin contenido privado. El proceso prepara
MP4 intermedios para separar preparación de composición. El audio se codifica
a AAC antes del montaje final; se solicita transmux para evitar recodificarlo.

## Bloqueo de voz

La documentación upstream de sherpa-onnx 2.0.4 describe construir el AAR a partir de
fuentes y bibliotecas nativas Android. Se encontró ejemplo Kotlin Supertonic pero
no se pudo obtener/verificar un AAR 2.0.4 oficial con SHA-256, alineación ELF 16 KiB
y ausencia de eSpeak desde el host. No se afirma que el AAR no exista. Conforme a
la regla de la misión, se deja SilenceVoice detrás de MotorVoz, identificado en
la interfaz y en la medición. No se usa sherpa 1.x ni se descarga el modelo.

Asset previsto: sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2, release
models-v1, 128774318 bytes, SHA-256
82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427.
Quedan pendientes descarga/extracción segura, caché de voz real, F1 1.2, 8 pasos y
benchmark de 5/8 pasos con 2/4 hilos. Supertonic 3 tiene licencia OpenRAIL-M
con restricciones de uso; no se incluye el modelo ni se sustituye el texto
de licencia por una atribución MIT. Fuente: https://github.com/supertone-inc/supertonic/blob/main/LICENSE
La copia íntegra exacta de la licencia del asset y su revisión quedan pendientes
antes de habilitar voz.

## Verificación pendiente / límites

- Host sin Gradle, Android SDK, acceso directo de red desde terminal ni Fold7:
  :core:test, :app:assembleRelease, R8, checkNoEspeak, instalación, reproducción,
  permisos finales del manifiesto, APK y alineación 16 KB no verificados.
- El wrapper JAR no se puede escribir mediante el grant de Panter (solo texto);
  bootstrap lo obtiene con hash fijado. Debe comprobarse en CI.
- No se han fijado hashes transitivos de dependencias Maven; versiones fijadas,
  faltan metadatos de verificación de dependencias.
- CanvasOverlay, recorte, orientación de fotos (incluidas EXIF reflejadas), HDR,
  tiempos exactos de composición, fps final, AAC y calidad de salida deben medirse
  en dispositivo; setFrameRate(30) limita fps de clips y no duplica frames de fuentes
  inferiores a 30. Contain utiliza fondo de paleta, no el fondo desenfocado del pipeline.
  No se ha validado el rechazo de todas las imágenes animadas.
- La cancelación solicita cancel() a Media3 y cancela corrutinas; el límite físico
  de 1 segundo no está demostrado (I/O, código nativo y cómputo pueden bloquear).
  Recuperación tras muerte de proceso no implementada.
- True peak aproximado; falta contraste con vectores oficiales BS.1770 y medición
  posterior a AAC. Silencio tiene LUFS y dBTP no definidos y se registra null.
- Búsqueda Worker real, disponibilidad de clips suficientes, cache, MediaStore
  y compartir medición sin rutas deben validarse. API 26-28 usa almacenamiento
  privado por política de permisos.
- Verificación de licencia/transitivas, prueba 16 KiB y benchmark TTS bloqueados.
- El workflow CI se entrega en descripción de PR para que el coordinador lo agregue.

## Smoke local ejecutado

Con kotlinc-jvm 1.9.0 y JDK 21 se compilaron Loudness.kt y Timeline.kt con
stubs mínimos de Pcm/Scene/Script/Music (sin serialización). Los blobs de ambos
archivos compilados se compararon por git hash-object con GitHub y coinciden:
67376795ccf6dfe21604826ca397540a02a625a5 y e65b1ece07a8bcde96f9a76d2da1da7069014f19.
Pasaron los casos de timeline, motion y seno de 1 kHz: -23.003613 LUFS de entrada,
-14.000000 LUFS de salida, -10.996386 dBTP estimado, y silencio sin LUFS.
Esto no reemplaza la suite Gradle, la carga real de ejemplos ni el APK.
