# A1: prototipo Android medible

## Alcance

Solo android/ y docs/android/. Sin cambios al pipeline, Worker o MCP, sin secretos
ni contribución de medios. Kotlin 2.5.0, AGP 9.5.3, API 26/36, Media3 1.11.2.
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

## Voz local A1b

AAR oficial sherpa-onnx 2.0.4, 58.117.176 bytes, SHA-256
1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc.
Según inspección del coordinador, trae classes.jar, reglas ProGuard vacías,
cuatro ABI y segmentos LOAD alineados a 0x4000 en las bibliotecas arm64.
Se descarga durante Gradle; se conservan clases JNI con R8, se excluyen
las API C/C++ no usadas y se comprueba que solo se empaqueta arm64-v8a.
Las menciones de espeak-ng y piper_phonemize son avisos upstream; el control
usa espeak-ng-data, phontab, phonindex, phondata, espeak_ng_ y libespeak.
El coordinador comprobó cero coincidencias en 2.0.4 y huellas en 1.13.8.

Modelo: sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2, release
models-v1, 128774318 bytes, SHA-256
82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427.
Descarga con consentimiento, tamaño y digest fijados, extracción acotada,
sin enlaces ni rutas fuera del destino y publicación por renombrado.
El modelo se conserva en almacenamiento privado. Licencia OpenRAIL-M
con restricciones: https://github.com/supertone-inc/supertonic/blob/main/LICENSE.
No se incluye en el APK. Se reutiliza un motor por render y se libera al
terminar; F1, español, 1.2, ocho pasos y cuatro hilos. Banco de voz con
5/8 pasos y 2/4 hilos, tiempos reales y RTF. El motor silencio se identifica
explícitamente si el usuario rechaza la descarga.

Biblioteca: consultas secuenciales, sin filtro 9:16, selección por duración
y resolución, preferencia por clips distintos y validación SHA-256/tamaño.
Se resuelve tras sintetizar. Fotos preparadas hasta 1536 × 2728 sin ampliar
el original, con transformación antes de la presentación final.

## Instalación

Para pruebas aisladas se puede descargar el artefacto APK del check Android.
A1b compiló en la corrida 52788230024 y su APK midió 32.207.831 bytes
según el coordinador. La actualización sin desinstalar requiere el release
android con firma estable.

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

## Verificación pendiente / límites

- A1 compiló en CI (corrida 52784124330): core:test, compileReleaseKotlin,
  minifyReleaseWithR8, assembleRelease y checkNoEspeak, según el coordinador.
  A1b requiere su propia corrida; no se presume que pase.
- Host sin SDK Android ni Fold7: instalación, ejecución JNI, reproducción,
  permisos finales, tamaño APK y alineación 16 KiB del APK aún no verificados.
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
- Revisión de licencia exacta del asset y transitivas, prueba 16 KiB, descarga y benchmark TTS pendientes de validación en el teléfono.

## Smoke local ejecutado

Con kotlinc-jvm 1.9.0 y JDK 21 se compilaron Loudness.kt y Timeline.kt con
stubs mínimos de Pcm/Scene/Script/Music (sin serialización). Los blobs de ambos
archivos compilados se compararon por git hash-object con GitHub y coinciden:
67376795ccf6dfe21604826ca397540a02a625a5 y e65b1ece07a8bcde96f9a76d2da1da7069014f19.
Pasaron los casos de timeline, motion y seno de 1 kHz: -23.003613 LUFS de entrada,
-14.000000 LUFS de salida, -10.996386 dBTP estimado, y silencio sin LUFS.
Esto no reemplaza la suite Gradle, la carga real de ejemplos ni el APK.
