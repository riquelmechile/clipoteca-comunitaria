# Clipoteca Android

Clipoteca en el teléfono: escribes una idea o un guion y la app arma el video completo, con voz,
clips, música, títulos y subtítulos. No hay servidor ni cuenta: el trabajo corre en el teléfono.
Internet se usa para buscar y bajar clips, para las actualizaciones y para las descargas iniciales
de modelos.

**Estado: vista previa.** Está probada en un solo teléfono (Galaxy Z Fold7, Android 17). Cada
documento de [docs/android/](../docs/android/) dice qué se comprobó en un dispositivo y qué no.

## Instalar

Requisitos: Android 8.0 o superior y procesador arm64.

1. Baja el APK más reciente del release [`android`](https://github.com/riquelmechile/clipoteca-comunitaria/releases/tag/android).
2. Ábrelo y permite instalar aplicaciones desde esa fuente.
3. Las versiones siguientes se instalan desde la misma app: Acerca → «Buscar actualización».

Todos los APK de ese release llevan la misma firma, así que cada versión se instala encima de la
anterior y conserva borradores, ajustes y modelos descargados.

## Qué hace

- **Crear.** Una pregunta («¿De qué quieres tu video?»), duración y formato. «Crear video» escribe
  el guion y arma el video; «Ver el guion antes» abre el editor de escenas.
- **Guion.** A mano, con Gemini Nano dentro del teléfono (donde Android lo ofrece) o con un motor
  de nube y tu propia clave: compatible con OpenAI, Claude o Gemini.
- **Voz.** Supertonic 3 en el teléfono (123 MiB, se descarga al primer uso con tu consentimiento,
  licencia OpenRAIL-M) o ElevenLabs con tu clave.
- **Clips.** La biblioteca de Clipoteca y fuentes externas con y sin clave, buscadas en español,
  inglés, chino y ruso. También fotos y videos tuyos, y «Cambiar clip» en cada escena.
- **Generar.** En teléfonos con Snapdragon 8 Elite, una imagen o un clip desde un texto, creados
  en el mismo teléfono. Es opcional y pide bajar modelos de varios GB.
- **Montaje.** Música compuesta en el teléfono, títulos animados y subtítulos palabra por palabra.
  Formatos 9:16, 16:9 y 1:1; hasta 30 minutos y 400 escenas, según el espacio libre.
- **Publicar.** Entrega el MP4 a la aplicación que elijas, con la descripción copiada.

Las claves son siempre tuyas: se guardan cifradas en el teléfono y no pasan por Clipoteca. Con un
motor de nube, el tema y la narración salen del teléfono hacia ese proveedor.

## Documentos

| Documento | Contenido |
|---|---|
| [diseno.md](../docs/android/diseno.md) | Identidad: color, tipografía, marca y pantallas |
| [motores.md](../docs/android/motores.md) | Motores de guion y voz, claves, Gemini Nano y fuentes de clips |
| [guion-por-pasos.md](../docs/android/guion-por-pasos.md) | Cómo se arma el guion con Gemini Nano |
| [busqueda.md](../docs/android/busqueda.md) | Búsqueda de clips en cuatro idiomas y ancla del tema |
| [calidad.md](../docs/android/calidad.md) | Revisión de clips y del MP4 final |
| [voz.md](../docs/android/voz.md) · [musica.md](../docs/android/musica.md) · [composicion.md](../docs/android/composicion.md) | Voz, música y montaje |
| [generador.md](../docs/android/generador.md) | Imagen y video generados en el teléfono |
| [publicar.md](../docs/android/publicar.md) | Límites, medios propios y publicación |
| [A1_PROTOTIPO.md](../docs/android/A1_PROTOTIPO.md) | Histórico: el primer prototipo medible |

## Compilar

JDK 17, SDK Android platform 36, build tools 37.0.0, curl, sha256sum y python3.
El generador suma código nativo: NDK 27.2.12479018 y CMake 3.22.1 (Gradle los instala si faltan)
y cuatro bibliotecas de Qualcomm que se bajan al compilar, con SHA-256 fijado
(ver [generador.md](../docs/android/generador.md)). El enlace Java de ONNX Runtime también se
baja al compilar (`tools/fetch_onnx_java.py`; ver [calidad.md](../docs/android/calidad.md)).

```sh
cd android
chmod +x gradlew
./gradlew :core:test :app:assembleRelease
```

Gradle 9.9.3 y el AAR oficial de sherpa-onnx 2.0.4 se descargan con SHA-256 fijado. El APK solo
contiene arm64-v8a. Sin las variables de firma, el APK queda firmado con la clave de depuración:
sirve para probar, no para actualizar una instalación hecha desde el release.

Gradle toma `versionCode` de `-PversionCode`, `GITHUB_RUN_NUMBER` o 1, en ese orden, y
`versionName` de `-PversionName` o `0.1.<versionCode>`. `-PupdatesUrl` cambia el prefijo HTTPS
desde donde la app busca actualizaciones (terminado en `/`).

## Actualizaciones dentro de la app

La app consulta `latest.json` del release `android`: al abrirla, al volver al primer plano (cada
15 minutos como mínimo), a pedido en Acerca y cada 12 horas con conexión. El aviso trae
`versionCode`, `versionName`, `notes`, `apkUrl`, `size` y `sha256`. Antes de entregar el APK a
Android se comprueban tamaño, SHA-256, identidad del paquete y que la versión sea mayor. Nada se
descarga solo: la descarga la inicia el usuario y se puede cancelar. No se instala mientras hay un
video en proceso.

En el repositorio, el workflow `Android` compila el APK en cada pull request que toca `android/`.
Publicar es un paso manual aparte: firma el APK de una corrida ya revisada y lo deja en el release
`android` junto con `latest.json`. Una distribución por Google Play necesitaría una variante sin
este actualizador.

## Licencias de terceros

El código es MIT, como el resto del repositorio. Lo que la app incluye o descarga tiene sus
propias licencias, que se muestran en Acerca: Supertonic 3 (OpenRAIL-M), Neodragon y las
bibliotecas de Qualcomm, CLIP ViT-B/32, ONNX Runtime, los diccionarios de pronunciación y la
tipografía Big Shoulders (OFL 1.1). Los orígenes están en [third_party/](third_party/).
