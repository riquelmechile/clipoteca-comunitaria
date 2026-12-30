package io.github.riquelmechile.clipoteca

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import io.github.riquelmechile.clipoteca.core.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.serialization.json.*
import java.io.File
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private var resumeCount by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RenderStore.initialize(applicationContext)
        UpdateStore.initialize(applicationContext)
        scheduleUpdateChecks(applicationContext)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { App(resumeCount) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeCount++
        UpdateStore.check(applicationContext, manual = false)
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(resumeCount: Int){
    val context=LocalContext.current
    val state by RenderStore.state.collectAsState()
    val inputs by RenderStore.inputs.collectAsState()
    val settings by RenderStore.settings.collectAsState()
    val update by UpdateStore.state.collectAsState()
    val canRender = !state.running && !update.busy
    var tab by remember { mutableStateOf("Guion") }
    var notice by remember { mutableStateOf(RenderStore.draftError) }
    var paste by remember { mutableStateOf<String?>(null) }
    val engines = remember { EngineSettings(context) }
    var voiceEngine by remember { mutableStateOf(engines.voiceDefault()) }
    var generate by remember { mutableStateOf(false) }
    val draft = Request(inputs, settings = settings, voiceEngine = voiceEngine.name)
    val estimated = AppVideo.estimate(draft.rawScript())
    val format = VideoFormat.of(settings.aspect)
    val available = AppVideo.availableSeconds(android.os.StatFs(context.cacheDir.path).availableBytes,
        format, !VoiceModel(context).ready() && voiceEngine != VoiceEngine.ELEVEN)
    fun saveInputs(next: List<Input>) {
        RenderStore.inputs.value = next
        RenderStore.save(context)
    }
    fun saveSettings(next: DraftSettings) {
        RenderStore.settings.value = next
        RenderStore.save(context)
    }
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var consent by remember { mutableStateOf<Request?>(null) }
    fun launch(request: Request) {
        if (RenderStore.state.value.running || UpdateStore.state.value.busy) return
        try {
            RenderStore.pending = request
            RenderStore.state.value = RenderStore.state.value.copy(stage = "Iniciando", running = true, error = null)
            ContextCompat.startForegroundService(context, Intent(context, RenderService::class.java))
            tab = "Render"
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: Exception) {
            RenderStore.pending = null
            RenderStore.state.value = RenderState("Sin iniciar")
            notice = e.message ?: "No se pudo iniciar"
        }
    }
    fun chooseVoice(request: Request) {
        if ((!request.benchmark && request.voiceEngine == "ELEVEN") || VoiceModel(context).ready()) {
            launch(request)
        } else consent = request
    }
    LaunchedEffect(tab, resumeCount) {
        if (tab == "Guion" && engines.scriptDefault() == ScriptEngine.NANO) NanoEngine.warmup()
    }
    LaunchedEffect(state.running, state.movie, state.benchmark) {
        if (state.running) tab = "Render"
        else if (state.movie != null || state.benchmark != null) tab = "Resultado"
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)){
        Text("Clipoteca", style = MaterialTheme.typography.headlineSmall)
        Text("Versión ${BuildConfig.VERSION_NAME}")
        Text(
            if (VoiceModel(context).ready()) "Prototipo local · Supertonic instalado"
            else "Prototipo local · voz disponible mediante descarga",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        UpdateCard(update, state.running)
        if (update.feed == null && tab != "Acerca de") {
            update.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (update.installing) Text("La app se cerrará sola. Te avisaremos cuando esté lista.")
        }
        PrimaryScrollableTabRow(selectedTabIndex=listOf("Guion","Motores","Render","Resultado","Acerca de").indexOf(tab), edgePadding = 0.dp){
            for(name in listOf("Guion","Motores","Render","Resultado","Acerca de"))Tab(selected=tab==name,onClick={tab=name},text={Text(name)})
        }
        Spacer(Modifier.height(12.dp))
        when(tab){
            "Motores" -> Box(Modifier.weight(1f)) {
                EnginesPanel(engines, canRender, resumeCount) { voiceEngine = engines.voiceDefault() }
            }
            "Guion" -> BoxWithConstraints(Modifier.weight(1f)) {
                val columns = if (maxWidth >= 1080.dp) 3 else if (maxWidth >= 720.dp) 2 else 1
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(settings.title, { saveSettings(settings.copy(title = it.take(120))) },
                                label = { Text("Título del video") }, enabled = canRender,
                                modifier = Modifier.fillMaxWidth())
                            Choice("Formato", VideoFormat.entries.map { it.aspect }, settings.aspect, canRender) {
                                saveSettings(settings.copy(aspect = it))
                            }
                            Choice("Motor de voz", VoiceEngine.entries.map { it.label },
                                voiceEngine.label, canRender) { label ->
                                voiceEngine = VoiceEngine.entries.first { it.label == label }
                            }
                            if (voiceEngine == VoiceEngine.ELEVEN) Text("Voz y modelo configurados en Motores.")
                            if (voiceEngine == VoiceEngine.LOCAL) Choice("Voz", listOf("M1","M2","M3","M4","M5","F1","F2","F3","F4","F5"),
                                settings.voice.voice, canRender) {
                                saveSettings(settings.copy(voice = settings.voice.copy(voice = it)))
                            }
                            if (voiceEngine == VoiceEngine.LOCAL) Text("Velocidad: " + String.format(Locale.ROOT, "%.1f", settings.voice.speed))
                            if (voiceEngine == VoiceEngine.LOCAL) Slider(settings.voice.speed.toFloat(), {
                                saveSettings(settings.copy(voice = settings.voice.copy(speed = it.toDouble().coerceIn(0.8, 1.5))))
                            }, valueRange = 0.8f..1.5f, steps = 6, enabled = canRender)
                            Text("Duración estimada: ${format(estimated.sum())} s · ${inputs.size} escenas")
                            Text("Con el espacio libre de este teléfono: hasta ${(available / 60).toInt()} min")
                            if (estimated.sum() > AppVideo.TESTED_SECONDS) {
                                Text("Sobre 5 minutos no está probado: puede tardar y calentar el teléfono")
                            }
                            if (estimated.sum() > AppVideo.MAX_SECONDS) {
                                Text("Supera 30 minutos. Acorta el guion.", color = MaterialTheme.colorScheme.error)
                            }
                            OutlinedButton(enabled = canRender, onClick = { generate = true }) {
                                Text("Crear con IA")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(enabled = canRender, onClick = { paste = "" }) { Text("Pegar guion") }
                                OutlinedButton(onClick = {
                                    try {
                                        val json = Json { encodeDefaults = true }
                                        val value = json.encodeToString(Script.serializer(), draft.script())
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                            as android.content.ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Guion Clipoteca", value))
                                    } catch (e: Exception) { notice = e.message ?: "Guion inválido" }
                                }) { Text("Copiar guion") }
                            }
                            OutlinedButton(enabled = canRender && inputs.size < AppVideo.MAX_SCENES,
                                onClick = { saveInputs(inputs + RenderStore.newInput()) }) { Text("Agregar escena") }
                        }
                    }
                    itemsIndexed(inputs, key = { _, input -> input.scene.id }) { i, input ->
                        SceneEditor(i, input, canRender, estimated[i], inputs.size,
                            move = { delta ->
                                val next = inputs.toMutableList()
                                val item = next.removeAt(i)
                                next.add(i + delta, item)
                                saveInputs(next)
                            },
                            remove = { saveInputs(inputs.filterIndexed { index, _ -> index != i }) }
                        ) { next ->
                            saveInputs(inputs.toMutableList().also { it[i] = next })
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            Button(enabled = canRender && estimated.sum() <= AppVideo.MAX_SECONDS, onClick = {
                                try {
                                    draft.script()
                                    require(inputs.all {
                                        if (it.source == Source.BIBLIOTECA) it.search.isNotBlank()
                                        else mediaReadable(context, it.uri)
                                    }) { "Completa las fuentes; vuelve a seleccionar los medios sin permiso" }
                                    chooseVoice(draft)
                                } catch (e: Exception) {
                                    notice = e.message ?: "No se pudo iniciar"
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Renderizar") }
                            OutlinedButton(enabled = canRender, onClick = {
                                chooseVoice(draft.copy(benchmark = true))
                            }) { Text("Medir voz") }
                        }
                    }
                }
            }
            "Render"->Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text(state.stage.ifBlank{"Sin render activo"},style=MaterialTheme.typography.titleLarge)
                LinearProgressIndicator(progress={state.progress},modifier=Modifier.fillMaxWidth())
                Text((state.progress*100).toInt().toString()+" % (etapas)")
                state.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Button(enabled=state.running,onClick={context.startService(Intent(context,RenderService::class.java).setAction("cancel"))}){Text("Cancelar")}
            }
            "Resultado"->Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                if (state.movie == null && state.benchmark == null) Text("Sin resultado todavía")
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.movie?.let{VideoPlayer(it)}
                state.benchmark?.let { benchmark ->
                    Text("Banco de voz · F1, español, velocidad 1,2", style = MaterialTheme.typography.titleLarge)
                    Text("Estado térmico: ${benchmark.thermalStart ?: "N/D"} → ${benchmark.thermalEnd ?: "N/D"}")
                    benchmark.rows.forEach { VoiceRow(it) }
                    Button(onClick = {
                        try { shareJson(context, benchmarkJson(benchmark)) }
                        catch (_: Exception) { notice = "No se pudo compartir la medición" }
                    }) { Text("Compartir medición de voz") }
                }
                state.measurement?.let{m->
                    Text("Medición",style=MaterialTheme.typography.titleLarge)
                    Text(m.model+" · Android "+m.android)
                    Text("RAM: "+format(m.ramBytes/1073741824.0)+" GiB")
                    Text("Estado térmico: "+(m.thermalStart?.toString()?:"N/D")+" → "+(m.thermalEnd?.toString()?:"N/D"))
                    Text("MP4: "+format(m.bytes/1048576.0)+" MiB")
                    Text("${m.aspect} · ${m.sceneCount} escenas · ${format(m.duration)} s")
                    if (m.duration > 0) {
                        Text("Tasa: ${format(m.bytes * 8.0 / m.duration / 1e6)} Mbps")
                        Text("Trabajo/video: ${format((m.seconds["total"] ?: 0.0) / m.duration)} s/s")
                    }
                    Text("Escenas con clips reutilizados: ${m.reusedScenes}")
                    if (m.thermalStages.values.any { it >= PowerManager.THERMAL_STATUS_SEVERE }) {
                        Text("Temperatura severa durante el render", color = MaterialTheme.colorScheme.error)
                    }
                    Text("Motor de guion: " + m.scriptEngine)
                    Text("Motor de voz: " + m.voice)
                    state.movie?.let { movie ->
                        PublishPanel(movie, m, engines, { text ->
                            RenderStore.state.value = RenderStore.state.value.copy(
                                measurement = m.copy(description = text))
                            context.getSharedPreferences("publication", Context.MODE_PRIVATE).edit()
                                .putString(movie.toString(), text).apply()
                        }, { notice = it })
                        val last = RenderStore.lastRequest
                        ScenesPanel(movie, m.scenes, canRender && last != null, own = { scene, uri ->
                            if (last == null || last.inputs != inputs || last.settings != settings) {
                                notice = "El guion cambió. Renderiza el borrador antes de cambiar un medio."
                            } else {
                                val type = context.contentResolver.getType(uri)
                                if (type?.startsWith("image/") != true && type?.startsWith("video/") != true) {
                                    notice = "No se reconoce la foto o video"
                                } else {
                                    runCatching {
                                        context.contentResolver.takePersistableUriPermission(
                                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    val source = if (type.startsWith("image/")) Source.FOTO else Source.VIDEO
                                    val next = inputs.map { input ->
                                        if (input.scene.id == scene.id) input.copy(source = source, uri = uri,
                                            start = "0", excluded = emptySet()) else input
                                    }
                                    saveInputs(next)
                                    launch(last.copy(inputs = next, replaceScene = scene.id))
                                }
                            }
                        }) { scene ->
                            val original = last ?: return@ScenesPanel
                            if (original.inputs.map { it.copy(excluded = emptySet()) } !=
                                inputs.map { it.copy(excluded = emptySet()) } || original.settings != settings) {
                                notice = "El guion cambió. Renderiza el borrador antes de cambiar un clip."
                                return@ScenesPanel
                            }
                            val next = inputs.map { input ->
                                if (input.scene.id == scene.id) {
                                    if (input.source != Source.BIBLIOTECA) input.copy(source = Source.BIBLIOTECA,
                                        uri = null, excluded = emptySet(), search = input.search.ifBlank {
                                            input.scene.title.ifBlank { "paisaje" }
                                        }) else input.copy(excluded = RenderReuse.discard(input.excluded, scene.clips))
                                } else input
                            }
                            saveInputs(next)
                            launch(original.copy(inputs = next, replaceScene = scene.id))
                        }
                    }
                    m.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                    CreditsPanel(m.credits)
                    Text("LUFS: "+(m.lufs?.let{format(it)}?:"N/D (silencio)")+" · dBTP: "+(m.peakDb?.let{format(it)}?:"N/D"))
                    m.seconds.forEach{(label,value)->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(label);Text(format(value)+" s")}
                        HorizontalDivider()
                    }
                    m.voiceTimings.forEach { VoiceRow(it) }
                    Button(onClick={try{share(context,m)}catch(e:Exception){notice="No se pudo compartir la medición"}}){Text("Compartir medición")}
                }
            }
            "Acerca de"->Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Clipoteca Comunitaria · MIT", style = MaterialTheme.typography.titleLarge)
                UpdateAbout(update)
                OutlinedButton(enabled = canRender, onClick = {
                    LastRenderCache.clear(context)
                    notice = "Caché borrada"
                }) { Text("Borrar caché") }
                Text("Kotlin, AndroidX Compose Material 3 y Media3: Apache-2.0. El prototipo no utiliza FFmpeg. sherpa-onnx 2.0.4 ejecuta la voz en el dispositivo.")
                Text("Supertonic 3 int8: OpenRAIL-M. Modelo descargado solo con consentimiento; no está incluido en el APK. El uso está sujeto a las restricciones de su licencia; no se considera una licencia MIT ni Apache.")
                Text("Licencia y restricciones completas del modelo: https://github.com/supertone-inc/supertonic/blob/main/LICENSE")
                Text(
                    "Los medios personales permanecen en el teléfono. La descarga inicial del modelo y la " +
                        "búsqueda y descarga de la biblioteca usan internet. La app consulta a GitHub si hay " +
                        "una versión nueva y la descarga de allí. Sin analítica. Los motores de nube envían " +
                        "el tema o narración al proveedor elegido con tu clave. Nano y Sin IA no envían el tema " +
                        "a un proveedor de guion; Supertonic sintetiza localmente. Si activas Pexels o Pixabay, " +
                        "los términos de búsqueda se envían a ese banco con tu clave."
                )
            }
        }
    }
    if (generate) GenerateDialog(engines, settings.aspect, inputs.isNotEmpty(), { generate = false }) { script, motor ->
        RenderStore.importScript(script)
        RenderStore.settings.value = RenderStore.settings.value.copy(scriptEngine = motor.label)
        RenderStore.save(context)
        generate = false
    }
    paste?.let { value ->
        AlertDialog(
            onDismissRequest = { paste = null },
            title = { Text("Pegar guion JSON") },
            text = { OutlinedTextField(value, { paste = it }, modifier = Modifier.fillMaxWidth(),
                minLines = 4, maxLines = 10) },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val script = Script.parseApp(value)
                        RenderStore.importScript(script)
                        RenderStore.save(context)
                        paste = null
                    } catch (e: Exception) {
                        notice = "No se pudo importar: " + (e.message ?: "JSON inválido").take(240)
                    }
                }) { Text("Importar") }
            },
            dismissButton = { TextButton(onClick = { paste = null }) { Text("Cancelar") } }
        )
    }
    consent?.let { request ->
        AlertDialog(
            onDismissRequest = { consent = null },
            title = { Text("Descargar voz local") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Supertonic 3 pesa unos 123 MiB. Se recomienda Wi-Fi. Su licencia OpenRAIL-M restringe ciertos usos.")
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MODEL_LICENSE)))
                    }) { Text("Leer licencia OpenRAIL-M") }
                    if (!request.benchmark) {
                        TextButton(onClick = {
                            consent = null
                            launch(request.copy(allowSilence = true))
                        }) { Text("Continuar sin voz (silencio)") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    consent = null
                    launch(request)
                }) { Text("Aceptar y descargar") }
            },
            dismissButton = { TextButton(onClick = { consent = null }) { Text("Cancelar") } }
        )
    }
    notice?.let{AlertDialog(onDismissRequest={notice=null},confirmButton={TextButton(onClick={notice=null}){Text("Cerrar")}},text={Text(it)})}
}
@Composable
private fun SceneEditor(
    index: Int, input: Input, enabled: Boolean, estimate: Double, count: Int,
    move: (Int) -> Unit, remove: () -> Unit, update: (Input) -> Unit
) {
    var expanded by remember(input.scene.id) { mutableStateOf(false) }
    val context=LocalContext.current
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()){uri->
        if(uri!=null){
            runCatching{context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
            update(input.copy(uri=uri))
        }
    }
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Escena ${index + 1} · ${format(estimate)} s", style = MaterialTheme.typography.titleMedium)
            Text(input.scene.title.ifBlank { "Sin título" })
            if (!expanded) Text(input.scene.say.take(90).ifBlank { "Sin narración" })
            if (input.excluded.isNotEmpty()) {
                TextButton(enabled = enabled, onClick = { update(input.copy(excluded = emptySet())) }) {
                    Text("${input.excluded.size} clips descartados · Restablecer")
                }
            }
            if (estimate > 20) Text("Escena larga; requerirá varios clips de biblioteca")
            val readable = remember(input.uri) { mediaReadable(context, input.uri) }
            if (input.source != Source.BIBLIOTECA && !readable) {
                Text("Vuelve a seleccionar el medio", color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Plegar" else "Editar") }
                TextButton(enabled = enabled && index > 0, onClick = { move(-1) }) { Text("↑") }
                TextButton(enabled = enabled && index < count - 1, onClick = { move(1) }) { Text("↓") }
                TextButton(enabled = enabled && count > 1, onClick = remove) { Text("Quitar") }
            }
            if (expanded) {
            OutlinedTextField(value=input.scene.title,onValueChange={update(input.copy(scene=input.scene.copy(title=it.take(60))))},label={Text("Título opcional")},enabled=enabled,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(value=input.scene.say,onValueChange={update(input.copy(scene=input.scene.copy(say=it.take(400))))},label={Text("Narración")},enabled=enabled,modifier=Modifier.fillMaxWidth())
            Choice("Fuente", Source.entries.map { it.label }, input.source.label, enabled) { label ->
                update(input.copy(source = Source.entries.first { it.label == label }, uri = null))
            }
            if(input.source==Source.BIBLIOTECA)OutlinedTextField(value=input.search,onValueChange={update(input.copy(search = it.take(200), scene = input.scene.copy(
                query = Query(listOf(it.take(80)), listOf(it.take(80))), prompt = it.take(200)
            )))},label={Text("Buscar clip")},enabled=enabled,modifier=Modifier.fillMaxWidth())
            else {
                OutlinedButton(enabled=enabled,onClick={
                    picker.launch(PickVisualMediaRequest(if(input.source==Source.FOTO)ActivityResultContracts.PickVisualMedia.ImageOnly else ActivityResultContracts.PickVisualMedia.VideoOnly))
                }){Text(if(input.uri==null)"Seleccionar medio" else "Cambiar medio seleccionado")}
                if(input.source==Source.VIDEO)OutlinedTextField(value=input.start,onValueChange={update(input.copy(start=it))},label={Text("Segundo inicial")},enabled=enabled,modifier=Modifier.fillMaxWidth())
                else {
                    Choice("Movimiento",Motion.modes,input.motion,enabled){update(input.copy(motion=it))}
                    Choice("Encuadre",listOf("cover","contain"),input.framing,enabled){update(input.copy(framing=it))}
                }
            }
        }
            }
    }
}

