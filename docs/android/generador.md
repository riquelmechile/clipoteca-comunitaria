# Generar imagen y video en el teléfono

Clipoteca puede crear una imagen o un clip desde un texto usando el procesador neuronal del
propio teléfono, sin servidor y sin cuenta. Es opcional y solo existe en teléfonos con
Snapdragon 8 Elite (SM8750): los modelos publicados están compilados para ese procesador
y no cargan en otro. En el resto de los teléfonos la app funciona igual y no ofrece la opción.

Medido en un Galaxy Z Fold7 con la app de prueba del motor (31-dic-2026): una imagen en
2,1 s y un clip de 49 cuadros en 21,3 s, con los modelos ya cargados.

## Qué entrega

- Imagen: 1024 × 640, horizontal.
- Video: 1024 × 640 a 24 cuadros por segundo. Cada generación da 49 cuadros, unos dos segundos.
  Para clips más largos se encadenan generaciones: cada una parte del último cuadro de la
  anterior y suma 48 cuadros. Un clip de 6 s son tres generaciones (145 cuadros) y uno de
  7 s, cuatro. Para una escena se pide su duración más 0,03 s, menos de un cuadro: el render
  rechaza un clip más corto que su escena, y el margen anterior de dos décimas hacía una
  generación de más en las escenas de 6 s.
- Foto a video: en vez de crear el primer cuadro desde el texto, anima una imagen dada.

El tamaño es fijo porque los modelos se compilaron así. En un video vertical solo cabe la
franja central de un clip generado.

El texto que entiende el modelo es inglés.

## Descargas

Nada de esto viene en el instalador. La app lo baja cuando la persona lo pide:

| Paquete | Contenido | Tamaño |
|---|---|---|
| Imagen | tablas, vocabularios y cuatro modelos | 3.140.988.522 bytes (2,93 GiB) |
| Video | lo anterior más ocho modelos | 8.596.825.402 bytes (8,01 GiB) |

Primero bajan los archivos chicos (61 MB) y con ellos se prueba que el procesador del
teléfono carga un modelo de verdad; si no carga, la descarga se detiene ahí. Cada archivo se
comprueba con su SHA-256, una descarga cortada continúa donde quedó y todo se guarda en el
almacenamiento privado de la app (`files/generador`).

Los modelos se bajan de <https://huggingface.co/AbrahamPJ/neodragon-npu-s25u>, en una
revisión fija. Son una conversión del modelo Neodragon de Qualcomm AI Research.

## Condiciones de uso de los modelos

