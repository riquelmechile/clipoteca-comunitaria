# Voz en Android

Antes de sintetizar, la app expande el léxico (por ejemplo, km/h → kilometros por hora)
y los números en español ($1.500 → mil quinientos pesos, 14:05 → catorce cero cinco).
Los subtítulos mantienen el original. Las palabras expandidas se agrupan según sus tiempos
reales; si no coinciden, se avisa y se reparte el tiempo. La voz local usa pesos por letras.

El recorte analiza ventanas RMS de 10 ms (umbral 0,008), mantiene 100 ms antes y 80 ms
después, y aplica una entrada de 4 ms. Ajusta también los tiempos de palabras.

La caché de líneas guarda PCM y tiempos recortados bajo una clave SHA-256 versionada
que incluye texto hablado, voz, idioma, velocidad, pasos, motor y modelo. Se escribe
atómicamente y se purgan los archivos menos recientes sobre 200 MiB. Borrar la caché
de clips borra también la voz. Un cambio de música o clip no requiere sintetizar las
líneas que sigan en caché. La medición informa líneas sintetizadas, aciertos y recorte.

La puntuación con reconocimiento de voz y los tiempos reales de la voz local
quedan para una misión posterior.