private fun mediaReadable(context: Context, uri: Uri?): Boolean = uri != null && runCatching {
    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
}.getOrDefault(false)

@Composable
internal fun Choice(label:String,values:List<String>,value:String,enabled:Boolean,onSelect:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    Box{
        OutlinedButton(enabled=enabled,onClick={open=true}){Text(label+": "+value)}
        DropdownMenu(expanded=open,onDismissRequest={open=false}){values.forEach{v->DropdownMenuItem(text={Text(v)},onClick={open=false;onSelect(v)})}}
    }
}
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(uri:Uri){
    val context=LocalContext.current
    val player=remember(uri){ExoPlayer.Builder(context).build().apply{setMediaItem(MediaItem.fromUri(uri));prepare()}}
    DisposableEffect(player){onDispose{player.release()}}
    AndroidView(factory={PlayerView(it).apply{this.player=player}},update={it.player=player},modifier=Modifier.fillMaxWidth().height(360.dp))
}
private fun format(value:Double)=String.format(Locale.ROOT,"%.3f",value)
@Composable
private fun VoiceRow(row: VoiceTiming) {
    Text(
        "${row.line}: ${row.steps} pasos / ${row.threads} hilos · " +
            "${format(row.synthesisSeconds)} s síntesis / ${format(row.audioSeconds)} s audio · RTF ${format(row.rtf)}"
    )
    row.loadSeconds?.let { Text("Carga del motor: ${format(it)} s") }
    if (row.thermalStart != null || row.thermalEnd != null) {
        Text("Térmico: ${row.thermalStart ?: "N/D"} → ${row.thermalEnd ?: "N/D"}")
    }
}

