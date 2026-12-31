package io.github.riquelmechile.clipoteca

import android.content.*
import android.net.Uri
import android.os.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.serialization.json.*
import java.util.Locale

import android.graphics.Bitmap
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ScriptScreen(
    inputs: List<Input>, settings: DraftSettings, voiceEngine: VoiceEngine, estimated: List<Double>,
    available: Double, enabled: Boolean, wide: Boolean, engines: EngineSettings, draft: Request,
    saveInputs: (List<Input>) -> Unit, saveSettings: (DraftSettings) -> Unit,
    changeVoice: (VoiceEngine) -> Unit, paste: () -> Unit,
    render: (Request) -> Unit, notice: (String) -> Unit,
    editor: Boolean, changeEditor: (Boolean) -> Unit, topic: String, changeTopic: (String) -> Unit,
    duration: String, changeDuration: (String) -> Unit, generate: (Boolean, Boolean) -> Unit, openSettings: () -> Unit,
) {
    val context = LocalContext.current
    var more by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val total = estimated.sum()
    val motor = engines.scriptDefault()
    val settingsContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                settings.title, { saveSettings(settings.copy(title = it.take(120))) },
                label = { Text("Título del video") }, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            )
            Text("Formato", style = MaterialTheme.typography.titleLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Vertical" to "9:16", "Horizontal" to "16:9", "Cuadrado" to "1:1").forEach { (name, aspect) ->
                    val selected = settings.aspect == aspect
                    FilterChip(
                        selected = selected, enabled = enabled,
                        onClick = { saveSettings(settings.copy(aspect = aspect)) },
                        label = {
                            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(
                                    if (aspect == "9:16") 12.dp else 20.dp,
                                    if (aspect == "16:9") 12.dp else 20.dp,
                                ).border(1.dp, if (selected) Noche else Bruma, RoundedCornerShape(2.dp)))
                                Text(name, style = MaterialTheme.typography.bodySmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Menta, selectedLabelColor = Noche,
                        ),
                    )
                }
            }

        }
    }
    val add: @Composable () -> Unit = {
        TextButton(modifier = Modifier.padding(start = 98.dp), enabled = enabled && inputs.size < AppVideo.MAX_SCENES, onClick = {
            saveInputs(inputs + RenderStore.newInput())
        }) {
            ClipIcon("Agregar")
            Spacer(Modifier.width(8.dp))
            Text("Agregar escena")
        }
    }
    val sceneList: @Composable () -> Unit = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            item { Text("Escenas", style = MaterialTheme.typography.titleLarge) }
            itemsIndexed(inputs, key = { _, input -> input.scene.id }) { i, input ->
                SceneLine(input, settings.aspect, estimated.take(i).sum(), i == 0, i == inputs.lastIndex) { editing = input.scene.id }
            }
            item { add() }
        }
    }
    if (!editor) {
        CreateStart(settings, motor, inputs.size, total, enabled, topic, changeTopic, duration, changeDuration,
            saveSettings, { more = true }, { changeEditor(true) }, generate, openSettings)
    } else Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { changeEditor(false) }) { ClipIcon("Atrás", "Volver al inicio") }
            Box(Modifier.weight(1f)) { ScreenTitle("Tu guion") }
            IconButton(onClick = { more = true }) { ClipIcon("Más", "Más opciones del guion") }
        }
        if (wide) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { settingsContent() }
                Box(Modifier.weight(1f)) { sceneList() }
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                item { settingsContent() }
                item { Text("Escenas", style = MaterialTheme.typography.titleLarge) }
                itemsIndexed(inputs, key = { _, input -> input.scene.id }) { i, input ->
                    SceneLine(input, settings.aspect, estimated.take(i).sum(), i == 0, i == inputs.lastIndex) { editing = input.scene.id }
                }
                item { add() }
            }
        }
        if (total > AppVideo.TESTED_SECONDS) {
            Text("Sobre 5 minutos no está probado; puede tardar y calentar el teléfono.", color = Bruma)
        }
        if (total > AppVideo.MAX_SECONDS) Text("Supera 30 minutos. Acorta el guion.", color = Coral)
        if (total > available) Text("Falta espacio libre para esta duración.", color = Coral)
        Surface(color = TintaAlta) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(clockTime(total), style = Cifra.copy(fontSize = 34.sp, lineHeight = 38.sp))
                    Text("${inputs.size} escenas", color = Bruma)
                }
                PrimaryAction("Crear video", enabled && total <= AppVideo.MAX_SECONDS, onClick = {
                    try {
                        validateCreateRequest(context, draft, inputs)
                        render(draft)
                    } catch (e: Exception) {
                        notice(e.message ?: "No se pudo iniciar")
                    }
                })
            }
        }
    }
    if (more) ClipSheet("Más", { more = false }) {
        Choice("Títulos", listOf("Animados", "Fijos"),
            if (settings.titleStyle == "fijo") "Fijos" else "Animados", enabled) {
            saveSettings(settings.copy(titleStyle = if (it == "Fijos") "fijo" else "animado"))
        }
        SecondaryAction("Pegar guion", enabled, onClick = { more = false; paste() })
        OutlinedButton(onClick = {
            try {
                val value = Json { encodeDefaults = true }.encodeToString(Script.serializer(), draft.script())
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Guion Clipoteca", value))
            } catch (e: Exception) { notice(e.message ?: "Guion inválido") }
        }) { Text("Copiar guion") }
        Choice("Motor de voz", VoiceEngine.entries.map { it.label }, voiceEngine.label, enabled) { label ->
            changeVoice(VoiceEngine.entries.first { it.label == label })
        }
        if (voiceEngine == VoiceEngine.ELEVEN) Text("Voz y modelo configurados en Ajustes.")
        if (voiceEngine == VoiceEngine.LOCAL) {
            Choice("Voz", listOf("M1", "M2", "M3", "M4", "M5", "F1", "F2", "F3", "F4", "F5"),
                settings.voice.voice, enabled) {
                saveSettings(settings.copy(voice = settings.voice.copy(voice = it)))
            }
            Text("Velocidad: " + String.format(Locale.ROOT, "%.1f", settings.voice.speed))
            Slider(settings.voice.speed.toFloat(), {
                saveSettings(settings.copy(voice = settings.voice.copy(speed = it.toDouble().coerceIn(0.8, 1.5))))
            }, valueRange = 0.8f..1.5f, steps = 6, enabled = enabled)
        }
        Text("Música", style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Con música", modifier = Modifier.weight(1f))
            Switch(settings.musicEnabled, { saveSettings(settings.copy(musicEnabled = it)) }, enabled = enabled)
        }
        Choice("Música", listOf("Compuesta", "Simple"),
            if (settings.musicKind == "simple") "Simple" else "Compuesta", enabled) {
            saveSettings(settings.copy(musicKind = if (it == "Simple") "simple" else "compuesta"))
        }
        Choice("Estilo", listOf("Animada", "Tranquila", "Épica", "Ambiental"),
            when (settings.effectiveGenre) {
                "ambient" -> "Ambiental"; "lofi" -> "Tranquila"; "epic" -> "Épica"; else -> "Animada"
            }, enabled) {
            val mood = when (it) { "Tranquila", "Ambiental" -> "chill"; "Épica" -> "epic"; else -> "upbeat" }
            saveSettings(settings.copy(music = settings.music.copy(mood = mood),
                musicGenre = if (it == "Ambiental") "ambient" else ""))
        }
        Text("Tempo: ${settings.music.bpm} BPM")
        Slider(settings.music.bpm.toFloat(), {
            saveSettings(settings.copy(music = settings.music.copy(bpm = it.toInt())))
        }, valueRange = 60f..180f, enabled = enabled)
        Choice("Volumen", listOf("Suave", "Normal", "Fuerte"),
            when (settings.musicVolume) { 0.35 -> "Suave"; 0.8 -> "Fuerte"; else -> "Normal" },
            enabled && settings.musicEnabled) {
            val volume = when (it) { "Suave" -> 0.35; "Fuerte" -> 0.8; else -> 0.55 }
            saveSettings(settings.copy(musicVolume = volume))
        }
        Text("Espacio libre: hasta ${(available / 60).toInt()} min")
        OutlinedButton(enabled = enabled, onClick = { more = false; render(draft.copy(benchmark = true)) }) {
            Text("Medir voz")
        }
    }
    val index = inputs.indexOfFirst { it.scene.id == editing }
    if (index >= 0) {
        val input = inputs[index]
        ClipSheet("Escena ${index + 1}", { editing = null }) {
            SceneEditor(index, input, enabled, estimated[index], inputs.size,
                move = { delta ->
                    val next = inputs.toMutableList()
                    next.add(index + delta, next.removeAt(index))
                    saveInputs(next)
                },
                remove = {
                    editing = null
                    saveInputs(inputs.filterIndexed { i, _ -> i != index })
                },
            ) { next -> saveInputs(inputs.toMutableList().also { it[index] = next }) }
        }
    }
}

