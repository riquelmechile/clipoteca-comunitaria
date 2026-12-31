# Calidad de clips y del MP4

Se inspecciona el tramo que se usará, con hasta 12 cuadros en grises de 64 píxeles de ancho.
Negro: 98 % de píxeles por debajo de 0,08 de luminancia y dos muestras consecutivas.
Congelado: diferencia media inferior a 0,003 durante al menos 1,5 s.
La huella perceptual de 64 bits usa promedio de áreas a 32 × 32 y DCT de baja frecuencia;
una distancia de Hamming de hasta 6 indica repetición. Las fotos no se revisan por congelado.

En el camino anterior con `MediaMetadataRetriever`, WebM y Matroska solo entregan cuadros clave: cuadros
iguales no prueban nada, así que ahí no se marca congelado y negro exige que todas las muestras lo sean.
La lectura en una pasada sí permite evaluar cuadros decodificados distintos en esos formatos.

En el camino anterior, cada inspección toma primero el cuadro central (de ahí sale la huella) y pide cuadros durante 1,5 s;
con los que alcance decide. Si ni el primero llega en 2,5 s, o la lectura falla, el medio queda sin revisar.
El decodificador nativo puede tardar en liberar recursos; no se acumulan trabajos pendientes.
Se descartan candidatos automáticos marcados hasta seis veces por escena. Si no hay otro,
se conserva el primer candidato descartado disponible, con aviso. Los medios propios se conservan
siempre; la caché mantiene las huellas existentes. No se comparan tramos de una misma escena.

El MP4 se revisa por pistas, duración (±0,35 s), lado corto (720 px), sonoridad (−14 ±1 LUFS)
y pico (≤−0,9 dBTP), audio no silencioso salvo motor de silencio, medios en todas las escenas,
unicidad por ID y huella, ausencia de negro/congelado automático y tiempos de subtítulos.
La medición de audio es previa a la codificación. Las compuertas son informativas y no bloquean
guardar ni publicar. Un clip sin revisar no cuenta como repetido; el detalle dice cuántos hay.
Los detalles y el JSON incluyen
muestras, descartes, avisos, compuertas y el tiempo de revisión.

No se portaron OCR, transcripción ni detección cuadro a cuadro del MP4.
El muestreo puede omitir defectos breves entre cuadros.

## Lectura en una pasada

Cuando las muestras de imagen y revisión visual abarcan hasta 30 s entre la primera y la última,
se intenta un solo recorrido con MediaExtractor y MediaCodec, sin superficie. Se convierte a un
bitmap pequeño solo el cuadro que cubre un instante solicitado; se reutiliza entre ambas revisiones.
El plazo es de hasta 2,5 s, limitado por el plazo restante de revisión. Se conservan las muestras
que lleguen a tiempo, sin exigir las doce. Si hay un fallo o no llega ningún cuadro, se intenta
el camino anterior con MediaMetadataRetriever, con al menos un segundo de presupuesto cuando el
trabajador nativo lo permite. Una llamada nativa bloqueada puede impedir ese reintento; no se
crean más trabajadores ni se acumula cola. Las fotos y las ventanas de más de 30 s conservan el
camino anterior. En WebM/Matroska la pasada permite evaluar negro y congelado con cuadros
decodificados, no solo con cuadros clave. Los detalles técnicos y el JSON cuentan las pasadas
y los reintentos efectivamente iniciados (`single_pass_clips`, `single_pass_fallbacks`); el primer fallo deja un aviso.

## Revisión visual opcional

Los dos modelos se cargan en segundo plano mientras se inspecciona el primer clip, y esa carga no cuenta contra el
tope de 5 s por clip. Un clip que demora más se deja sin revisar; solo tres demoras seguidas apagan la revisión en
ese render, con aviso. Un clip rechazado por imagen no se vuelve a bajar ni a juzgar con el tramo más corto.
Comprobado fuera del teléfono con el modelo real: entradas `input_ids` y `pixel_values`, salidas de 512, y el
tokenizador de Kotlin da los mismos identificadores que la librería de referencia en 19 textos.

En Motores → Clips se puede descargar CLIP ViT-B/32 (156 MB; requiere 400 MB libres).
Está apagado por defecto; no descarga nada por sí solo. Respeta el ajuste solo con Wi-Fi.
CLIP y ONNX Runtime se ejecutan en CPU local, sin enviar cuadros ni texto a un servidor.

