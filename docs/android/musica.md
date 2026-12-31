# Música y mezcla en Android

El guion conserva el estilo y el tempo originales. En «Más» se puede activar o desactivar
la música (activa por defecto) y elegir volumen Suave (0,35), Normal (0,55) o Fuerte (0,8).
Los borradores anteriores reciben los valores predeterminados.

La base se genera localmente en mono a 48 kHz, sin descargar sonidos ni usar FFmpeg.
Los estilos Animada, Tranquila y Épica tienen las notas, acordes, bajos y ganancias del
compositor de estudio. Se repiten frases de 16 pulsos; la introducción no tiene bombo,
bajo ni melodía, y el cierre apaga la melodía y añade el acorde final. Un soplido y un
platillo marcan los cortes reales. Se reutilizan capas periódicas y se entregan bloques
de muestras; no se reserva un arreglo del video completo.

Los instrumentos son aproximaciones por osciladores, filtros sencillos y ruido
determinista. Se omiten la reverberación y el filtro modulado original; las transiciones
de entrada/salida usan rampas cortas y el ruido de cada acento se reutiliza.
La voz gobierna un compresor RMS de la música (umbral 0,05, razón 3,5, ataque 22 ms,
relajación 420 ms, codo de 8 dB). En silencio no atenúa la base. La suma se normaliza
a −14 LUFS, techo −1,5 dBTP (sin música se conserva −1 dBTP). La medición del PCM
antes de AAC avisa si no cumple ±1 LU o supera el techo en más de 0,1 dB; no impide
guardar el video. No se aplica la cadena de efectos de voz del estudio.

Los tiempos de «música» incluyen síntesis y generación de bloques y forman parte
del tiempo de mezcla. Cambiar estilo, tempo, volumen o activación invalida la caché de
audio; reemplazar un clip con el mismo guion y configuración la conserva.
