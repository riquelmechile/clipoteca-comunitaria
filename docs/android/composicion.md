# Composición Android

El velo negro vertical tiene opacidades 58 %, 12 %, 0 %, 10 % y 55 % en las posiciones 0, 34, 50, 66 y 100 %. Los títulos animados entran palabra por palabra desde 0,05 s, separados por medio pulso, con escala, desplazamiento y opacidad durante 0,35 s. La línea secundaria entra en el menor de dos pulsos y el 30 % de la escena; el bloque sale 0,22 s antes del corte excepto en la última escena. El modo fijo mantiene el texto visible sin animación.

Cada escena empieza con escala 1,06 que llega a 1 en 0,45 s; las fotos conservan su movimiento. Los subtítulos se agrupan por ancho, puntuación y hasta cuatro palabras; la píldora entra en 0,12 s y la palabra activa se resalta en amarillo. El reloj del overlay conserva el desplazamiento de cada tramo.

Se usa sans-serif-black del sistema en lugar de Nunito 900 para evitar fuentes adicionales. Las medidas reales de Paint ajustan el texto, por lo que los saltos y las sombras pueden diferir del navegador. No se porta el destello blanco entre cortes. No se agregan dependencias.

## Tiempo de cada escena en el montaje final

El video final es una secuencia con un tramo por escena (o varios, si la escena encadena clips), y cada
tramo lleva su propio dibujo de título y subtítulos. Media3 entrega a los efectos de cada tramo el tiempo
del video completo, no el del tramo: a los cuadros de cada elemento les suma la duración de los anteriores
(`VideoEncoderGraphInput.onMediaItemChanged` y `ExternalTextureManager` en Media3 1.11.2). Por eso el
dibujo resta el inicio de la escena (`cut.start`) y así queda además atado a la línea de tiempo del audio.

Hasta la 0.1.65 el dibujo contaba desde cero en cada tramo: solo la primera escena mostraba título y
subtítulos; las demás quedaban sin ninguno de los dos (la última conservaba el título, sin animación).