La app lleva una sola `libonnxruntime.so`, la 1.28.2 que viene con sherpa-onnx. El enlace Java de ONNX
Runtime solo existe en Maven como 1.28.0, y su biblioteca JNI pide los símbolos con la etiqueta
`VERS_1.28.0`, mientras la 1.28.2 los exporta como `VERS_1.28.2`: Android se niega a cargar ese par
(`UnsatisfiedLinkError`; así falló la revisión visual en el teléfono hasta la 0.1.63).
`android/tools/fetch_onnx_java.py` baja el AAR con SHA-256 fijado y cambia esa única etiqueta (dos bytes),
y la compilación comprueba que el instalador lleve la biblioteca corregida. Si la revisión visual no
puede arrancar, el aviso ahora incluye el motivo que entrega el sistema.
Se usan hasta 12 cuadros en los primeros 120 s, con un tope de espera de 3 s para la
decodificación compartida con la inspección de imagen. En WebM/Matroska se descartan
cuadros clave iguales. La reducción de tamaño usa el filtro de Android (no bicúbico).
El modelo compara el texto en inglés (hasta dos términos) con diez distractores,
con softmax de similitudes multiplicadas por 100 y media sin el cuartil inferior.
Si la similitud es menor que 0,22 o la probabilidad menor que 0,5, se prueba otro clip;
tras cuatro descartes se conserva el mejor por similitud, con aviso. Los medios propios
y las escenas sin términos en inglés no se revisan. La mejor ventana válida determina
el inicio cuando cabe el tramo. El corte aproximado usa una diferencia de luminancia
media superior a 35 sobre 255; no se portaron el temblor, dos cuadros por segundo ni
catalog_min_sim. La inferencia espera hasta 5 s por clip o el plazo restante de la escena;
un fallo desactiva CLIP durante ese render. El trabajo nativo puede tardar en terminar
aunque se haya agotado el plazo. Se conserva la inspección de imagen ya disponible
aunque se agote el plazo de cuadros opcionales. Los detalles y el JSON muestran los resultados
disponibles; la etapa revision_visual mide la espera de inferencia, no la decodificación.
La compuerta de relación es informativa y no bloquea.

## Clips sin índice de saltos

Algunos archivos no traen índice para saltar a un punto: MP4 fragmentado sin `sidx` antes del
primer fragmento, WebM sin `Cues`. Media3 se niega a recortarlos desde otro punto que no sea el
segundo cero (`IllegalClippingException`, «not seekable to start»). El MP4 fragmentado sin índice se reconoce antes de inspeccionarlo: su tramo automático parte en cero y
la revisión visual evalúa una ventana fija al inicio, con muestras hasta el largo del tramo más 0,5 s.
Para los demás archivos sigue la elección anterior: en clips de más de un minuto parte a un quinto de
la duración y, con la revisión visual encendida, en la ventana que mejor calza con la escena.

Si Media3 todavía rechaza el inicio (por ejemplo, WebM sin Cues o video propio), el clip no se descarta. Se prepara de nuevo con
`ClippingConfiguration.setAllowUnseekableMedia(true)`: Media3 lee el archivo desde el principio y
descarta los cuadros anteriores al inicio. Ese tramo previo se decodifica entero, así que en los
clips encontrados por la app el inicio se acerca a `RenderReuse.UNSEEKABLE_PREROLL_MS` (30 s) si
quedaba más adelante; la inspección de imagen y la revisión visual se hicieron sobre la ventana
original, que puede ser otra. En un video propio se respeta el segundo que pidió el usuario. El
render deja un aviso con la fuente y el identificador del clip.

Los avisos de un clip descartado al preparar y el error final de la escena también nombran la
fuente y el identificador, para poder saber de dónde vino.

### Archivos que no declaran su duración

El mismo MP4 fragmentado sin índice trae la duración en cero en `mvhd` y `mdhd` y no tiene
`mehd`. Media3 parte sin saber cuánto dura y lo averigua al terminar de leerlo: toma el tiempo
del último cuadro más 10 ms (`ProgressiveMediaPeriod`). El teléfono, en cambio, informa la
duración contando el último cuadro entero. Si el tramo pedido llega hasta el final que informa
el teléfono, Media3 descubre a mitad de la preparación que el archivo termina antes y, cuando
la diferencia pasa de 20 ms, aborta (`ExoPlayerAssetLoader`, «Unexpected duration change»). A 30
cuadros por segundo la diferencia es de 23 ms.

Pasa solo cuando el clip es más corto que lo que falta de la escena, porque ahí se usa entero.
Medido en un render de 9 escenas (31-dic-2026): tres clips de 5,0, 6,4 y 7,3 s se perdieron así
y hubo que buscar otros. Los tres archivos, leídos después con ffprobe, terminan justo donde
dijo Media3 (4,966667 + 0,01 = 4,976667 s, y lo mismo en los otros dos).

Por eso a un clip sin índice se le piden como máximo sus últimos
`RenderReuse.UNSTATED_LENGTH_TAIL_MS` (100 ms) menos; lo que falte de la escena lo pone otro
clip, como con cualquier clip corto. Y si aun así Media3 informa ese error en un clip encontrado
por la app, de cualquier formato, el mismo clip se prepara otra vez hasta el final que Media3
midió (`RenderReuse.lengthAfterDurationChange` lo lee del mensaje) en vez de descartarlo.
