package io.github.riquelmechile.clipoteca

import android.content.*
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale

private fun gb(bytes: Long) = String.format(Locale.forLanguageTag("es-CL"), "%.1f GB", bytes / 1073741824.0)
private fun estimate(seconds: Double): String {
    // Measured inside the app on a Snapdragon 8 Elite: 24 to 29 s a part, slower as the phone warms up.
    val time = PhoneGenerator.parts(seconds) * 26
    return if (time < 60) "cerca de " + time + " s" else
        "cerca de " + time / 60 + " min " + time % 60 + " s"
}
private suspend fun translatePrompt(settings: EngineSettings, text: String): String? {
    val motor = settings.scriptDefault()
    if (motor == ScriptEngine.MANUAL) return null
    return try {
        val instruction = "Traduce a inglés en una línea, sin comillas ni explicación."
        val response = if (motor == ScriptEngine.NANO)
            NanoEngine.generate(instruction, text, GenerationOptions(128, 0.1f)).text
        else CloudScript(motor, settings).generate(instruction, text)
        response.trim().lineSequence().firstOrNull()?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }
}

@Composable
private fun generatorReady(pack: PhoneGenerator.Pack): Boolean {
    val context = LocalContext.current
    val state by GeneratorStore.state.collectAsState()
    val ready by produceState(false, state.job, state.error, pack) {
        value = withContext(Dispatchers.IO) { PhoneGenerator.ready(context, pack) }
    }
    return ready
}

@Composable
internal fun GeneratorModels(settings: EngineSettings) {
    val context = LocalContext.current
    val state by GeneratorStore.state.collectAsState()
    Text("Generar en el teléfono", style = MaterialTheme.typography.titleLarge)
    Text(PhoneGenerator.chip())
    if (!PhoneGenerator.chipSupported()) {
        Text("No disponible en este teléfono: hace falta un Snapdragon 8 Elite")
        return
    }
    val image = generatorReady(PhoneGenerator.Pack.IMAGE)
    val video = generatorReady(PhoneGenerator.Pack.VIDEO)
    val sizes by produceState(listOf(0L, 0L, 0L), state.job, state.error) {
        value = withContext(Dispatchers.IO) { listOf(
            PhoneGenerator.missingBytes(context, PhoneGenerator.Pack.IMAGE),
            PhoneGenerator.missingBytes(context, PhoneGenerator.Pack.VIDEO),
            PhoneGenerator.storedBytes(context)) }
    }
    val prefs = remember { context.getSharedPreferences("generator", Context.MODE_PRIVATE) }
    var consent by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by rememberSaveable { mutableStateOf(false) }
    fun start(pack: PhoneGenerator.Pack) {
        GeneratorStore.start(context, GeneratorJob.Fetch(pack, settings.get("stock", "wifiOnly", "true") == "true"))
    }
    fun request(pack: PhoneGenerator.Pack) {
        if (prefs.getBoolean("accepted", false)) start(pack) else consent = pack.name
    }
    val fetch = state.job as? GeneratorJob.Fetch
    Text("Imagen: " + if (image) "Listo" else if (fetch != null) "Descargando" else "Sin descargar")
    Text("Video: " + if (video) "Listo" else if (fetch?.pack == PhoneGenerator.Pack.VIDEO) "Descargando" else "Sin descargar")
    if (fetch != null) {
        Text("Descargando " + gb(state.done) + " de " + gb(state.total))
        LinearProgressIndicator(progress = { if (state.total > 0) state.done.toFloat() / state.total else 0f })
        OutlinedButton(onClick = GeneratorStore::cancel) { Text("Cancelar") }
    }
    if (!state.unavailable && state.retry == null) {
        if (!image) Button(enabled = !state.busy, onClick = { request(PhoneGenerator.Pack.IMAGE) }) {
            Text("Descargar imagen (2,9 GB)")
        }
        if (!video) Button(enabled = !state.busy, onClick = { request(PhoneGenerator.Pack.VIDEO) }) {
            Text("Descargar imagen y video (" + if (image || sizes[2] > 0L) gb(sizes[1]) + " restantes)" else "8,0 GB)")
        }
    }
    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    state.retry?.let { retry ->
        Button(enabled = !state.busy, onClick = { start(retry.pack) }) { Text("Continuar descarga") }
    }
    Text("Espacio ocupado: " + gb(sizes[2]))
    OutlinedButton(enabled = !state.busy && sizes[2] > 0, onClick = { remove = true }) { Text("Borrar modelos") }
    consent?.let { name ->
        val pack = PhoneGenerator.Pack.valueOf(name)
        AlertDialog(onDismissRequest = { consent = null }, title = { Text("Condiciones de uso") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Neodragon de Qualcomm AI Research, convertido por neodragon-demo. BSD-3-Clause-Clear y licencia de IA responsable de Qualcomm. No permite publicar contenido generado sin indicar claramente que lo generó una máquina. Descarga de " +
                    gb(PhoneGenerator.totalBytes(pack)) + " guardada en el teléfono.")
                for ((label, url) in listOf("Licencia de IA responsable" to PhoneGenerator.USE_TERMS,
                    "Modelos convertidos" to PhoneGenerator.MODELS_PAGE, "Modelo original" to PhoneGenerator.ORIGIN_PAGE)) {
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }) { Text(label) }
                }
            }
        }, confirmButton = { TextButton(onClick = {
            prefs.edit().putBoolean("accepted", true).apply()
            consent = null
            start(pack)
        }) { Text("Aceptar y descargar") } }, dismissButton = { TextButton(onClick = { consent = null }) { Text("Cancelar") } })
    }
    if (remove) AlertDialog(onDismissRequest = { remove = false }, title = { Text("¿Borrar todos los modelos?") },
        text = { Text("Deberás descargarlos otra vez. Los medios generados se conservan.") },
        confirmButton = { TextButton(onClick = { remove = false; GeneratorStore.start(context, GeneratorJob.Remove) }) { Text("Borrar") } },
        dismissButton = { TextButton(onClick = { remove = false }) { Text("Cancelar") } })
}

