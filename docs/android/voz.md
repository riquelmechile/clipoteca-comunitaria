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

## Subtítulos exactos

Opcionales y apagados por defecto. El alineador forzado recibe el PCM ya recortado y
el texto hablado normalizado; devuelve intervalos por palabra, que se agrupan según
el texto original. No reconoce texto desconocido ni mide pronunciación. Si falla,
se conservan los subtítulos por letras con un aviso por escena. Una línea nueva
puede repetirse una vez a velocidad 0,97 de la original; las líneas en caché se
alinean sin sintetizar de nuevo. ElevenLabs conserva sus propios tiempos.

La descarga por idioma pesa unos 96 MB, ocupa 55 MB y necesita 200 MB libres
para instalar. Respeta el ajuste de solo Wi-Fi y se verifica antes de instalar.
La app actualmente valida guiones en español.

Los subtítulos exactos usan modelos del Montreal Forced Aligner (McAuliffe y
Sonderegger), licencia CC BY 4.0: `spanish_mfa` y `spanish_latin_america_mfa`
3.3.0; `english_mfa` y `english_us_mfa` 3.1.0.
