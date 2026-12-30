# Motores opcionales en Android

El editor manual y Supertonic local siguen disponibles sin claves. En Motores se elige el motor de guion y voz por
defecto. Para crear un guion se selecciona tema, duración, formato y motor; el resultado se revisa en el editor.

- Compatible con OpenAI: dirección HTTPS configurable, clave propia y modelo elegido por el usuario.
- Claude y Gemini: endpoints HTTPS oficiales; se consulta la lista de modelos y se admite entrada manual.
- Gemini Nano: experimental en español, sujeto a disponibilidad del dispositivo y descarga inicial. Usa la biblioteca
  de Google ML Kit, sujeta a sus propios términos de uso.
- ElevenLabs: clave, modelo y voz propios; el proveedor cobra el uso. El plan gratuito no incluye uso comercial.
- Clips: biblioteca Clipoteca.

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