@Composable
private fun GeneratorProgress(state: GeneratorState) {
    val job = state.job as? GeneratorJob.Make ?: return
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.started) { while (true) { now = SystemClock.elapsedRealtime(); delay(1000) } }
    LinearProgressIndicator(progress = { state.fraction.coerceIn(0f, 1f) })
    if (job.request.video) Text("Parte " + state.part + " de " + PhoneGenerator.parts(job.request.seconds))
    Text("Tiempo transcurrido: " + ((now - state.started).coerceAtLeast(0) / 1000) + " s")
    OutlinedButton(onClick = GeneratorStore::cancel) { Text("Cancelar") }
}

private fun saveGenerated(context: Context, result: GeneratedResult) {
    val video = result.request.video
    val mime = if (video) "video/mp4" else "image/jpeg"
    val name = "Clipoteca-" + result.file.name
    if (Build.VERSION.SDK_INT < 29) {
        result.file.copyTo(File(context.filesDir, "movies").apply { mkdirs() }.resolve(name), overwrite = true)
        return
    }
    val resolver = context.contentResolver
    val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val uri = resolver.insert(collection, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Clipoteca" else "Pictures/Clipoteca")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: error("No se pudo guardar")
    try {
        val out = resolver.openOutputStream(uri) ?: error("No se pudo abrir la galería")
        out.use { dst -> result.file.inputStream().use { it.copyTo(dst) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
}

@Composable
private fun GeneratedPreview(result: GeneratedResult) {
    val context = LocalContext.current
    if (result.request.video) VideoPlayer(result.uri(context), "16:10", loop = true)
    else {
        val bitmap by produceState<android.graphics.Bitmap?>(null, result.file) {
            value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(result.file.path) }
        }
        bitmap?.let { Image(it.asImageBitmap(), "Imagen generada", Modifier.fillMaxWidth().aspectRatio(1.6f)) }
    }
    Text("Generado por IA · " + result.request.prompt)
    Text("Declara que se generó por IA al publicarlo.")
    var detail by rememberSaveable(result.file.path) { mutableStateOf(false) }
    TextButton(onClick = { detail = !detail }) { Text(if (detail) "Ocultar detalle técnico" else "Detalle técnico") }
    if (detail) {
        Text(result.details)
        TextButton(onClick = {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Detalle técnico", result.details))
        }) { Text("Copiar detalle") }
    }
}

@Composable
internal fun GeneratorScreen(settings: EngineSettings, goToModels: () -> Unit) {
    val context = LocalContext.current
    val state by GeneratorStore.state.collectAsState()
    val image = generatorReady(PhoneGenerator.Pack.IMAGE)
    val video = generatorReady(PhoneGenerator.Pack.VIDEO)
    val render by RenderStore.state.collectAsState()
    val update by UpdateStore.state.collectAsState()
    val enabled = !state.busy && !render.running && !update.busy
    val scope = rememberCoroutineScope()
    var prompt by rememberSaveable { mutableStateOf("") }
    var translated by rememberSaveable { mutableStateOf("") }
    var warning by rememberSaveable { mutableStateOf("") }
    var translating by remember { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf("Imagen") }
    var seconds by rememberSaveable { mutableIntStateOf(2) }
    var first by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            first = uri.toString()
        }
    }
    DisposableEffect(Unit) { onDispose { GeneratorStore.releaseLater(immediate = true) } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenTitle("Generar")
        if (!image) {
            Text("Crea imágenes y clips con el procesador neuronal del teléfono. Descarga los modelos una sola vez.")
            Button(onClick = goToModels) { Text("Ir a Motores") }
        } else {
            OutlinedTextField(prompt, { prompt = it; translated = ""; warning = "" }, enabled = enabled && !translating,
                label = { Text("Describe lo que quieres generar") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (choice in listOf("Imagen", "Video", "Foto a video")) FilterChip(
                    selected = mode == choice, onClick = { mode = choice }, enabled = enabled && !translating, label = { Text(choice) })
            }
            if (mode != "Imagen") {
                if (!video) Button(onClick = goToModels) { Text("Descargar video en Motores") }
                if (mode == "Foto a video") OutlinedButton(enabled = enabled, onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (first == null) "Elegir foto" else "Cambiar foto") }
                Row { for (s in listOf(2,4,6,8)) FilterChip(selected = seconds == s, onClick = { seconds = s },
                    enabled = enabled, label = { Text(s.toString() + " s") }) }
                Text(estimate(seconds.toDouble()))
            } else Text("Unos segundos (primera carga: unos 6 s adicionales)")
            TextButton(enabled = enabled && !translating && prompt.isNotBlank(), onClick = {
                scope.launch {
                    translating = true
                    try {
                        val text = translatePrompt(settings, prompt)
                        translated = text ?: prompt
                        warning = if (text == null) "Escribe en inglés para mejores resultados" else ""
                    } finally { translating = false }
                }
            }) { Text(if (translating) "Traduciendo…" else "Preparar texto en inglés") }
            OutlinedTextField(translated, { translated = it }, enabled = enabled && !translating,
                label = { Text("Texto en inglés (editable)") }, modifier = Modifier.fillMaxWidth())
            if (warning.isNotBlank()) Text(warning)
            Button(enabled = enabled && !translating && prompt.isNotBlank() &&
                (mode == "Imagen" || video) && (mode != "Foto a video" || first != null), onClick = {
                scope.launch {
                    translating = true
                    try {
                        if (translated.isBlank()) {
                            val text = translatePrompt(settings, prompt)
                            translated = text ?: prompt
                            warning = if (text == null) "Escribe en inglés para mejores resultados" else ""
                        }
                        GeneratorStore.start(context, GeneratorJob.Make(GenerationRequest(translated, mode != "Imagen",
                            seconds.toDouble(), first = if (mode == "Foto a video") first?.let(Uri::parse) else null)))
                    } finally { translating = false }
                }
            }) { Text("Generar") }
        }
        GeneratorProgress(state)
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        state.result?.takeIf { it.request.scene == null }?.let { result ->
            GeneratedPreview(result)
            OutlinedButton(enabled = enabled, onClick = {
                GeneratorStore.start(context, GeneratorJob.Make(result.request.copy(seed = result.request.seed + 1)))
            }) { Text("Otra versión") }
            if (!result.request.video && video) OutlinedButton(enabled = enabled, onClick = {
                GeneratorStore.start(context, GeneratorJob.Make(result.request.copy(video = true, seconds = seconds.toDouble(),
                    first = result.uri(context))))
            }) { Text("Animar esta imagen") }
            OutlinedButton(onClick = { scope.launch {
                warning = try { withContext(Dispatchers.IO) { saveGenerated(context, result) }
                    if (Build.VERSION.SDK_INT >= 29) "Guardado en la galería" else "Guardado en almacenamiento privado"
                } catch (e: Exception) { e.message ?: "No se pudo guardar" }
            } }) { Text("Guardar en la galería") }
            OutlinedButton(onClick = {
                val uri = result.uri(context)
                val send = Intent(Intent.ACTION_SEND).setType(if (result.request.video) "video/mp4" else "image/jpeg")
                    .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, GENERATED_CREDIT)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("Clipoteca", uri) }
                runCatching { context.startActivity(Intent.createChooser(send, "Compartir medio generado")) }
                    .onFailure { warning = "No se pudo compartir" }
            }) { Text("Compartir") }
            if (warning.isNotBlank()) Text(warning)
        }
    }
}

