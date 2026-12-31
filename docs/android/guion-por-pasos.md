# Guion por pasos en Gemini Nano

Nano trabaja dentro del teléfono, con una ventana y una salida mucho menores que las de un modelo de nube.
La generación local no solicita JSON: el código arma y valida el guion.

- Condensar temas mayores de 200 caracteres (64 tokens).
- Temario en grupos de hasta ocho ideas (160 tokens).
- Una narración por escena (96 tokens) y después términos visuales en español e inglés (48 tokens).
- Un reintento para salidas inválidas; si faltan imágenes se usan términos de respaldo. Las narraciones inválidas se omiten.
- Una narración que cuenta de nuevo una escena anterior se pide otra vez (`ChainedScript.retold`): se considera
  repetida si tres palabras con contenido seguidas son las mismas, o seis de cada diez de la más corta. La segunda
  pregunta le muestra al modelo la escena que repitió, no la inmediatamente anterior. Si la segunda respuesta se
  sigue pareciendo, se usa igual, para no perder la escena. Caso real (31-dic-2026, «cigarro tabaco»): la cuarta
  escena repitió la primera casi palabra por palabra y las dos buscaron las mismas imágenes.
- Si hay una excepción con tres escenas completas o más, el borrador conserva esas escenas.
- La primera llamada espera hasta 60 segundos; las demás, 30. Si el motor sigue ocupado, se espera cinco segundos y se reintenta.

La duración local máxima es cinco minutos. Mantén la aplicación abierta.
En Crear con IA, Detalles y Copiar diagnóstico permiten revisar el modelo, el teléfono, el progreso, las llamadas y las últimas 120 entradas.
Cada entrada indica el paso, escena, intento, duración, tamaño, motivo de término si existe, resultado y hasta 160 caracteres de la respuesta.
El registro permanece en memoria; no se guarda en disco. Los motores de nube conservan su flujo anterior.
