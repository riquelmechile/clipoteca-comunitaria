# Calidad de clips y del MP4

Se inspecciona el tramo que se usará, con hasta 12 cuadros en grises de 64 píxeles de ancho.
Negro: 98 % de píxeles por debajo de 0,08 de luminancia y dos muestras consecutivas.
Congelado: diferencia media inferior a 0,003 durante al menos 1,5 s.
La huella perceptual de 64 bits usa promedio de áreas a 32 × 32 y DCT de baja frecuencia;
una distancia de Hamming de hasta 6 indica repetición. Las fotos no se revisan por congelado.

En WebM y Matroska el sistema solo entrega cuadros clave, pida el instante que se pida: cuadros
iguales no prueban nada, así que ahí no se marca congelado y negro exige que todas las muestras lo sean.

Cada inspección toma primero el cuadro central (de ahí sale la huella) y pide cuadros durante 1,5 s;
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

No se portaron OCR, parecido semántico visual, transcripción ni detección cuadro a cuadro del MP4.
El muestreo puede omitir defectos breves entre cuadros.
