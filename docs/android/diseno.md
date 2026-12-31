# Identidad Android de Clipoteca

## Color
| Token | Hex | Uso |
| --- | --- | --- |
| Noche | #0B1731 | Fondo, texto sobre ámbar y menta |
| Tinta | #101F3D | Superficies y campos |
| Marco | #28466A | Bordes y perforaciones |
| Papel | #F1F7FF | Texto principal |
| Bruma | #C5D8EF | Texto secundario y avisos |
| Menta | #67F5CF | Selección, enlaces, progreso y listo |
| Ámbar | #FFB571 | Acción principal y medios propios |
| Coral | #FFB4A9 | Errores que impiden continuar |
| TintaAlta | #16294D | Navegación, hojas y barras fijas |
| Película | #060E20 | Tiras de fotogramas |

Una acción principal ámbar rellena por pantalla; las alternativas son delineadas o enlaces.
La selección también cambia el peso del texto. Controles con objetivos táctiles de al menos 48 dp.
Los campos tienen esquinas de 20 dp; botones y chips, píldora; fotogramas, 6 dp; hojas, 28 dp.

## Tipografía
Cartel es Big Shoulders Display ExtraBold, incluida en la app
(`res/font/big_shoulders_display_extrabold.ttf`, SIL Open Font License 1.1; origen en
`android/third_party/big-shoulders/`). Se define una vez en `ClipotecaTheme.kt`: displaySmall
44/46 sp, headlineLarge 40/42 sp, titleLarge 24/28 sp, Cifra 18/22 sp y el contador de duración
a 34 sp. Los demás textos usan la sans del sistema. Se eligió por su aire de cartelera y claqueta
y por sus cifras, comparándola en una hoja con Bricolage Grotesque, Anybody y Archivo.
«Duración» y «Formato» del inicio son etiquetas chicas en Bruma, para que la pregunta sea el
único texto grande.

Big Shoulders no trae cifras tabulares (el 1 es más angosto). Por eso el código de tiempo de
cada escena reserva 40 dp de ancho mínimo, para que los títulos queden alineados.

## Marca
Triángulo de reproducción cortado en tres clips, grilla de 108 unidades:
- Superior: M30,27 L57.26,43 L30,43 Z
- Centro: M35,46 L67.37,46 L81,54 L67.37,62 L35,62 Z
- Inferior: M30,65 L57.26,65 L30,81 Z

Relleno y trazo del mismo color; trazo 3,2 y uniones redondas. Menta en los extremos,
ámbar al centro. El vector adaptable usa fondo #14264A; la capa monocromática es blanca.
Durante el render, la pieza central entra desde +14 unidades en 1200 ms y descansa 300 ms;
con animaciones del sistema deshabilitadas, permanece quieta.

## Crear y Video
Crear comienza con una pregunta, un tema de hasta 1000 caracteres, duración y formato.
Crear video genera el guion y valida el borrador importado antes de pedir la voz y renderizar.
Ver el guion antes conserva la revisión; Cambiar abre el selector sin arrancar.
Los resultados parciales conservan el comportamiento de importación, pero no arrancan render.
Si falta motor, Ajustes o edición manual. El guion existente sigue accesible desde Editar.
Las claves de navegación no cambian. A 600 dp o más el inicio se centra a un máximo de 560 dp.

El editor conserva la hoja de escena, el menú Más y las dos columnas anchas. Una banda vertical
continua de 84 dp con tres perforaciones por fila distingue las miniaturas y medios propios;
al lado aparecen tiempos, títulos, narración y origen. La barra inferior muestra el total
y Crear video. Video muestra la marca durante el render, compartir como acción principal
cuando está listo y avisos plegables en Bruma. Las miniaturas de escenas usan película y perforaciones.

## Alcance y verificación
Sin cambios en búsqueda, render, guion (motor), voz, generador (motor) ni actualizador (motor).
Sin tema claro, onboarding, dependencias nuevas ni fusión de Ajustes y Acerca. La única fuente
incluida es la de los títulos.
En Video listo la acción principal es «Publicar video», que abre el selector del sistema sin
asumir una red social instalada; las apps instaladas siguen debajo como atajos («O directo en»).
Cuando «Crear video» parte desde el inicio, la hoja del guion se cierra sola al lanzar el video;
el diagnóstico del último guion con Gemini Nano se puede copiar desde los detalles técnicos
del video.
Pendiente prueba en teléfono, incluyendo escala de animación, rotación y pantallas plegables.
