# Calidad de clips y del MP4

Se inspecciona el tramo que se usará, con hasta 12 cuadros en grises de 64 píxeles de ancho.
Negro: 98 % de píxeles por debajo de 0,08 de luminancia y dos muestras consecutivas.
Congelado: diferencia media inferior a 0,003 durante al menos 1,5 s.
La huella perceptual de 64 bits usa promedio de áreas a 32 × 32 y DCT de baja frecuencia;
una distancia de Hamming de hasta 6 indica repetición. Las fotos no se revisan por congelado.

Cada inspección espera hasta dos segundos; un fallo de lectura o plazo deja el medio sin revisar.
El decodificador nativo puede tardar en liberar recursos; no se acumulan trabajos pendientes.
Se descartan candidatos automáticos marcados hasta seis veces por escena. Si no hay otro,
se conserva el primer candidato descartado disponible, con aviso. Los medios propios se conservan
siempre; la caché mantiene las huellas existentes. No se comparan tramos de una misma escena.

El MP4 se revisa por pistas, duración (±0,35 s), lado corto (720 px), sonoridad (−14 ±1 LUFS)
y pico (≤−0,9 dBTP), audio no silencioso salvo motor de silencio, medios en todas las escenas,
unicidad por ID y huella, ausencia de negro/congelado automático y tiempos de subtítulos.
La medición de audio es previa a la codificación. Las compuertas son informativas y no bloquean
guardar ni publicar. Una huella ausente no acredita unicidad. Los detalles y el JSON incluyen
muestras, descartes, avisos, compuertas y el tiempo de revisión.

No se portaron OCR, parecido semántico visual, transcripción ni detección cuadro a cuadro del MP4.
El muestreo puede omitir defectos breves entre cuadros.