private fun voiceRows(rows: List<VoiceTiming>) = buildJsonArray {
    rows.forEach { row ->
        add(buildJsonObject {
            put("line", row.line)
            put("synthesis_seconds", row.synthesisSeconds)
            put("audio_seconds", row.audioSeconds)
            put("rtf", row.rtf)
            put("steps", row.steps)
            put("threads", row.threads)
            put("thermal_start", row.thermalStart?.let { JsonPrimitive(it) } ?: JsonNull)
            put("thermal_end", row.thermalEnd?.let { JsonPrimitive(it) } ?: JsonNull)
            put("load_seconds", row.loadSeconds?.let { JsonPrimitive(it) } ?: JsonNull)
        })
    }
}

private fun benchmarkJson(benchmark: VoiceBenchmark) = buildJsonObject {
    put("voice", "Supertonic 3 int8")
    put("speaker", "F1")
    put("language", "es")
    put("speed", 1.2)
    put("device_model", Build.MODEL)
    put("android", Build.VERSION.RELEASE)
    put("thermal_start", benchmark.thermalStart?.let { JsonPrimitive(it) } ?: JsonNull)
    put("thermal_end", benchmark.thermalEnd?.let { JsonPrimitive(it) } ?: JsonNull)
    put("voice_timings", voiceRows(benchmark.rows))
}