@Composable
private fun SceneLine(input: Input, aspect: String, start: Double, first: Boolean, last: Boolean, edit: () -> Unit) {
    val context = LocalContext.current
    val thumbnail by produceState<Bitmap?>(null, input.uri) {
        value = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 29) input.uri?.let {
                runCatching { context.contentResolver.loadThumbnail(it, Size(192, 192), null) }.getOrNull()
            } else null
        }
    }
    val own = input.source != Source.BIBLIOTECA
    val color = if (own) Ambar else Menta
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 56.dp).clickable(onClick = edit),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val top = if (first) 10.dp else 0.dp
        val bottom = if (last) 10.dp else 0.dp
        val bandShape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
        Box(Modifier.width(84.dp).fillMaxHeight().clip(bandShape).background(Pelicula)) {
            FilmHoles(Modifier.padding(start = 6.dp).width(5.dp).fillMaxHeight())
            val shape = RoundedCornerShape(6.dp)
            Box(
                Modifier.align(Alignment.CenterStart).padding(start = 20.dp, top = 6.dp, bottom = 6.dp).size(
                    if (aspect == "1:1") 64.dp else 54.dp,
                    when (aspect) { "9:16" -> 96.dp; "16:9" -> 30.dp; else -> 64.dp },
                ).clip(shape).background(Tinta).border(1.dp, if (own) Ambar else Marco, shape),
                contentAlignment = Alignment.Center,
            ) {
                thumbnail?.let {
                    Image(it.asImageBitmap(), "Medio propio", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } ?: ClipIcon("Reproducir", color = color)
            }
        }
        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                // The typeface has no tabular figures: the width is reserved so titles line up.
                Text(clockTime(start), Modifier.widthIn(min = 40.dp), color = Bruma, style = Cifra)
                Text(input.scene.title.ifBlank { "Sin título" }, style = MaterialTheme.typography.titleMedium)
            }
            Text(input.scene.say.ifBlank { "Sin narración" }, color = Bruma, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(
                when (input.source) {
                    Source.BIBLIOTECA -> "Clip de la biblioteca"
                    Source.VIDEO -> "Mi video, desde el segundo ${input.start}"
                    Source.FOTO -> "Mi foto"
                }, color = color, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SceneEditor(
    index: Int, input: Input, enabled: Boolean, estimate: Double, count: Int,
    move: (Int) -> Unit, remove: () -> Unit, update: (Input) -> Unit,
) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            update(input.copy(uri = uri, generatedPrompt = null, generatedSeed = null))
        }
    }
    Text("Duración estimada: ${uiDecimal(estimate)} s", color = Bruma)
    if (input.excluded.isNotEmpty()) {
        TextButton(enabled = enabled, onClick = { update(input.copy(excluded = emptySet())) }) {
            Text("Restablecer ${input.excluded.size} clips descartados")
        }
    }
    if (estimate > 20) Text("Escena larga; requerirá varios clips de biblioteca")
    val readable = remember(input.uri) { mediaReadable(context, input.uri) }
    if (input.source != Source.BIBLIOTECA && !readable) Text("Vuelve a seleccionar el medio", color = Coral)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(enabled = enabled && index > 0, onClick = { move(-1) }) { Text("Subir") }
        TextButton(enabled = enabled && index < count - 1, onClick = { move(1) }) { Text("Bajar") }
        TextButton(enabled = enabled && count > 1, onClick = remove) { Text("Eliminar") }
    }
    OutlinedTextField(
        input.scene.title, { update(input.copy(scene = input.scene.copy(title = it.take(60)))) },
        label = { Text("Título opcional") }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        input.scene.say, { update(input.copy(scene = input.scene.copy(say = it.take(400)))) },
        label = { Text("Narración") }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        input.scene.sub, { update(input.copy(scene = input.scene.copy(sub = it.take(80)))) },
        label = { Text("Subtítulo") }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
    )
    Choice("Fuente", Source.entries.map { it.label }, input.source.label, enabled) { label ->
        update(input.copy(source = Source.entries.first { it.label == label }, uri = null, generatedPrompt = null, generatedSeed = null))
    }
    if (input.source == Source.BIBLIOTECA) {
        OutlinedTextField(input.search, {
            update(input.copy(search = it.take(200), searchTerms = emptyMap(), scene = input.scene.copy(
                query = Query(listOf(it.take(80)), listOf(it.take(80))), prompt = it.take(200),
            )))
        }, label = { Text("Buscar clip") }, enabled = enabled, modifier = Modifier.fillMaxWidth())
        var avoidText by rememberSaveable(input.scene.id) { mutableStateOf(input.scene.avoid.joinToString(", ")) }
        OutlinedTextField(avoidText, { value ->
            avoidText = value.take(1000)
            update(input.copy(scene = input.scene.copy(avoid = avoidText.split(',')
                .map(String::trim).filter(String::isNotBlank).distinct())))
        }, label = { Text("Evitar") }, supportingText = { Text("Frases separadas por coma") },
            enabled = enabled, modifier = Modifier.fillMaxWidth())
    } else {
        OutlinedButton(enabled = enabled, onClick = {
            val type = if (input.source == Source.FOTO) ActivityResultContracts.PickVisualMedia.ImageOnly
                else ActivityResultContracts.PickVisualMedia.VideoOnly
            picker.launch(PickVisualMediaRequest(type))
        }) { Text(if (input.uri == null) "Seleccionar medio" else "Cambiar medio seleccionado") }
        if (input.source == Source.VIDEO) {
            OutlinedTextField(input.start, { update(input.copy(start = it)) },
                label = { Text("Segundo inicial") }, enabled = enabled, modifier = Modifier.fillMaxWidth())
        } else {
            Choice("Movimiento", Motion.modes, input.motion, enabled) { update(input.copy(motion = it)) }
            Choice("Encuadre", listOf("cover", "contain"), input.framing, enabled) { update(input.copy(framing = it)) }
        }
    }
}

