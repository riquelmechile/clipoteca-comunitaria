# Motor de generación en el teléfono

La generación de imagen y video dentro de la app usa el motor del proyecto
[neodragon-demo](https://github.com/AbrahamPaulJ/neodragon-demo) de Abraham Paul J.,
tomado en el commit `954dc3d1113687a2262edaf4bdf93a1fac88a4f2` bajo la licencia
BSD-3-Clause-Clear que está en esta carpeta (`LICENSE`). Ese proyecto lleva al
procesador neuronal del teléfono el modelo Neodragon de Qualcomm AI Research
([arXiv:2511.06055](https://arxiv.org/abs/2511.06055)).

## Qué se tomó

De `work/android/app/src/main/` del proyecto original:

- `cpp/ndqnn.cpp` → `android/app/src/main/cpp/ndqnn.cpp`, sin cambios.
- De `java/com/neodragon/demo/`, a `android/app/src/main/kotlin/com/neodragon/demo/`:
  `AppAssets.kt`, `ClipTokenizer.kt`, `FirstFrame.kt`, `LatentOps.kt`, `NativeQnn.kt`,
  `QnnRunner.kt`, `Scheduler.kt`, `T5Tokenizer.kt`, `Video.kt`, `VideoStructure.kt`
  y `VideoWriter.kt`.

El paquete `com.neodragon.demo` se conserva porque el puente nativo lo lleva en los
nombres de sus funciones.

No se tomaron la pantalla, el servicio de descarga ni la comprobación de teléfono del
proyecto original: esa parte la hace Clipoteca en `PhoneGenerator.kt`.

## Qué se cambió

- Las tablas y vocabularios se leen de una carpeta de la app (`NdFiles.open`) en vez de
  venir dentro del instalador; se descargan junto con los modelos.
- `QnnRunner.kt`: los modelos viven en el almacenamiento privado de la app y la revisión
  del procesador sale de `NdFiles.HTP_ARCH`.
- `VideoWriter.kt`: recibe los cuadros de a uno y escribe a un archivo, para poder
  encadenar varias generaciones en un mismo clip; antes recibía la lista completa y
  publicaba en la galería.
- `NdFiles.kt` es nuevo.

## Modelos

Los modelos no están en este repositorio ni en el instalador. La app los descarga, a
pedido de la persona, desde la publicación del autor del proyecto original
(<https://huggingface.co/AbrahamPJ/neodragon-npu-s25u>, revisión
`fde55241e028a8a4bd7b9aec312838488b73aa55`) y comprueba cada archivo con su SHA-256.
Están compilados para un solo procesador: Snapdragon 8 Elite (SM8750, Hexagon v79).

Son una conversión de
[Qualcomm-AI-Research/Neodragon](https://huggingface.co/Qualcomm-AI-Research/Neodragon),
que se publica bajo BSD-3-Clause-Clear y la
[licencia de IA responsable de Qualcomm](https://www.qualcomm.com/site/responsible-ai-license).
Esa licencia prohíbe, entre otros usos, publicar contenido generado sin decir que lo
generó una máquina; la app lo recuerda antes de la descarga y deja anotado en cada
video qué clips fueron generados.

## Bibliotecas de Qualcomm

Para hablar con el procesador neuronal se usan las cabeceras y cuatro bibliotecas del
Qualcomm AI Runtime 2.49.0.260730 (`libQnnHtp.so`, `libQnnHtpV79Stub.so`,
`libQnnSystem.so` y `libQnnHtpV79Skel.so`). No están en este repositorio:
`android/tools/fetch_qnn.py` las lee al compilar desde el archivo público del SDK,
las comprueba contra sumas fijas y las deja en la carpeta de compilación. Su licencia
permite distribuirlas solo en código objeto y dentro de una aplicación, que es como
quedan en el instalador de Clipoteca.