private fun share(context: Context, m: Measurement) {
    val data=buildJsonObject{
        put("stage_seconds",buildJsonObject{m.seconds.forEach{(key,v)->put(key,v)}})
        put("device_model", m.model)
        put("android", m.android)
        put("ram_bytes", m.ramBytes)
        put("thermal_start", m.thermalStart?.let { JsonPrimitive(it) } ?: JsonNull)
        put("thermal_end", m.thermalEnd?.let { JsonPrimitive(it) } ?: JsonNull)
        put("mp4_bytes", m.bytes)
        put("aspect", m.aspect)
        put("scene_count", m.sceneCount)
        put("duration_seconds", m.duration)
        if (m.duration > 0) {
            put("bitrate_bps", m.bytes * 8.0 / m.duration)
            put("work_seconds_per_video_second", (m.seconds["total"] ?: 0.0) / m.duration)
        }
        put("reused_scenes", m.reusedScenes)
        put("thermal_stages", buildJsonObject { m.thermalStages.forEach { (key, value) -> put(key, value) } })
        put("description", m.description)
        put("voice", m.voice)
        put("script_engine", m.scriptEngine)
        putJsonArray("credits") {
            m.credits.forEach { add(Json.encodeToJsonElement(ClipCredit.serializer(), it)) }
        }
        putJsonArray("scenes") {
            m.scenes.forEach { add(Json.encodeToJsonElement(SceneResult.serializer(), it)) }
        }
        putJsonArray("warnings") { m.warnings.forEach { add(JsonPrimitive(it)) } }
        put("lufs", m.lufs?.let { JsonPrimitive(it) } ?: JsonNull)
        put("peak_db", m.peakDb?.let { JsonPrimitive(it) } ?: JsonNull)
        put("voice_timings", voiceRows(m.voiceTimings))
    }
    shareJson(context, data)
}

private fun shareJson(context: Context, data: JsonObject) {
    val dir=File(context.cacheDir,"measurements").apply{mkdirs()}
    val file=File(dir,"timings.json").apply{writeText(data.toString())}
    val uri=FileProvider.getUriForFile(context,context.packageName+".files",file)
    val send=Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM,uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply{clipData=ClipData.newRawUri("timings.json",uri)}
    context.startActivity(Intent.createChooser(send,"Compartir medición"))
}