Neodragon se publica bajo BSD-3-Clause-Clear y la
[licencia de IA responsable de Qualcomm](https://www.qualcomm.com/site/responsible-ai-license).
Esa licencia lista usos prohibidos. El que toca a cualquier video: no se puede publicar
contenido generado sin decir de forma clara que lo generó una máquina. Por eso la app
muestra las condiciones antes de la descarga y anota en el detalle de cada video qué clips
fueron generados en el teléfono.

## Cómo está hecho

`PhoneGenerator.kt` es la única puerta entre la app y el motor: dice si el teléfono sirve,
qué falta por bajar, descarga, y genera imagen o clip. El motor es el del proyecto
neodragon-demo; su procedencia, licencia y cambios están en
`android/third_party/neodragon-demo/README.md`.

El instalador lleva una biblioteca nativa propia (`libndqnn.so`) y cuatro bibliotecas del
Qualcomm AI Runtime 2.49.0. Estas últimas no están en el repositorio: al compilar,
`android/tools/fetch_qnn.py` las lee del archivo público del SDK de Qualcomm (unos 25 MB
de un zip de 2,4 GB, con peticiones por rango), comprueba sus SHA-256 y las deja en
`app/build/qnn`. Compilar necesita por eso python3, el NDK 27.2.12479018 y CMake 3.22.1;
Gradle instala los dos últimos si faltan.

Las bibliotecas nativas se instalan como archivos sueltos (`useLegacyPackaging`), porque el
procesador neuronal las abre por su ruta. Las que llegan ya compiladas se empaquetan sin
modificar.

Los modelos cargados ocupan memoria del teléfono (hasta unos 3 GB después de generar
imágenes). `PhoneGenerator.release()` la devuelve; hay que llamarlo al terminar una tanda
y antes de renderizar.

## En la app

La pestaña Generar aparece en dispositivos compatibles. Ajustes muestra los paquetes y exige aceptar las condiciones antes de descargarlos. Un servicio en primer plano mantiene el trabajo al cambiar de pestaña o plegar el teléfono, con progreso y cancelación. El texto puede traducirse con el motor de guion configurado y editarse; si no está disponible se conserva el original. La hoja de escena propone términos en inglés o el título traducido y permite usar el resultado como medio propio mediante FileProvider. Se guarda texto y semilla en el borrador y créditos del render; Publicar advierte que debe declararse la generación por IA. Los archivos privados no usados por el borrador se eliminan al abrir la app tras siete días. No se modifica el motor ni se añade una dependencia.

## Luz al encadenar generaciones

El modelo oscurece un poco cada generación: hunde las sombras y deja las luces altas donde
estaban. Como la siguiente parte del último cuadro, el efecto se acumula. Medido en un clip
de tres generaciones hecho en un Galaxy Z Fold7 (31-dic-2026): la luz media bajó de 82 a 70,
46 y 33 (sobre 255) al final de cada parte, y los píxeles casi negros pasaron de 9 % a 59 %.
Las uniones no se notan: el cambio entre un cuadro y el siguiente es el mismo en una unión
que dentro de una parte.

`ToneHold` (en `core`) lo corrige. Toma la luz media del primer cuadro como referencia y a
cada cuadro siguiente le aplica una curva de potencia, `255 · (v / 255) ^ e`, con el
exponente que devuelve esa luz media. Una curva de potencia deshace ese tipo de
oscurecimiento sin volver gris el negro; un desplazamiento o una ganancia no calzan con lo
medido. El exponente sigue a los cuadros de a un quinto por cuadro, para que la luz no
parpadee, y se limita entre 0,5 y 1,6.

Lo que se entrega a la generación siguiente es el cuadro ya corregido, así que cada parte
empieza con la luz de referencia y solo hay que deshacer lo que esa parte oscurece (un
exponente cercano a 0,85 en lo medido), no la suma de todas. El detalle técnico de cada
generación anota el exponente con que termina cada parte (`tone hold`).

Aplicada después sobre el clip medido, que ya traía el oscurecimiento acumulado, la curva
deja la luz media en 80, 78 y 61 en vez de 70, 46 y 33; en la tercera parte topa el límite.
Con la entrega del cuadro corregido ese tope no debería alcanzarse, pero eso falta verlo en
un teléfono.

La corrección no cambia lo que el modelo dibuja: entre una parte y otra la persona o el
encuadre pueden cambiar. Y como mantiene la luz media, también atenúa un cambio de luz que
el modelo haya dibujado a propósito, como un atardecer; en clips de pocos segundos de una
sola toma pesa más no terminar a oscuras.

## Medido dentro de Clipoteca

En un Galaxy Z Fold7, 31-dic-2026, con los modelos ya descargados:

| Clip | Generaciones | Primer cuadro | Cada generación | Total | Estado térmico |
|---|---|---|---|---|---|
| 6 s desde una escena (con el margen antiguo) | 4 | 4,9 s | 23,8 a 29,1 s | 109,7 s | 0 → 2 |
| 6 s desde la pestaña Generar | 3 | 4,7 s | 23,4 a 23,7 s | 73,3 s | 2 → 2 |

El archivo del segundo: 145 cuadros, 6,04 s, 1024 × 640, H.264 a 2,4 Mbit/s. La estimación
que muestra la app usa 26 s por generación.

## Sin comprobar todavía

La corrección de luz con el cuadro corregido como partida, los clips de 8 s y la
temperatura en tandas largas.

La app de prueba llevaba además `libQnnHtpPrepare.so` (79 MB) y
`libQnnHtpNetRunExtensions.so`. Clipoteca no las incluye: la primera prepara modelos en el
teléfono y aquí los modelos ya vienen preparados; la segunda es de una herramienta de línea
de comandos. Si la prueba del procesador fallara pidiendo alguna, se agrega en
`android/tools/fetch_qnn.py`.