@Composable
internal fun SceneGenerator(scene: SceneResult, movie: Uri, enabled: Boolean, goToModels: () -> Unit,
                            use: (GeneratedResult) -> Unit) {
    if (!PhoneGenerator.chipSupported()) return
    val context = LocalContext.current
    val settings = remember { EngineSettings(context) }
    val state by GeneratorStore.state.collectAsState()
    val image = generatorReady(PhoneGenerator.Pack.IMAGE)
    val video = generatorReady(PhoneGenerator.Pack.VIDEO)
    var mode by rememberSaveable(scene.id) { mutableStateOf<String?>(null) }
    var text by rememberSaveable(scene.id) { mutableStateOf("") }
    var warning by rememberSaveable(scene.id) { mutableStateOf("") }
    var translating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // The render refuses a clip shorter than its scene, so a little is added, but less than a frame:
    // a clip is written in parts of two seconds, and the 0.2 s there used to be asked for a fourth
    // part (8 s) for a scene of 6 s that three parts (6.04 s) cover.
    val duration = scene.durationMs / 1000.0 + 0.03
    DisposableEffect(scene.id) { onDispose { GeneratorStore.releaseLater(immediate = true) } }
    fun choose(asVideo: Boolean) {
        if (if (asVideo) !video else !image) { goToModels(); return }
        mode = if (asVideo) "Video" else "Imagen"
        val terms = scene.terms["en"].orEmpty().filter { it.isNotBlank() }.take(3).joinToString(", ")
        text = terms.ifBlank { scene.title }
        warning = ""
        if (terms.isBlank()) scope.launch {
            translating = true
            try {
                val translated = translatePrompt(settings, text)
                if (translated != null) text = translated else warning = "Escribe en inglés para mejores resultados"
            } finally { translating = false }
        }
    }
    OutlinedButton(enabled = enabled && !state.busy, onClick = { choose(false) }) { Text("Generar imagen") }
    OutlinedButton(enabled = enabled && !state.busy, onClick = { choose(true) }) { Text("Generar video") }
    if ((state.job as? GeneratorJob.Make)?.request?.scene == scene.id) GeneratorProgress(state)
    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    mode?.let { selected ->
        AlertDialog(onDismissRequest = { mode = null }, title = { Text("Generar " + selected.lowercase()) },
            text = { Column {
                OutlinedTextField(text, { text = it }, enabled = !translating, label = { Text("Texto editable") })
                if (warning.isNotBlank()) Text(warning)
                Text(if (selected == "Video") estimate(duration) else "Unos segundos")
            } }, confirmButton = { TextButton(enabled = enabled && !state.busy && !translating && text.isNotBlank(), onClick = {
                GeneratorStore.start(context, GeneratorJob.Make(GenerationRequest(text, selected == "Video", duration, scene = scene.id, sourceMovie = movie.toString())))
                mode = null
            }) { Text("Generar") } }, dismissButton = { TextButton(onClick = { mode = null }) { Text("Cancelar") } })
    }
    state.result?.takeIf { it.request.scene == scene.id }?.let { result ->
        GeneratedPreview(result)
        Button(enabled = enabled && !state.busy, onClick = { use(result) }) { Text("Usar en la escena") }
        OutlinedButton(enabled = enabled && !state.busy, onClick = {
            GeneratorStore.start(context, GeneratorJob.Make(result.request.copy(seed = result.request.seed + 1)))
        }) { Text("Otra versión") }
        TextButton(enabled = !state.busy, onClick = GeneratorStore::discard) { Text("Descartar") }
    }
}
