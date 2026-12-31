# Música

La opción Compuesta genera una partitura local, sin samples ni dependencias.
Es un fondo parejo de principio a fin: los compases corren seguidos y no reaccionan
a los cortes (que igual caen en un pulso), no hay efectos al cambiar de escena y
suenan las mismas capas todo el video. Dos progresiones se alternan cada ocho
compases, cada acorde va en la inversión más cercana al anterior y el colchón se
funde de un compás al siguiente. La voz manda: el motivo solo suena en un compás
donde nadie habla. El cierre es dominante, tónica de al menos 1,6 s y un fundido
de un segundo. La síntesis mono a 48 kHz se realiza por bloques con tablas de onda
y reverberación.

Estilos: Tranquila (lofi), Ambiental (sin batería), Animada (upbeat) y Épica.
El tempo del video no cambia; se adapta el patrón rítmico. La semilla depende del
título, la narración y el contador de «Otra música». Este botón vuelve a generar
el audio y reutiliza los clips preparados cuando siguen siendo compatibles.

Simple conserva la base periódica original de 16 pulsos, con el nivel de acordes
corregido y sin soplido ni platillo en los cortes. Ambiental en modo Simple equivale
a Tranquila.

En ambos modos la voz se lleva a −16 dBFS RMS antes de mezclar y la música baja
mientras se habla. Vuelve despacio (1,2 s), de modo que casi no sube en la pausa
entre una escena y la siguiente. El control de volumen y la normalización final se
mantienen.

La idea de componer con forma y motivo, en vez de repetir una frase, nació de ver gentle-stream, de Alan Buscaglia (Gentleman Programming). El código de esta app es propio y no usa el suyo.

