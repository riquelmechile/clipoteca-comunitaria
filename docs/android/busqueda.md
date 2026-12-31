# Búsqueda de clips en Android

Los términos se buscan en español, inglés, chino simplificado y ruso. Para traducciones faltantes se usa el diccionario
curado; el motor local puede solicitar una traducción corta adicional. Los términos nuevos de escenas manuales no se
traducen con IA.

Antes de buscar, los términos de cada escena se reordenan: el que ya encabezó la búsqueda de una escena anterior
pasa al final (idioma por idioma, sin distinguir plural). Los motores chicos repiten un término genérico en casi
todas las escenas; así cada escena busca primero algo propio. El orden forma parte de la clave visual de la escena.

Las fuentes activas reciben turnos por rondas, con prioridad por idioma y hasta cuatro términos por idioma.
Se comparan metadatos reales, nunca la consulta devuelta por el buscador. Se ordena cada ronda primero por ausencia de
frases de «Evitar», después por coincidencia suficiente en título u origen y por puntaje descendente (orden estable).
Una consulta de una o dos palabras requiere una coincidencia; de tres o más, dos. Se admiten plurales simples y
contención para chino. Cada palabra distinta de cuatro letras o más aporta 0,5; en chino se admiten palabras cortas.
Cada frase de «Evitar» resta seis puntos. Los clips con esas frases se reservan para el final y generan un aviso
si se usan. Los clips aproximados quedan como reserva cuando no hay coincidencia suficiente.

Las fuentes que no publican título ni origen (solo etiquetas) se juzgan por el texto que sí entregan.

En Wikimedia Commons, cuando el original pasa de 1080 en su lado corto o pesa más de 32 MiB, se ofrecen también
sus versiones reducidas VP9 (`videoinfo` con `derivatives`) y se elige la de 1080p: un original 4K de 199 MB
baja a unos 13 MB. El peso de cada versión se estima con su tasa de bits y la duración.

«Evitar» admite frases separadas por comas, se guarda con el guion y forma parte de la clave visual por escena.
Al cambiar un clip no se admiten clips ya presentes ni descartados. Se conservan los plazos y límites de descarga.

Si no se encuentra un clip con coincidencia suficiente y queda tiempo, se usan los términos relacionados del guion o
se consulta Wikidata una vez por escena (búsqueda de entidad y lectura de etiquetas y alias; hasta dos peticiones HTTP).
La consulta usa el primer término inglés, comparte la regla de red medida de las fuentes y la caché de 24 horas.
Se filtran fechas, términos repetidos, cortos y no filmables; se prueban hasta cuatro términos relacionados.
Los detalles técnicos y el JSON incluyen puntajes y palabras por clip, descartes por evitar y términos relacionados.

No se portaron los nombres propios/alias geográficos de place_names, las categorías de Commons, lugares y jerarquías,
verificación cruzada, clases de Wikidata ni concurrencia por host de related.py. Tampoco la compuerta visual CLIP.

## Ancla del tema en el guion local

Después del temario, el guion por tareas cortas pide el ancla: la palabra principal del tema en
cada idioma (español, inglés, chino simplificado y ruso), de una o dos palabras. La tarea de imágenes
también recibe el tema completo. Si hay un ancla válida, los dos primeros términos que no la incluyan
generan una variante calificada que va primero: por ejemplo, `kids playing soccer` antes de
`kids playing`. Solo se califican dos para que los términos originales queden dentro de los
cuatro que se prueban por idioma: si la búsqueda con el tema no encuentra nada, sigue con ellos.
Sin duplicados, hasta cuatro términos por idioma, de hasta cuatro palabras y 40 caracteres.
Si el modelo nombra dos cosas como ancla, se usa la primera. Si la respuesta
no es válida, el idioma queda sin ancla. El diagnóstico copiable incluye el paso y las anclas.

El ancla tiene que nombrar el tema, no algo que lo acompañe. Antes se pedía «una cosa que se pueda
filmar y muestre el tema»; para «el cigarro tabaco» Gemini Nano respondió «humo / smoke», la
escena de la manufactura buscó «factories smoke» y recibió chimeneas de fábrica (render del
31-dic-2026). Ahora se pide la palabra principal del tema y la respuesta se comprueba
(`ChainedScript.namesTopic`): en alguno de los idiomas tiene que compartir una palabra con el
tema, sin contar artículos ni plurales; en chino, que no separa palabras, tiene que aparecer
dentro del tema. Si no la comparte, se pregunta una vez más dando las palabras del tema («una de
estas palabras del tema, traducida a cada idioma: cigarro, tabaco»). Si la segunda respuesta
tampoco nombra el tema, queda la primera: un sinónimo es un ancla aceptable y no se puede
distinguir de otra cosa sin el modelo. Es una llamada más solo en ese caso.

La búsqueda por rondas y la dispersión entre escenas siguen funcionando. Los motores de nube
y guiones manuales no solicitan anclas.

## Plazo de las descargas

Cada escena tiene 60 s para encontrar su clip (90 s al cambiar uno). El plazo también rige mientras un
archivo baja: a los 4 s se mide la velocidad y, si con ella el archivo no alcanza a llegar antes del plazo
más 20 s de gracia, la descarga se abandona y se prueba el candidato siguiente. Queda el aviso
«una descarga iba demasiado lenta y se saltó» con el nombre de la fuente.

Internet Archive sirve cerca de medio megabyte por segundo (medido el 31-dic-2026: 12 MB en 22,5 s) y casi
todo lo que tiene son películas completas de 60 a 300 MB. Por eso de esa fuente solo se ofrecen archivos de
hasta 16 MiB; un ítem sin una versión de ese tamaño se descarta sin bajarlo.
