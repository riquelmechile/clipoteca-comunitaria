# Motores opcionales en Android

El editor manual y Supertonic local siguen disponibles sin claves. En Motores se elige el motor de guion y voz por
defecto. Para crear un guion se selecciona tema, duración, formato y motor; el resultado se revisa en el editor.

- Compatible con OpenAI: dirección HTTPS configurable, clave propia y modelo elegido por el usuario.
- Claude y Gemini: endpoints HTTPS oficiales; se consulta la lista de modelos y se admite entrada manual.
- Gemini Nano: experimental en español, sujeto a disponibilidad del dispositivo y descarga inicial. Usa la biblioteca
  de Google ML Kit, sujeta a sus propios términos de uso.
- ElevenLabs: clave, modelo y voz propios; el proveedor cobra el uso. El plan gratuito no incluye uso comercial.
- Clips: biblioteca Clipoteca (sin clave), Pexels y Pixabay (claves propias).

Las claves se almacenan en preferencias privadas cifradas con AES-256-GCM y una llave no exportable del Android Keystore.
Cambiar el endpoint compatible con OpenAI elimina la credencial anterior. No se siguen redirecciones HTTP.
El tema y la narración salen del dispositivo hacia el proveedor elegido cuando se usa un motor de nube.
Con Nano y guion manual no se envían al proveedor de guion; con Supertonic la voz se sintetiza localmente.
La biblioteca, actualizaciones y descargas iniciales siguen usando internet según su función.
Las claves no forman parte del guion, del borrador ni de los recibos compartidos.

Las pruebas unitarias cubren análisis de escenas y tiempos por palabra. No se realizaron llamadas reales a proveedores
en CI ni se verificó Gemini Nano en un teléfono, ni se validaron cargos, latencia, disponibilidad o exportación de video
con ElevenLabs. La aceptación depende de pruebas en dispositivo con las claves del usuario.
La exportación/importación de configuración sin claves no se incluye.

## Bancos de clips

En Motores se configura Solo biblioteca (predeterminado), Biblioteca y después bancos o Solo bancos.
Cada banco guarda su clave cifrada separadamente. Solo los términos de búsqueda y la clave correspondiente
viajan al banco elegido; Pixabay exige la clave como parámetro HTTPS, Pexels en la cabecera Authorization.
No se registra la dirección de la petición. No se sigue redirecciones de API; las descargas de medios
pueden redirigir exclusivamente a HTTPS, sin enviar credenciales del banco.

- Pexels: límite estándar 200 peticiones/hora y 20.000/mes. En Resultado se muestra el enlace
  Videos de Pexels y créditos de autor/página. La API de búsqueda de videos no documenta un
  parámetro safesearch separado; se usa la moderación del catálogo, no se garantiza filtrado perfecto.
- Pixabay: límite estándar 100 peticiones/minuto. Se solicita safesearch=true y se indica fuente,
  autor y página. Las búsquedas se guardan 24 horas en disco por banco, término y orientación.
- Ambos: se prefiere la orientación del video y Full HD; alternativa horizontal recortada.
  La descarga está limitada a 120 MiB por clip. Se intenta usar material distinto y se reutiliza
  si se agotan los resultados; los créditos únicos se pueden copiar y van en el recibo JSON.
- Biblioteca: conserva el id y el proveedor de origen si viene en source.provider.

No se ejecutaron llamadas reales a Pexels o Pixabay en CI ni se verificaron cuotas, resultados,
licencias particulares, descarga de medios, render largo o notificación de actualización en un Fold7.
La prueba de Nano con instrucciones de sistema y contexto también depende del dispositivo.


