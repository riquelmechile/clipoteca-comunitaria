# Sistema visual Android

Tema oscuro único, sin color dinámico. Noche #0B1731 (fondo), Tinta #101F3D (superficies),
Marco #28466A (bordes, nunca texto), Papel #F1F7FF (texto), Bruma #C5D8EF (secundario),
Menta #67F5CF (selección y estados listos), Ámbar #FFB571 (acción principal y medios propios),
Coral #FFB4A9 (errores). Texto Noche sobre Menta o Ámbar.

Tipografía del sistema: sans-serif-condensed negrita 34/40 para pantalla y cifras, 20/26
para secciones; sans 16/22 para filas, 16/24 para cuerpo, 14/20 secundario y 13/18 apoyo.
Los tiempos usan cifras tabulares. Márgenes 20 dp, separación 16 dp, filas de al menos 56 dp.
Controles táctiles de al menos 48 dp. Bordes de escena 6 dp, campos 10 dp y hojas 28 dp.

Guion: título, formato, IA, tira de escenas, acción Crear video fija. Más contiene
pegar/copiar JSON, voz, velocidad, música, espacio libre y medición de voz.
Video: creación, reproductor, publicación, escenas, créditos, detalles técnicos.
Motores: filas con estado y hojas de configuración, fuentes y Wi-Fi.
Acerca: actualización, caché, licencias y repositorio. Cuatro destinos abajo;
a partir de 600 dp, rail y dos columnas para Guion y Video.

El icono adaptativo simplifica el isotipo SVG a trazos planos, omitiendo gradientes,
sombras y detalles pequeños para mantener legibilidad. No se agregan dependencias ni binarios.
