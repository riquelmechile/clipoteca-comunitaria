# Motores opcionales en Android

El editor manual y Supertonic local siguen disponibles sin claves. En la pestaña Ajustes se elige el motor de guion y voz por
defecto. Para crear un guion se selecciona tema, duración, formato y motor; el resultado se revisa en el editor.

- Compatible con OpenAI: dirección HTTPS configurable, clave propia y modelo elegido por el usuario.
- Claude y Gemini: endpoints HTTPS oficiales; se consulta la lista de modelos y se admite entrada manual.
- Gemini Nano: experimental en español, sujeto a disponibilidad del dispositivo y descarga inicial. Usa la biblioteca
  de Google ML Kit, sujeta a sus propios términos de uso.
- ElevenLabs: clave, modelo y voz propios; el proveedor cobra el uso. El plan gratuito no incluye uso comercial.
- Clips: biblioteca Clipoteca y fuentes externas con y sin clave (ver tabla).

Las claves se almacenan en preferencias privadas cifradas con AES-256-GCM y una llave no exportable del Android Keystore.
Cambiar el endpoint compatible con OpenAI elimina la credencial anterior. No se siguen redirecciones HTTP.
El tema y la narración salen del dispositivo hacia el proveedor elegido cuando se usa un motor de nube.
Con Nano y guion manual no se envían al proveedor de guion; con Supertonic la voz se sintetiza localmente.
La biblioteca, actualizaciones y descargas iniciales siguen usando internet según su función.
Las claves no forman parte del guion, del borrador ni de los recibos compartidos.

Las pruebas unitarias cubren análisis de escenas y tiempos por palabra. No se realizan llamadas reales a proveedores
en CI. Gemini Nano se comprobó en un Galaxy Z Fold7 (31-dic-2026, modelo `nano-v4-fast`). No se validaron cargos,
latencia, disponibilidad ni exportación de video con ElevenLabs. La aceptación depende de pruebas en dispositivo con las claves del usuario.
La exportación/importación de configuración sin claves no se incluye.

## Diagnóstico de Gemini Nano

En Ajustes, Clipoteca consulta `checkStatus()` de ML Kit al abrir la pantalla, al volver a primer plano
y al pulsar Volver a comprobar. El cliente se crea una vez por proceso y se reutiliza.

- AVAILABLE: modelo listo; se muestra su nombre si Android lo devuelve. Probar muestra el texto y el tiempo.
- DOWNLOADABLE: se puede elegir Nano como motor por defecto y descargar el modelo; se muestran los MiB recibidos.
- DOWNLOADING: la descarga está en curso. Al terminar una descarga iniciada en Clipoteca se consulta de nuevo.
- UNAVAILABLE: Android no ofrece el modelo a la app en ese momento; no demuestra incompatibilidad del teléfono.
- Excepción: no se pudo consultar; no se convierte en UNAVAILABLE. Solo se indica que el teléfono no trae
  Gemini Nano si PackageManager informa que AICore no está instalado y no hubo error de consulta.

Abre Detalles y pulsa Copiar diagnóstico para copiar estado, modelo, clase, código y mensaje de error,
versión de AICore, teléfono, Android y Clipoteca. También se conserva la excepción de la última operación
de descarga o prueba en esa pantalla. El diagnóstico no incluye claves ni el tema del guion.

Al abrir Guion con Nano por defecto se intenta precalentar el modelo sin bloquear la interfaz.
Cada generación consulta las capacidades de instrucciones de sistema y pensamiento, mantiene el límite
de tokens, tiene un máximo de 60 segundos y reintenta una vez tras 1,5 segundos si Android responde BUSY.
El APK release conserva las clases de GenAI con reglas de minificación; no se ha demostrado que R8 fuera
la causa del problema. El CI no ejecuta Nano en un teléfono: hay que comprobarlo en el dispositivo.

## Fuentes de clips

Solo biblioteca es el valor inicial; Biblioteca y después fuentes y Solo fuentes habilitan búsquedas
externas. Solo se envían las frases de búsqueda de la escena a las fuentes activas y, si corresponde,
la clave de esa fuente. Las claves se guardan cifradas y nunca se incluyen en los recibos.
Las búsquedas se guardan 24 horas; los archivos se descargan exclusivamente por HTTPS, con límite
de 300 MiB. No se envían credenciales de API en las descargas de medios.

| Fuente | Estado Android |
|---|---|
| Pexels | Disponible con clave |
| Pixabay | Disponible con clave |
| Coverr | Disponible con clave |
| Wikimedia Commons | Disponible sin clave |
| NASA | Disponible sin clave |
| PeerTube | Disponible sin clave (instancias admitidas por el adaptador) |
| Odysee | Disponible sin clave |
| Internet Archive | Disponible sin clave |
| Library of Congress | Disponible sin clave |
| Europeana | Disponible con clave |
| NARA | Disponible con clave |
| Bilibili | Experimental, apagada por defecto |
| RuTube | Experimental, apagada por defecto |
| OK.ru | Experimental, apagada por defecto |
| VK Video | Experimental, apagada por defecto |
| Dzen | Experimental, apagada por defecto |
| YouTube | No entrega archivo |
| DPLA | No entrega archivo |
| Smithsonian | No entrega archivo |
| Instagram | No entrega archivo |
| Snapchat | No entrega archivo |
| TikTok | Apagada |
| Douyin | Apagada |

En Resultado, las escenas de biblioteca/fuentes permiten Cambiar clip. Los descartes por escena
persisten en el borrador y se pueden restablecer. Los créditos incluyen la licencia cuando se informa,
sin que esto certifique permisos de uso. La caché del último render guarda audio y tramos preparados;
si el proceso se reinicia o faltan piezas se renderiza de nuevo. Borrar caché está en Acerca de.
La caché de render ocupa espacio real y se sustituye tras un render exitoso.

No se han comprobado llamadas reales a proveedores, autenticación, cuotas, formatos decodificables,
rendimiento de composición ni aceptación en Fold7. La búsqueda de categorías geográficas de Wikimedia
y paginación adicional de fuentes no se incluyen. Internet Archive conserva la búsqueda en dos etapas
y selección de derivados, sin portar toda la puntuación de relevancia ni validación del eco de consulta.

Las cinco fuentes experimentales se activan manualmente. Las consultas y los identificadores
se envían a la fuente elegida; VK obtiene un token anónimo en memoria, Dzen guarda cookies
en memoria y Bilibili firma las peticiones con las llaves públicas de navegación WBI.
Los medios llevan Referer cuando corresponde, no claves personales. El modo de red sin
uso medido está activo inicialmente (Android puede clasificar Wi-Fi como red medida).
HLS admite listas HTTPS sin cifrado, mapas ni rangos de bytes, elige una variante y descarga
segmentos MPEG-TS de una ventana acotada, hasta 40 s y 300 MiB. El teléfono concatena los
segmentos y convierte a MP4 mediante Media3 sin FFmpeg. Se comprueban los hosts permitidos
antes de cada descarga; no se siguen redirecciones de medios a hosts arbitrarios.
No se han probado los cinco proveedores en red chilena ni el decodificador TS en Fold7.