internal fun validateCreateRequest(context: Context, draft: Request, inputs: List<Input>) {
    draft.script()
    require(AppVideo.estimate(draft.rawScript()).sum() <= AppVideo.MAX_SECONDS) { "Supera 30 minutos. Acorta el guion." }
    require(inputs.all {
        if (it.source == Source.BIBLIOTECA) it.search.isNotBlank()
        else mediaReadable(context, it.uri)
    }) { "Completa las fuentes; vuelve a seleccionar los medios sin permiso" }
}

@Composable
private fun CreateStart(
    settings: DraftSettings, motor: ScriptEngine, count: Int, total: Double, enabled: Boolean,
    topic: String, changeTopic: (String) -> Unit, duration: String, changeDuration: (String) -> Unit,
    saveSettings: (DraftSettings) -> Unit, more: () -> Unit, edit: () -> Unit,
    generate: (Boolean, Boolean) -> Unit, openSettings: () -> Unit,
) {
    val manual = motor == ScriptEngine.MANUAL
    val durations = listOf("30 s", "1 min", "2 min", "3 min", "5 min") +
        if (motor == ScriptEngine.NANO) emptyList() else listOf("10 min", "15 min", "30 min")
    LaunchedEffect(motor, duration) { if (duration !in durations) changeDuration("5 min") }
    val ready = enabled && topic.isNotBlank()
    val label = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ClipMark(Modifier.size(32.dp))
                    Text("clipoteca", Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                    IconButton(onClick = more) { ClipIcon("Más", "Más opciones del guion") }
                }
                Text("¿De qué quieres tu video?", style = MaterialTheme.typography.displaySmall)
                OutlinedTextField(topic, { changeTopic(it.take(1000)) }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Una idea, un tema o tu propio texto") }, minLines = 4, maxLines = 10,
                    enabled = enabled, shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Tinta,
                        unfocusedContainerColor = Tinta, focusedBorderColor = Marco, unfocusedBorderColor = Marco))
                Text("Duración", color = Bruma, style = label)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    durations.forEach { value -> ChoiceChip(value, duration == value, enabled) { changeDuration(value) } }
                }
                Text("Formato", color = Bruma, style = label)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Vertical" to "9:16", "Horizontal" to "16:9", "Cuadrado" to "1:1").forEach { (name, aspect) ->
                        ChoiceChip(name, settings.aspect == aspect, enabled) { saveSettings(settings.copy(aspect = aspect)) }
                    }
                }
                Column {
                    Text(when (motor) {
                        ScriptEngine.NANO -> "El guion se escribe en este teléfono, con Gemini Nano."
                        ScriptEngine.MANUAL -> "Falta elegir quién escribe el guion."
                        else -> "El guion se escribe con ${motor.label}."
                    }, color = Bruma)
                    TextButton(onClick = { generate(false, false) }, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = Menta)) { Text("Cambiar") }
                }
                if (count > 0) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = edit),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Tu guion · $count escenas · ${clockTime(total)}", Modifier.weight(1f))
                    Text("Editar", color = Menta)
                }
                Text("La app es gratis, sin cuenta y sin marca de agua.", color = Bruma, style = MaterialTheme.typography.bodySmall)
            }
            Surface(color = TintaAlta) {
                Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Without an engine there is nothing to type first: both ways out stay open.
                    PrimaryAction(if (manual) "Elegir en Ajustes" else "Crear video", if (manual) true else ready,
                        onClick = { if (manual) openSettings() else generate(true, true) }, modifier = Modifier.fillMaxWidth())
                    TextButton(enabled = manual || ready, onClick = { if (manual) edit() else generate(true, false) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Menta)) {
                        Text(if (manual) "Escribir el guion a mano" else "Ver el guion antes")
                    }
                }
            }
        }
    }
}
