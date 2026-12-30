# Android: límites y publicación

- Máximo de 30 minutos y 400 escenas. El guion muestra una estimación del espacio disponible, limitada por ese máximo. Se presupuesta la tasa de bits del formato para los segmentos, dos copias del resultado y la caché, además de PCM y una reserva de 640 MiB (960 MiB si falta el modelo local). El resultado real puede variar. Sobre cinco minutos no está probado.
- Video propio por URI, sin copiar el original; solo se exporta el intervalo seleccionado. Fotos por URI con lectura de dimensiones, submuestreo y orientación EXIF. Biblioteca: 100 MiB; fuentes externas: 300 MiB con comprobación de espacio.
- La pausa térmica entre escenas dura hasta tres minutos por pausa y se registra en la medición.
- En Resultado, cada escena permite sustituir el clip por foto o video propio o volver a la biblioteca. La caché de audio se identifica por narración, voz y configuración; las partes visuales por escena. Si no hay margen para conservar caché, se omite.
- Publicar entrega el MP4 por ACTION_SEND a la aplicación instalada, con permiso temporal de lectura y texto en el portapapeles. La red conserva su propia sesión. Clipoteca no conoce las credenciales. El usuario confirma la publicación dentro de la red; automatizar ese toque requiere registrar una aplicación de desarrollador y queda fuera. La pantalla exacta depende de cada aplicación.
- Descripción editable y exportada en la medición JSON. La IA es opcional y utiliza el motor de guion configurado.
- Validación pendiente en dispositivo: compilación Android, acceso persistente a URIs, medios grandes, duración larga, pausa térmica, reutilización de escenas y destinos sociales. No se afirma aceptación.
