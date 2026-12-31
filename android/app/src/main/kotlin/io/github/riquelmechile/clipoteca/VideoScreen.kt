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
import androidx.compose.foundation.text.selection.SelectionContainer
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
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.serialization.json.*
import java.util.Locale

import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File

@Composable
internal fun VideoScreen(
    state: RenderState, inputs: List<Input>, settings: DraftSettings, engines: EngineSettings,
    canRender: Boolean, wide: Boolean, saveInputs: (List<Input>) -> Unit,
    launch: (Request) -> Unit, notice: (String) -> Unit, goToScript: () -> Unit, goToModels: () -> Unit,
) {
    val context = LocalContext.current
    var technical by rememberSaveable { mutableStateOf(false) }
    var showWarnings by rememberSaveable(state.movie?.toString()) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScreenTitle(if (state.running) "Creando video" else if (state.movie != null) "Video listo" else "Video")
        state.error?.let { SelectionContainer { Text(it, color = Coral) } }
        if (state.running) {
            ClipMark(Modifier.size(96.dp).align(Alignment.CenterHorizontally), armando = true)
            Text("${(state.progress * 100).toInt()} %", style = MaterialTheme.typography.displaySmall)
            Text(state.stage.replace(" · ", ", "))
            val stages = listOf("Voz", "Clips", "Montaje", "Guardar")
            val index = when {
                state.progress >= .98f -> 3
                state.progress >= .77f -> 2
                state.progress >= .43f -> 1
                else -> 0
            }
            stages.forEachIndexed { i, name ->
                Text(
                    if (i < index) "$name, listo" else if (i == index) "$name, en curso" else "$name, pendiente",
                    color = if (i == index) Menta else Bruma, style = MaterialTheme.typography.titleMedium,
                )
            }
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth(), color = Menta)
            SecondaryAction(onClick = {
                context.startService(Intent(context, RenderService::class.java).setAction("cancel"))
            }) { Text("Cancelar") }
            return@Column
        }
        if (state.movie == null && state.benchmark == null) {
            ClipMark(Modifier.size(64.dp).align(Alignment.CenterHorizontally))
            Text("Todavía no hay un video")
            PrimaryAction("Crear uno", canRender, goToScript, Modifier.fillMaxWidth())
            return@Column
        }
        val info: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.benchmark?.let { benchmark ->
                    Text("Medición de voz", style = MaterialTheme.typography.titleLarge)
                    Text("F1, español, velocidad 1,2")
                    Text("Estado térmico: ${benchmark.thermalStart ?: "N/D"} → ${benchmark.thermalEnd ?: "N/D"}")
                    benchmark.rows.forEach { VoiceRow(it) }
                    SecondaryAction(onClick = {
                        try { shareJson(context, benchmarkJson(benchmark)) }
                        catch (_: Exception) { notice("No se pudo compartir la medición") }
                    }) { Text("Compartir medición de voz") }
                }
                state.measurement?.let { m ->
                    Text(RenderStore.lastRequest?.settings?.title ?: settings.title,
                        style = MaterialTheme.typography.titleLarge)
                    Text("${clockTime(m.duration)}, ${m.aspect}, ${uiDecimal(m.bytes / 1048576.0)} MiB")
                    Text("Guardado en Películas, carpeta Clipoteca", color = Bruma)
                    if (m.credits.any { it.generatedPrompt != null }) Text(GENERATED_NOTICE, color = Ambar)
                    if (m.quality.isNotEmpty()) {
                        Text("Control de calidad: ${m.quality.count { it.passed }} de ${m.quality.size}",
                            color = Bruma)
                    }
                    state.movie?.let { movie ->
                        PublishPanel(movie, m, engines, { text ->
                            RenderStore.state.value = RenderStore.state.value.copy(
                                measurement = m.copy(description = text))
                            context.getSharedPreferences("publication", Context.MODE_PRIVATE).edit()
                                .putString(movie.toString(), text).apply()
                        }, notice)
                        val last = RenderStore.lastRequest
                        if (m.musicEnabled && m.musicKind == "compuesta" && last != null) {
                            SecondaryAction(enabled = canRender && last.inputs == inputs && last.settings == settings,
                                onClick = {
                                    val next = last.settings.copy(musicSeed = last.settings.musicSeed + 1)
                                    RenderStore.settings.value = next
                                    RenderStore.save(context)
                                    launch(last.copy(settings = next, replaceScene = ""))
                                }) { Text("Otra música") }
                        }
                        ScenesPanel(movie, m.scenes, canRender && last != null, own = { scene, uri ->
                            if (last == null || last.inputs != inputs || last.settings != settings) {
                                notice("El guion cambió. Crea el video del borrador antes de cambiar un medio.")
                            } else {
                                val type = context.contentResolver.getType(uri)
                                if (type?.startsWith("image/") != true && type?.startsWith("video/") != true) {
                                    notice("No se reconoce la foto o video")
                                } else {
                                    runCatching {
                                        context.contentResolver.takePersistableUriPermission(
                                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    val source = if (type.startsWith("image/")) Source.FOTO else Source.VIDEO
                                    val next = inputs.map { input ->
                                        if (input.scene.id == scene.id) input.copy(source = source, uri = uri,
                                            start = "0", excluded = emptySet(), generatedPrompt = null, generatedSeed = null) else input
                                    }
                                    saveInputs(next)
                                    launch(last.copy(inputs = next, replaceScene = scene.id))
                                }
                            }
                        }, goToModels = goToModels, generated = { scene, result ->
                            val current = RenderStore.lastRequest
                            if (result.request.sourceMovie != movie.toString() || current == null || current != last || current.inputs != RenderStore.inputs.value ||
                                current.settings != RenderStore.settings.value || !canRender) {
                                notice("El guion cambió. Crea el video del borrador antes de cambiar un medio.")
                            } else {
                                try {
                                    val uri = result.uri(context)
                                    val next = inputs.map { input ->
                                        if (input.scene.id == scene.id) input.copy(
                                            source = if (result.request.video) Source.VIDEO else Source.FOTO,
                                            uri = uri, start = "0", excluded = emptySet(),
                                            generatedPrompt = result.request.prompt, generatedSeed = result.request.seed) else input
                                    }
                                    saveInputs(next)
                                    GeneratorStore.discard()
                                    launch(current.copy(inputs = next, replaceScene = scene.id))
                                } catch (e: Exception) { notice(e.message ?: "No se pudo usar el medio") }
                            }
                        }) { scene ->
                            val original = last ?: return@ScenesPanel
                            if (original.inputs.map { it.copy(excluded = emptySet()) } !=
                                inputs.map { it.copy(excluded = emptySet()) } || original.settings != settings) {
                                notice("El guion cambió. Crea el video del borrador antes de cambiar un clip.")
                                return@ScenesPanel
                            }
                            val next = inputs.map { input ->
                                if (input.scene.id == scene.id) {
                                    if (input.source != Source.BIBLIOTECA) input.copy(source = Source.BIBLIOTECA,
                                        uri = null, excluded = emptySet(), generatedPrompt = null, generatedSeed = null, search = input.search.ifBlank {
                                            input.scene.title.ifBlank { "paisaje" }
                                        }) else input.copy(excluded = RenderReuse.discard(input.excluded, scene.clips))
                                } else input
                            }
                            saveInputs(next)
                            launch(original.copy(inputs = next, replaceScene = scene.id))
                        }
                    }
                    if (m.warnings.isNotEmpty()) {
                        val discarded = m.warnings.count { it.contains("se descartó un clip", ignoreCase = true) }
                        if (discarded > 0) Text("$discarded clips no sirvieron en este teléfono y se cambiaron por otros.", color = Bruma)
                        TextButton(onClick = { showWarnings = !showWarnings },
                            colors = ButtonDefaults.textButtonColors(contentColor = Bruma)) {
                            Text(if (showWarnings) "Ocultar avisos (${m.warnings.size})" else "Avisos (${m.warnings.size})")
                        }
                        if (showWarnings) m.warnings.forEach { Text(it, color = Bruma, style = MaterialTheme.typography.bodySmall) }
                    }
                    CreditsPanel(m.credits)
                    TextButton(onClick = { technical = !technical }) {
                        Text(if (technical) "Ocultar detalles técnicos" else "Detalles técnicos")
                    }
                    if (technical) {
                    Text("Medición",style=MaterialTheme.typography.titleLarge)
                    Text("Clips leídos en una pasada: ${m.singlePassClips} (${m.singlePassFallbacks} por el camino anterior)")
                    Text(m.model+"; Android "+m.android)
                    Text("RAM: "+uiDecimal(m.ramBytes/1073741824.0)+" GiB")
                    Text("Estado térmico: "+(m.thermalStart?.toString()?:"N/D")+" → "+(m.thermalEnd?.toString()?:"N/D"))
                    Text("MP4: "+uiDecimal(m.bytes/1048576.0)+" MiB")
                    Text("${m.aspect}; ${m.sceneCount} escenas; ${uiDecimal(m.duration)} s")
                    if (m.duration > 0) {
                        Text("Tasa: ${uiDecimal(m.bytes * 8.0 / m.duration / 1e6)} Mbps")
                        Text("Trabajo/video: ${uiDecimal((m.seconds["total"] ?: 0.0) / m.duration)} s/s")
                    }
                    Text("Escenas con clips reutilizados: ${m.reusedScenes}")
                    if (m.thermalStages.values.any { it >= PowerManager.THERMAL_STATUS_SEVERE }) {
                        Text("Temperatura severa durante el render", color = Bruma)
                    }
                    Text("Motor de guion: " + m.scriptEngine)
                    if (ScriptDiagnostic.last.isNotBlank()) SecondaryAction(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Diagnóstico del guion", ScriptDiagnostic.last))
                        notice("Diagnóstico del guion copiado")
                    }) { Text("Copiar diagnóstico del guion") }
                    Text("Motor de voz: " + m.voice)
                    val mood = when (m.musicGenre) {
                        "ambient" -> "Ambiental"; "lofi" -> "Tranquila"; "epic" -> "Épica"; else -> "Animada"
                    }
                    val volume = when (m.musicVolume) { 0.35 -> "Suave"; 0.8 -> "Fuerte"; else -> "Normal" }
                    Text(if (m.musicEnabled) "Música: ${m.musicKind} · $mood · ${m.musicBpm} BPM · $volume"
                        else "Música: no")
                    if (m.musicEnabled) {
                        Text("Tonalidad: ${m.musicKey} ${m.musicMode} · Tempo: ${m.musicTempo}")
                        Text("Semilla: ${m.musicSeed}")
                    }
                    Text("Ganancia de voz: ${uiDecimal(m.voiceGainDb)} dB")
                    Text("Voz: ${m.voiceSynthesized} sintetizadas, ${m.voiceCacheHits} en caché")
                    Text("Silencio recortado: ${uiDecimal(m.voiceTrimmedSeconds)} s")
                    Text("Subtítulos: " + m.alignedLines + " con tiempos reales, " +
                        m.weightedLines + " por letras, " + m.retriedLines + " repetidas")
                    m.warnings.filter { it.startsWith("Voz:") || it.contains("subtítulos sin tiempos reales") }
                        .forEach { Text(it) }
                    m.warnings.filter { it.startsWith("Mezcla:") }.forEach {
                        Text(it, color = Bruma)
                    }
                    Text("LUFS: "+(m.lufs?.let{uiDecimal(it)}?:"N/D (silencio)")+"; dBTP: "+(m.peakDb?.let{uiDecimal(it)}?:"N/D"))
                    m.seconds.forEach{(label,value)->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label); Text(uiDecimal(value) + " s")
                        }
                        HorizontalDivider()
                    }
                    m.quality.forEach { gate ->
                        Text((if (gate.passed) "Aprobado: " else "No aprobado: ") + gate.name + " · " + gate.detail,
                            color = if (gate.passed) Bruma else MaterialTheme.colorScheme.error)
                    }
                    m.scenes.forEach { scene ->
                        Text(scene.title.ifBlank { scene.id }, style = MaterialTheme.typography.titleMedium)
                        scene.terms.forEach { (lang, terms) -> Text("$lang: ${terms.joinToString(", ")}") }
                        Text("Candidatos: ${scene.candidatesSeen}; rechazados por texto: ${scene.rejectedByText}")
                        Text("Encontrado por: ${scene.foundBy.ifBlank { "N/D" }}")
                        Text("Descartados por evitar: " + scene.rejectedByAvoid)
                        if (scene.relatedTermsUsed.isNotEmpty()) {
                            Text("Términos relacionados: " + scene.relatedTermsUsed.joinToString(", "))
                        }
                        if (scene.visualMs > 0 || scene.rejectedVisual > 0) {
                            Text("Revisión visual: ${scene.rejectedVisual} descartes; ${scene.visualMs} ms")
                        }
                        scene.clips.forEach { clip ->
                            clip.visual?.let { visual ->
                                Text("Parecido con la escena: " + uiDecimal(visual.sim) +
                                    " · probabilidad " + uiDecimal(visual.prob) + " · ${visual.frames} cuadros" +
                                    " · inicio ${visual.startMs?.let { "$it ms" } ?: "habitual"}")
                            }
                            clip.textScore?.let { score ->
                                Text("Puntaje: " + uiDecimal(score) + " · Coincide con: " +
                                    clip.matchedWords.joinToString(", ").ifBlank { "N/D" })
                            }
                        }
                        scene.attemptedSteps.forEach { Text(it) }
                        val samples = scene.inspections.sumOf { it.samples }
                        val unchecked = scene.inspections.count { !it.reviewed }
                        Text(if (samples == 0) "Imagen: sin revisar"
                            else "Imagen: $samples muestras; $unchecked sin revisar")
                        Text("Descartes: negro ${scene.rejectedBlack}; congelado ${scene.rejectedFrozen}; " +
                            "repetido ${scene.rejectedRepeated}")
                        scene.inspections.filter { it.bad }.forEach {
                            Text("Aviso: " + listOfNotNull(
                                "negro".takeIf { _ -> it.black }, "congelado".takeIf { _ -> it.frozen },
                                "repetido".takeIf { _ -> it.repeated }).joinToString(", "), color = Coral)
                        }
                    }
                    m.voiceTimings.forEach { VoiceRow(it) }
                    SecondaryAction(onClick = {
                        try { share(context, m) } catch (_: Exception) { notice("No se pudo compartir la medición") }
                    }) { Text("Compartir medición") }
                    }
                }
            }
        }
        if (wide) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) {
                    state.movie?.let { VideoPlayer(it, state.measurement?.aspect ?: settings.aspect) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { info() }
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                state.movie?.let { VideoPlayer(it, state.measurement?.aspect ?: settings.aspect) }
                info()
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayer(uri: Uri, aspect: String, loop: Boolean = false){
    val context=LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(uri)); if (loop) { repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE; playWhenReady = true }; prepare() }
    }
    DisposableEffect(player){onDispose{player.release()}}
    AndroidView(
        factory = { PlayerView(it).apply { this.player = player } }, update = { it.player = player },
        modifier = Modifier.widthIn(max = if (aspect == "9:16") 248.dp else 440.dp)
            .fillMaxWidth().aspectRatio(if (aspect == "9:16") 9f / 16 else if (aspect == "16:9") 16f / 9 else if (aspect == "16:10") 1.6f else 1f),
    )
}
@Composable
private fun VoiceRow(row: VoiceTiming) {
    Text(
        "${row.line}: ${row.steps} pasos / ${row.threads} hilos; " +
            "${uiDecimal(row.synthesisSeconds)} s síntesis / ${uiDecimal(row.audioSeconds)} s audio; RTF ${uiDecimal(row.rtf)}"
    )
    row.loadSeconds?.let { Text("Carga del motor: ${uiDecimal(it)} s") }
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
        put("music_enabled", m.musicEnabled)
        put("music_style", m.musicMood)
        put("music_bpm", m.musicBpm)
        put("music_volume", m.musicVolume)
        put("music_kind", m.musicKind)
        put("music_genre", m.musicGenre)
        put("music_seed", m.musicSeed)
        put("music_key", m.musicKey)
        put("music_mode", m.musicMode)
        put("music_tempo", m.musicTempo)
        put("voice_gain_db", m.voiceGainDb)
        put("voice_synthesized", m.voiceSynthesized)
        put("voice_cache_hits", m.voiceCacheHits)
        put("voice_trimmed_seconds", m.voiceTrimmedSeconds)
        put("aligned_lines", m.alignedLines)
        put("weighted_lines", m.weightedLines)
        put("retried_lines", m.retriedLines)
        put("single_pass_clips", m.singlePassClips)
        put("single_pass_fallbacks", m.singlePassFallbacks)
        putJsonArray("voice_warnings") {
            m.warnings.filter { it.startsWith("Voz:") || it.contains("subtítulos sin tiempos reales") }
                .forEach { add(it) }
        }
        put("script_engine", m.scriptEngine)
        putJsonArray("credits") {
            m.credits.forEach { add(Json.encodeToJsonElement(ClipCredit.serializer(), it)) }
        }
        putJsonArray("scenes") {
            m.scenes.forEach {
                add(Json { encodeDefaults = true }.encodeToJsonElement(SceneResult.serializer(), it))
            }
        }
        putJsonArray("quality") {
            m.quality.forEach { add(Json.encodeToJsonElement(QualityGate.serializer(), it)) }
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
