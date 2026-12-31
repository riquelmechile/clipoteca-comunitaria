package io.github.riquelmechile.clipoteca

import android.app.ActivityManager
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.*
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.transformer.*
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.*
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.*

@androidx.annotation.OptIn(UnstableApi::class)
private class SceneOverlay(
    private val cut: Cut, aspect: String,
    private val beat: Double, private val last: Boolean, private val animated: Boolean,
) : CanvasOverlay(true) {
    private val layout = SceneComposition.layout(aspect)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val scrim = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, layout.height.toFloat(),
            intArrayOf(0x94000000.toInt(), 0x1F000000, 0, 0x1A000000, 0x8C000000.toInt()),
            floatArrayOf(0f, .34f, .5f, .66f, 1f), Shader.TileMode.CLAMP)
    }
    private data class Glyph(val text: String, val x: Float, val y: Float, val index: Int)
    private data class Lines(val glyphs: List<Glyph>, val height: Float)
    private data class Pill(
        val chunk: CaptionChunk, val glyphs: List<Glyph>, val size: Float,
        val left: Float, val right: Float, val bottom: Float,
    )

    private fun lines(text: String, size: Float, top: Float, gap: Float, leading: Float): Lines {
        paint.textSize = size
        val result = mutableListOf<Glyph>()
        val row = mutableListOf<Pair<String, Float>>()
        var used = 0f
        var line = 0
        fun flush() {
            if (row.isEmpty()) return
            var x = layout.left.toFloat() + if (layout.centered) (layout.blockWidth.toFloat() - used) / 2 else 0f
            val baseline = top + line * size * leading - paint.ascent()
            for ((word, width) in row) {
                result += Glyph(word, x + width / 2, baseline, result.size)
                x += width + gap
            }
            row.clear()
            used = 0f
            line++
        }
        for (word in SceneComposition.words(text)) {
            val width = paint.measureText(word)
            if (row.isNotEmpty() && used + gap + width > layout.blockWidth) flush()
            if (row.isNotEmpty()) used += gap
            row += word to width
            used += width
        }
        flush()
        return Lines(result, line * size * leading)
    }

    private fun fitMeasured(text: String, initial: Float): Float {
        paint.textSize = initial
        val widest = SceneComposition.words(text).maxOfOrNull { paint.measureText(it) } ?: 1f
        return min(initial, initial * layout.blockWidth.toFloat() / widest.coerceAtLeast(1f))
    }

    private val title: Lines
    private val sub: Lines
    private val titleSize: Float
    private val subSize: Float
    private val pills: List<Pill>

    init {
        val sizes = SceneComposition.titleSizes(cut.scene, layout)
        var ts = fitMeasured(cut.scene.title, sizes.title.toFloat())
        var ss = fitMeasured(cut.scene.sub, sizes.sub.toFloat())
        var tl: Lines
        var sl: Lines
        while (true) {
            tl = lines(cut.scene.title, ts, layout.top.toFloat(), ts * .48f, 1.1f)
            sl = lines(cut.scene.sub, ss, layout.top.toFloat() + tl.height + ss * .6f, ss * .25f, 1.2f)
            if (tl.height + sl.height + ss * .6f <= layout.titleZoneHeight || min(ts, ss) <= 1f) break
            if (ts >= ss) ts-- else ss--
        }
        title = tl
        sub = sl
        titleSize = ts
        subSize = ss
        pills = SceneComposition.captionChunks(cut.words, cut.length, layout).map { chunk ->
            var size = chunk.font.toFloat()
            paint.textSize = size
            fun width(): Float {
                val widths = chunk.words.map { paint.measureText(it.text) }
                return widths.sum() * 1.08f +
                    size * (.4f * widths.size + .74f)
            }
            size *= min(1f, (layout.capWidth.toFloat() - 6f) / width().coerceAtLeast(1f))
            paint.textSize = size
            val center = (layout.capLeft + layout.capWidth / 2).toFloat()
            val half = width() / 2
            var x = center - half + size * .37f
            val baseline = layout.capTop.toFloat() + size * .23f - paint.ascent()
            val glyphs = chunk.words.mapIndexed { i, word ->
                val advance = paint.measureText(word.text)
                val glyph = Glyph(word.text, x + size * .2f + advance * .54f, baseline, i)
                x += advance * 1.08f + size * .4f
                glyph
            }
            // Reserve room for every word's possible scale; use the actual positions for the pill.
            val right = x + size * .37f
            val shift = center - (center - half + right) / 2
            Pill(chunk, glyphs.map { it.copy(x = it.x + shift) }, size,
                center - half + shift, right + shift, baseline + paint.descent() + size * .23f)
        }
    }

    private fun alpha(value: Double) = (255 * value.coerceIn(0.0, 1.0)).roundToInt()

    private fun drawGlyph(canvas: Canvas, glyph: Glyph, size: Float, scale: Double, dy: Double, opacity: Double) {
        if (opacity <= 0 || scale <= 0) return
        paint.textSize = size
        paint.color = Color.WHITE
        paint.alpha = alpha(opacity)
        val y = glyph.y + dy.toFloat()
        val pivot = y + (paint.ascent() + paint.descent()) / 2
        canvas.save()
        canvas.scale(scale.toFloat(), scale.toFloat(), glyph.x, pivot)
        paint.setShadowLayer(26f, 0f, 0f, Color.argb(alpha(opacity * .55), 0, 0, 0))
        canvas.drawText(glyph.text, glyph.x, y, paint)
        paint.setShadowLayer(0.1f, 0f, 4f, Color.argb(alpha(opacity * .45), 0, 0, 0))
        canvas.drawText(glyph.text, glyph.x, y, paint)
        paint.clearShadowLayer()
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        // Media3 hands the effects of every item in a sequence the time of the whole video, not of
        // the item: each item's frames are offset by the items before it (VideoEncoderGraphInput).
        // Counting from zero here left every scene after the first without title or captions.
        val t = presentationTimeUs / 1e6 - cut.start
        canvas.save()
        canvas.scale(canvas.width / layout.width.toFloat(), canvas.height / layout.height.toFloat())
        canvas.drawRect(0f, 0f, layout.width.toFloat(), layout.height.toFloat(), scrim)
        val exit = if (animated) SceneComposition.exitProgress(t, cut.length, last) else 0.0
        canvas.save()
        canvas.clipRect(0f, 0f, layout.width.toFloat(), (layout.top + layout.titleZoneHeight).toFloat())
        for (glyph in title.glyphs) {
            val p = if (animated) SceneComposition.wordProgress(t, glyph.index, beat) else 1.0
            drawGlyph(canvas, glyph, titleSize, p, 60 * (1 - p) - 40 * exit, p.coerceIn(0.0, 1.0) * (1 - exit))
        }
        val p = if (animated) SceneComposition.subProgress(t, beat, cut.length) else 1.0
        for (glyph in sub.glyphs) {
            drawGlyph(canvas, glyph, subSize, 1.0, 40 * (1 - p) - 40 * exit, p * (1 - exit))
        }
        canvas.restore()
        for (pill in pills) {
            if (t < pill.chunk.start || t >= pill.chunk.end) continue
            val progress = SceneComposition.pillProgress(t, pill.chunk.start)
            val scale = .85 + .15 * progress
            val top = layout.capTop.toFloat()
            canvas.save()
            canvas.scale(scale.toFloat(), scale.toFloat(), (pill.left + pill.right) / 2, (top + pill.bottom) / 2)
            paint.color = Color.argb(alpha(.82 * progress), 20, 16, 32)
            val radius = pill.size * .47f
            canvas.drawRoundRect(pill.left, top, pill.right, pill.bottom, radius, radius, paint)
            paint.textSize = pill.size
            for (glyph in pill.glyphs) {
                val word = pill.chunk.words[glyph.index]
                val active = t >= word.start && t < min(word.end, pill.chunk.end - .01)
                paint.color = if (active) Color.rgb(255, 210, 63) else Color.WHITE
                paint.alpha = alpha(progress)
                canvas.save()
                if (active) canvas.scale(1.08f, 1.08f, glyph.x, glyph.y + (paint.ascent() + paint.descent()) / 2)
                canvas.drawText(glyph.text, glyph.x, glyph.y, paint)
                canvas.restore()
            }
            canvas.restore()
        }
        canvas.restore()
    }
}
internal class RenderFailure(message: String, cause: Throwable) : Exception(message, cause)

/** Class, export error code and message of a failure and of its first causes, for the user to report. */
@androidx.annotation.OptIn(UnstableApi::class)
/** Whether [error] is Media3 refusing to cut a file that has no seek index anywhere but at its start. */
internal fun notSeekableToStart(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(8).any {
        it is ClippingMediaSource.IllegalClippingException &&
            it.reason == ClippingMediaSource.IllegalClippingException.REASON_NOT_SEEKABLE_TO_START
    }

/**
 * Where the file really ends, in ms from the start of the segment, when [error] is Media3 finding
 * a file shorter than the [askedMs] asked of it; null for any other failure.
 */
internal fun endsEarlyAt(error: Throwable, askedMs: Long): Long? =
    generateSequence(error) { it.cause }.take(8)
        .firstNotNullOfOrNull { RenderReuse.lengthAfterDurationChange(it.message, askedMs) }

internal fun failureDetail(error: Throwable): String {
    val parts = mutableListOf<String>()
    var current: Throwable? = error
    while (current != null && parts.size < 4) {
        val code = (current as? ExportException)?.let { " ${it.errorCodeName} (${it.errorCode})" }.orEmpty()
        val text = current.message?.trim().orEmpty().take(if (parts.isEmpty()) 240 else 160)
        parts += current.javaClass.simpleName + code + if (text.isEmpty()) "" else ": $text"
        current = current.cause
    }
    return parts.joinToString(" ← ")
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class Renderer(private val context:Context,private val stage:(String,Float)->Unit) {
    private val clock=Timings()
    private val power=requireNotNull(context.getSystemService(PowerManager::class.java))
    private fun thermal():Int?=if(Build.VERSION.SDK_INT>=29)power.currentThermalStatus else null
    suspend fun run(req:Request):Pair<Uri,Measurement> {
        val dir=File(context.cacheDir,"render-"+UUID.randomUUID()).apply{mkdirs()}
        val initial=thermal()
        val visualReviewer = VisualReviewer(context)
        try {
            val script = req.script()
            val cacheKey = renderKey(req, context)
            val visualKey = visualAudioKey(req, context)
            val cached = LastRenderCache.find(context, visualKey, req.replaceScene != null)
            val visuals = visualKeys(req, visualReviewer.enabled)
            val format = VideoFormat.of(script.aspect)
            val model = VoiceModel(context)
            val estimated = AppVideo.estimate(script).sum()
            require(estimated <= AppVideo.MAX_SECONDS) { "Duración estimada superior a 30 minutos" }
            val initialSpace = StatFs(dir.path).availableBytes
            val modelMissing = !model.ready() && !req.allowSilence && req.voiceEngine != "ELEVEN"
            fun space(seconds: Double) {
                val missing = AppVideo.requiredBytes(seconds, format, modelMissing) - initialSpace
                require(missing <= 0) {
                    "Espacio insuficiente: faltan ${(missing + 1048575) / 1048576} MiB"
                }
            }
            space(estimated)
            val timings = mutableListOf<VoiceTiming>()
            val thermalStages = linkedMapOf<String, Int>()
            var hot = false
            fun progress(label: String, fraction: Float) {
                stage(if (hot) "$label · Temperatura severa" else label, fraction)
            }
            fun end(label: String, begin: Long) {
                clock.end(label, begin)
                thermal()?.let {
                    thermalStages[label] = max(thermalStages[label] ?: 0, it)
                    if (it >= PowerManager.THERMAL_STATUS_SEVERE) hot = true
                }
            }
            suspend fun coolBetweenScenes(fraction: Float) {
                if ((thermal() ?: 0) < PowerManager.THERMAL_STATUS_SEVERE) return
                val begin = clock.begin()
                val deadline = SystemClock.elapsedRealtime() + 180_000
                while ((thermal() ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE &&
                    SystemClock.elapsedRealtime() < deadline) {
                    stage("Pausa por temperatura severa · hasta 3 minutos", fraction)
                    delay(1000)
                }
                end("pausa_termica", begin)
                hot = (thermal() ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE
            }
            suspend fun prepareAudio(): CachedAudio {
            val engine = if (req.voiceEngine == "ELEVEN") "ELEVEN"
                else if (req.allowSilence && !model.ready()) "SILENCE" else "LOCAL"
            val settings = EngineSettings(context)
            val identity = if (engine == "ELEVEN") settings.get("ELEVEN", "model") else MODEL_SHA
            val selectedVoice = if (engine == "ELEVEN") settings.get("ELEVEN", "voice") else script.voice.voice
            val voiceLabel = when (engine) {
                "ELEVEN" -> "ElevenLabs"
                "SILENCE" -> "Silencio (sin TTS)"
                else -> "Supertonic 3 int8 (local)"
            }
            var voice: MotorVoz? = null
            suspend fun motor(): MotorVoz {
                voice?.let { return it }
                val loadStart = clock.begin()
                val loaded = when (engine) {
                    "ELEVEN" -> ElevenVoice(settings)
                    "SILENCE" -> SilenceVoice()
                    else -> {
                        val paths = model.ensure { label, fraction -> progress(label, 0.02f + fraction * 0.13f) }
                        progress("Cargando modelo de voz", 0.15f)
                        withContext(Dispatchers.Default) { SupertonicVoice(paths, 2) }
                    }
                }
                voice = loaded
                end("carga_modelo_voz", loadStart)
                return loaded
            }
            val exact = engine == "LOCAL" && exactCaptions(settings)
            val alignerModel = AlignerModel(context)
            val canAlign = exact && alignerModel.ready(script.language)
            var aligner: com.k2fsa.sherpa.onnx.ForcedAligner? = null
            var loadFailed = false
            var alignedLines = 0
            var weightedLines = 0
            var retriedLines = 0
            suspend fun aligned(spoken: String, value: TrimmedVoice): TrimmedVoice? {
                if (!canAlign || loadFailed || ForcedTiming.words(spoken).isEmpty()) return null
                val begin = clock.begin()
                return try {
                    val active = aligner ?: try {
                        alignerModel.open(script.language).also { aligner = it }
                    } catch (e: Throwable) {
                        loadFailed = true
                        throw e
                    }
                    currentCoroutineContext().ensureActive()
                    val words = alignWords(active, spoken, value.pcm)
                    currentCoroutineContext().ensureActive()
                    words?.let { value.copy(pcm = value.pcm.copy(words = it)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    currentCoroutineContext().ensureActive()
                    null
                } finally {
                    end("alineacion", begin)
                }
            }
            val voiceStart = clock.begin()
            data class Line(
                val file: File, val rate: Int, val count: Int, val seconds: Double, val words: List<Word>,
                val captions: List<Word>
            )
            val voiceMeter = VoiceGain()
            var synthesized = 0
            var cacheHits = 0
            var removedSeconds = 0.0
            val voiceWarnings = mutableListOf<String>()
            val lines = try {
                withContext(Dispatchers.Default) {
                    script.scenes.mapIndexed { i, scene ->
                        currentCoroutineContext().ensureActive()
                        val spoken = TextNorm.normalize(scene.say, script.voice.lexicon, "es")
                        val key = VoiceLineFormat.key(spoken.text, "es", selectedVoice, script.voice.speed,
                            8, engine, identity)
                        val legacy = VoiceLineFormat.key(spoken.text, "es", selectedVoice, script.voice.speed,
                            8, engine, identity, version = "1")
                        val retryKey = VoiceLineFormat.key(spoken.text, "es", selectedVoice,
                            script.voice.speed, 8, engine, identity, version = "2-alignment-retry")
                        val retryHit = if (canAlign) withContext(Dispatchers.IO) {
                            VoiceLineCache.get(context, retryKey)
                        } else null
                        val hit = retryHit ?: withContext(Dispatchers.IO) {
                            VoiceLineCache.get(context, key) ?: VoiceLineCache.get(context, legacy)
                        }
                        val label = "Voz · Escena " + (i + 1) + " de " + script.scenes.size
                        progress(label + if (hit != null) " (en caché)" else "",
                            0.16f + 0.13f * i / script.scenes.size)
                        var trimmed = if (hit != null) {
                            cacheHits++
                            hit
                        } else {
                            if (i > 0) coolBetweenScenes(0.16f + 0.13f * i / script.scenes.size)
                            val active = motor()
                            val begin = System.nanoTime()
                            val raw = active.synthesize(spoken.text, "es", script.voice.voice,
                                script.voice.speed, 8, 2)
                            val value = if (engine == "SILENCE") TrimmedVoice(raw, 0.0)
                                else VoiceProcessing.trim(raw)
                            require(value.pcm.samples.isNotEmpty()) {
                                "La voz de la escena " + (i + 1) + " salió en silencio"
                            }
                            val elapsed = (System.nanoTime() - begin) / 1e9
                            if (engine != "SILENCE") {
                                timings += VoiceTiming(scene.id, elapsed, value.pcm.seconds,
                                    elapsed / value.pcm.seconds, 8, 2)
                            }
                            synthesized++
                            withContext(Dispatchers.IO) { VoiceLineCache.put(context, key, value) }
                            value
                        }
                        if (canAlign && trimmed.pcm.words.isEmpty()) {
                            val real = aligned(spoken.text, trimmed)
                            if (real != null) {
                                trimmed = real
                                withContext(Dispatchers.IO) {
                                    VoiceLineCache.put(context, if (retryHit != null) retryKey else key, real)
                                }
                            } else if (hit == null && !loadFailed && ForcedTiming.words(spoken.text).isNotEmpty()) {
                                val begin = System.nanoTime()
                                try {
                                    val repeated = VoiceProcessing.trim(motor().synthesize(
                                        spoken.text, "es", script.voice.voice, script.voice.speed * .97, 8, 2))
                                    if (repeated.pcm.samples.isNotEmpty()) {
                                        val elapsed = (System.nanoTime() - begin) / 1e9
                                        timings += VoiceTiming(scene.id, elapsed, repeated.pcm.seconds,
                                            elapsed / repeated.pcm.seconds, 8, 2)
                                        retriedLines++
                                        trimmed = aligned(spoken.text, repeated) ?: repeated
                                        withContext(Dispatchers.IO) { VoiceLineCache.put(context, retryKey, trimmed) }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Keep the first valid audio if the retry itself fails.
                                }
                            }
                        }
                        val pcm = if (engine == "LOCAL" && !canAlign) trimmed.pcm.copy(words = emptyList())
                            else trimmed.pcm
                        removedSeconds += trimmed.removedSeconds
                        val caption = scene.caption ?: scene.say
                        val display = TextNorm.normalize(caption, script.voice.lexicon, "es")
                        val same = TextNorm.words(display.text) == TextNorm.words(spoken.text)
                        val mapped = if (same) display else SpokenText(spoken.text, emptyList(), emptyList())
                        val exactMapping = if (canAlign && pcm.words.isNotEmpty() && same)
                            ForcedTiming.mapping(mapped) else null
                        val realCaption = if (exactMapping != null)
                            VoiceProcessing.captions(caption, exactMapping, pcm, true) else null
                        val captionTiming = if (realCaption != null && !realCaption.warning) realCaption else
                            VoiceProcessing.captions(caption, mapped,
                                if (engine == "LOCAL") pcm.copy(words = emptyList()) else pcm, engine == "ELEVEN")
                        val hasReal = (realCaption != null && !realCaption.warning) ||
                            (engine == "ELEVEN" && pcm.words.isNotEmpty() && !captionTiming.warning)
                        if (hasReal) alignedLines++ else weightedLines++
                        if (exact && !hasReal) {
                            voiceWarnings += "Escena " + (i + 1) + ": subtítulos sin tiempos reales"
                        }
                        if (captionTiming.warning) {
                            voiceWarnings += "Voz: escena " + (i + 1) + ", correspondencia distinta; reparto parejo"
                        }
                        val file = File(dir, "line-$i.pcm")
                        DataOutputStream(file.outputStream().buffered()).use { out ->
                            pcm.samples.forEachIndexed { j, sample ->
                                if (j % 4096 == 0) currentCoroutineContext().ensureActive()
                                voiceMeter.add(sample)
                                out.writeFloat(sample)
                            }
                        }
                        Line(file, pcm.rate, pcm.samples.size, pcm.seconds,
                            if (engine == "LOCAL") emptyList() else pcm.words, captionTiming.words)
                    }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Default) {
                    try {
                        aligner?.release()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // An optional alignment engine must not abort rendering.
                    } finally {
                        (voice as? SupertonicVoice)?.close()
                    }
                }
            }
            end("voz", voiceStart)
            val cuts = Timeline.buildApp(script, lines.map { it.seconds }).mapIndexed { i, cut ->
                cut.copy(words = lines[i].captions.map {
                    it.copy(start = it.start + 0.3, end = it.end + 0.3)
                })
            }
            if (cached != null && cached.key == cacheKey && synthesized == 0 && retriedLines == 0) {
                withContext(Dispatchers.IO) { File(cached.dir, "voice.mp4").copyTo(File(dir, "voice.mp4")) }
                return cached.audio.copy(cuts = cuts, timings = emptyList(), synthesized = synthesized,
                    cacheHits = cacheHits, removedSeconds = removedSeconds, voiceWarnings = voiceWarnings.toList(),
                    voiceGainDb = 20 * log10(voiceMeter.gain()), alignedLines = alignedLines,
                    weightedLines = weightedLines, retriedLines = retriedLines)
            }
            val total = cuts.sumOf { it.length }
            space(total)
            val rate = 48000
            val raw = File(dir, "mixed.pcm")
            val normalized = File(dir, "normalized.pcm")
            val mixStart = clock.begin()
            val withMusic = req.settings.musicEnabled
            val voiceGain = voiceMeter.gain()
            val plan = if (withMusic && req.settings.musicKind == "compuesta") {
                val beat = 60.0 / script.music.bpm
                MusicComposer.compose(req.settings.effectiveGenre, script.music.bpm, req.effectiveSeed(),
                    cuts.mapIndexed { i, cut ->
                        ScoreScene((cut.length / beat).roundToInt(), cut.scene.type,
                            MusicComposer.voiceWindows(cut.voiceStart, lines[i].seconds,
                                cut.start + cut.length, lines[i].words))
                    })
            } else null
            progress(if (withMusic) "Música" else "Mezcla PCM", 0.30f)
            val levels = withContext(Dispatchers.IO) {
                val coroutine = currentCoroutineContext()
                val frameCount = (total * rate).roundToInt()
                val musicStart = clock.begin()
                val bed: MusicSource? = when {
                    plan != null -> MusicSynth(plan, { coroutine.ensureActive() }, frameCount)
                    withMusic -> MusicBed(script.music.mood, script.music.bpm, total,
                        cuts.map { it.start }, check = { coroutine.ensureActive() })
                    else -> null
                }
                if (bed != null) end("musica", musicStart)
                val mixer = MusicMixer(req.settings.musicVolume)
                val musicBlock = FloatArray(4096)
                progress(if (withMusic) "Música · Mezcla PCM" else "Mezcla PCM", 0.33f)
                DataOutputStream(raw.outputStream().buffered()).use { out ->
                    var position = 0
                    fun write(sample: Float) {
                        if (position >= frameCount) return
                        if (bed == null) {
                            out.writeFloat(sample)
                        } else {
                            val offset = position % musicBlock.size
                            if (offset == 0) {
                                coroutine.ensureActive()
                                val begin = clock.begin()
                                bed.fill(position, musicBlock, min(musicBlock.size, frameCount - position))
                                clock.end("musica", begin)
                            }
                            out.writeFloat(mixer.mix(sample, musicBlock[offset]))
                        }
                        position++
                    }
                    suspend fun silence(until: Int) {
                        while (position < min(until, frameCount)) {
                            if (position % 4096 == 0) currentCoroutineContext().ensureActive()
                            write(0f)
                        }
                    }
                    for ((i, line) in lines.withIndex()) {
                        silence((cuts[i].voiceStart * rate).roundToInt())
                        val samples = DataInputStream(line.file.inputStream().buffered()).use { input ->
                            FloatArray(line.count) { input.readFloat() }
                        }
                        val count = (line.seconds * rate).roundToInt()
                        for (j in 0 until min(count, frameCount - position)) {
                            if (j % 4096 == 0) currentCoroutineContext().ensureActive()
                            val src = j.toDouble() * line.rate / rate
                            val l = src.toInt().coerceIn(0, samples.lastIndex)
                            val r = min(l + 1, samples.lastIndex)
                            write(((samples[l] + (samples[r] - samples[l]) * (src - l)) * voiceGain).toFloat())
                        }
                        line.file.delete()
                    }
                    silence(frameCount)
                }
                Loudness.normalizeFile(raw, normalized, rate, target = -14.0,
                    ceiling = if (withMusic) -1.5 else -1.0, check = { coroutine.ensureActive() })
            }
            raw.delete()
            val wav = File(dir, "voice.wav")
            withContext(Dispatchers.IO) { writeWav(wav, normalized, rate, levels.scale) }
            normalized.delete()
            val level = levels.lufs.takeIf { it.isFinite() }
            val peak = levels.peak.takeIf { it > 0 }?.let { 20 * log10(it) }
            end("mezcla", mixStart)
            progress("Codificación AAC", 0.40f)
            val ac = clock.begin()
            val audio = File(dir, "voice.mp4")
            val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav)))
                .setRemoveVideo(true).build()
            export(Composition.Builder(listOf(EditedMediaItemSequence.withAudioFrom(listOf(audioItem))))
                .build(), audio, format)
            wav.delete()
            end("codificacion_audio", ac)
            return CachedAudio(cuts, voiceLabel, level, peak, timings.toList(),
                plan?.keyName.orEmpty(), plan?.mode.orEmpty(), plan?.tempo.orEmpty(), 20 * log10(voiceGain),
                synthesized, cacheHits, removedSeconds, voiceWarnings.toList(), alignedLines, weightedLines,
                retriedLines)
            }
            val audio = File(dir, "voice.mp4")
            val audioData = prepareAudio()
            val cuts = audioData.cuts.mapIndexed { index, cut -> cut.copy(scene = script.scenes[index]) }
            val total = cuts.sumOf { it.length }
            space(total)
            val used = mutableSetOf<String>()
            val images = cached?.scenes.orEmpty().filter { it.id != req.replaceScene }
                .associate { it.id to it.inspections }.toMutableMap()
            if (req.replaceScene != null && cached != null) {
                cached.scenes.filter { it.id != req.replaceScene }.forEach { prior ->
                    used.addAll(prior.clips.map { it.credit.key })
                }
            }
            val pool = ClipPool(context, EngineSettings(context), convertHls = { ts, mp4, fmt ->
                val edited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(ts)))
                    .setRemoveAudio(true).build()
                val sequence = EditedMediaItemSequence.withVideoFrom(listOf(edited))
                export(Composition.Builder(listOf(sequence)).build(), mp4, fmt, prepared = true)
            }, visualReviewer = visualReviewer) { source -> progress("Buscando en $source", 0.43f) }
            val credits = linkedMapOf<String, ClipCredit>()
            val unusable = mutableSetOf<String>()
            val video = mutableListOf<EditedMediaItem>()
            val sceneResults = mutableListOf<SceneResult>()
            val prepared = mutableListOf<CachedPart>()
            var reusedScenes = 0
            val spreadTerms = SearchTerms.spread(req.inputs.map(::searchTermsFor))
            for ((i, cut) in cuts.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (i > 0) coolBetweenScenes(0.43f + 0.33f * i / cuts.size)
                val input = req.inputs[i]
                pool.beginScene(input.scene.id == req.replaceScene)
                val terms = spreadTerms[i]
                var approximate = false
                val foundBy = linkedSetOf<String>()
                val image = input.source == Source.FOTO
                val lengthMs = (cut.length * 1000).roundToLong()
                var offsetMs = 0L
                var reused = false
                var failedPrepare: Exception? = null
                var failedCount = 0
                var previous: ResolvedClip? = null
                val sceneClips = mutableListOf<SceneClip>()
                val inspections = mutableListOf<ClipInspection>()
                val prior = cached?.scenes?.firstOrNull { it.id == input.scene.id }
                val priorParts = cached?.parts.orEmpty().filter { it.scene == input.scene.id }
                if (cached != null && prior != null && input.scene.id != req.replaceScene &&
                    cached.visualKeys[input.scene.id] == visuals[input.scene.id] &&
                    prior.durationMs == lengthMs && prior.startMs == (cut.start * 1000).roundToLong() &&
                    prior.clips.all { RenderReuse.allowed(it.credit, input.excluded) } &&
                    priorParts.isNotEmpty()) {
                    for (part in priorParts) {
                        val intermediate = File(dir, part.name)
                        withContext(Dispatchers.IO) { File(cached.dir, part.name).copyTo(intermediate) }
                        val overlay = OverlayEffect(listOf(SceneOverlay(cut, format.aspect,
                        60.0 / script.music.bpm, i == cuts.lastIndex, req.settings.titleStyle == "animado")))
                        video += EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(intermediate)))
                            .setRemoveAudio(true).setFrameRate(30)
                            .setEffects(Effects(emptyList(), listOf(overlay))).build()
                        prepared += part
                    }
                    prior.clips.forEach { credits[it.credit.key] = it.credit; used += it.credit.key }
                    images[prior.id] = prior.inspections
                    sceneResults += prior
                    reusedScenes++
                    continue
                }
                images.remove(input.scene.id)
                while (offsetMs < lengthMs) {
                    currentCoroutineContext().ensureActive()
                    progress("Preparar · Escena ${i + 1} de ${cuts.size}",
                        0.43f + 0.33f * i / cuts.size)
                    val remaining = lengthMs - offsetMs
                    val mediaStart = clock.begin()
                    val path = if (input.source == Source.BIBLIOTECA) {
                        val before = used.toSet()
                        val selected = try {
                            pool.resolve(
                                terms, remaining, used, format, dir,
                                (i + 1).toString(), previous,
                                input.excluded + unusable, images.values.flatten(),
                                input.scene.avoid, input.scene.query?.related,
                            )
                        } catch (e: StockError) {
                            val failure = failedPrepare ?: throw e
                            throw RenderFailure(
                                "Escena ${i + 1}: el teléfono no pudo preparar los clips encontrados", failure
                            )
                        }
                        approximate = approximate || selected.approximate
                        if (selected.foundBy.isNotBlank()) foundBy += selected.foundBy
                        if (selected.credit.key in before) reused = true
                        credits[selected.credit.key] = selected.credit
                        if (previous?.file != selected.file) previous?.file?.delete()
                        previous = selected
                        selected.file
                    } else {
                        if (input.source == Source.VIDEO) null
                        else File(OwnMedia(context, input, dir, format).resolve(input.search))
                    }
                    end(if (input.source == Source.BIBLIOTECA) "descarga_clips" else "lectura_local", mediaStart)
                    val prep = clock.begin()
                    val begin = if (input.source == Source.VIDEO) {
                        val seconds = requireNotNull(input.start.toDoubleOrNull()) { "Segundo inicial inválido" }
                        require(seconds.isFinite() && seconds >= 0) { "Segundo inicial inválido" }
                        (seconds * 1000).roundToLong()
                    } else if (input.source == Source.BIBLIOTECA) {
                        val duration = withContext(Dispatchers.IO) { durationMs(requireNotNull(path)) }
                        if (previous?.indexless == true) 0L else previous?.visual?.startMs?.coerceIn(0L, (duration - remaining).coerceAtLeast(0L))
                            ?: RenderReuse.archiveStart(duration, remaining)
                    } else 0L
                    val mediaUri = if (input.source == Source.VIDEO) requireNotNull(input.uri)
                    else Uri.fromFile(requireNotNull(path))
                    var ms = if (image) remaining else {
                        val whole = withContext(Dispatchers.IO) {
                            try {
                                if (input.source == Source.VIDEO) durationMs(context, mediaUri)
                                else durationMs(requireNotNull(path))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                throw IllegalArgumentException("Escena ${i + 1}: no se pudo leer el video")
                            }
                        } - begin
                        val available = RenderReuse.usableMs(whole, previous?.indexless != true)
                        if (input.source == Source.VIDEO) {
                            require(available >= remaining) {
                                "Escena ${i + 1}: video propio corto; acorta la narración o elige otro"
                            }
                        }
                        require(available >= minOf(100L, remaining)) { "Escena ${i + 1}: clip demasiado corto" }
                        RenderReuse.segmentMs(available, remaining)
                    }
                    val inspection = if (input.source == Source.BIBLIOTECA) {
                        requireNotNull(previous).inspection
                    } else {
                        val review = clock.begin()
                        val checked = MediaQuality.inspect(context, mediaUri, begin, ms, image,
                             onPass = { reason, fallback -> pool.recordPass("medio propio", reason, fallback) })
                        end("revision_clips", review)
                        val key = RenderReuse.fingerprint(input.uri.toString())
                        val others = images.values.flatten()
                        checked.copy(key = key, repeated = ClipQuality.repeats(checked.hash, others) ||
                            others.any { it.key == key }).also {
                            if (it.bad) pool.warnings += "Escena ${i + 1}: medio propio conservado con aviso de imagen"
                            if (!it.reviewed) pool.warnings += "Escena ${i + 1}: medio propio sin revisar"
                        }
                    }
                    inspections += inspection
                    val effects = mutableListOf<Effect>()
                    if (image || offsetMs == 0L) effects += object : MatrixTransformation {
                        override fun getMatrix(presentationTimeUs: Long): Matrix {
                            val t = presentationTimeUs / 1e6
                            val tr = if (image) Motion.at(input.motion, t, cut.length) else Transform(1.0, 0.0, 0.0)
                            val scale = (tr.scale * SceneComposition.clipScale(t)).toFloat()
                            return Matrix().apply {
                                setScale(scale, scale)
                                postTranslate(tr.x.toFloat(), tr.y.toFloat())
                            }
                        }
                    }
                    effects += Presentation.createForWidthAndHeight(
                        format.width, format.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                    )
                    val intermediate = File(dir, "prepared-$i-$offsetMs.mp4")
                    var start = begin
                    suspend fun prepare(unseekable: Boolean) {
                        val media = MediaItem.Builder().setUri(mediaUri)
                        if (image) media.setImageDurationMs(ms)
                        else media.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(start).setEndPositionMs(start + ms)
                            .setAllowUnseekableMedia(unseekable).build())
                        val edited = EditedMediaItem.Builder(media.build()).setRemoveAudio(true).setFrameRate(30)
                            .setEffects(Effects(emptyList(), effects))
                        if (image) edited.setDurationUs(ms * 1000)
                        val sequence = EditedMediaItemSequence.withVideoFrom(listOf(edited.build()))
                        export(Composition.Builder(listOf(sequence)).build(), intermediate, format, prepared = true)
                    }
                    try {
                        var unseekable = false
                        var shortened = false
                        while (true) {
                            try {
                                prepare(unseekable)
                                break
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (image) throw e
                                val shorter = if (shortened) null else endsEarlyAt(e, ms)
                                if (!unseekable && notSeekableToStart(e)) {
                                    // Some files carry no seek index (fragmented MP4 without one, WebM without
                                    // cues): Media3 refuses to start them anywhere but at zero. It can still read
                                    // them from the top and throw away what comes before the start, so the start
                                    // is kept near.
                                    intermediate.delete()
                                    val named = previous?.credit?.let { "el clip de ${it.source} (${it.id})" } ?: "tu video"
                                    if (input.source == Source.BIBLIOTECA) start = RenderReuse.unseekableStart(start)
                                    pool.warnings += "Escena ${i + 1}: $named no trae índice para saltar; " +
                                        "se leyó desde el principio y parte en el segundo ${String.format(java.util.Locale.forLanguageTag("es-CL"), "%.1f", start / 1000.0)}"
                                    unseekable = true
                                } else if (shorter != null && input.source == Source.BIBLIOTECA) {
                                    // The file ended before the segment asked of it: the same clip is prepared
                                    // again up to where it really ends, and the scene takes the rest from another.
                                    intermediate.delete()
                                    ms = RenderReuse.segmentMs(shorter, remaining)
                                    shortened = true
                                } else throw e
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        intermediate.delete()
                        val bad = previous
                        if (input.source != Source.BIBLIOTECA || bad == null) {
                            throw RenderFailure("Escena ${i + 1}: el teléfono no pudo preparar el medio", e)
                        }
                        // An automatic clip this phone cannot prepare is dropped and another one is searched.
                        failedCount++
                        failedPrepare = e
                        unusable += bad.credit.key
                        if (failedCount >= 3) {
                            throw RenderFailure(
                                "Escena ${i + 1}: el teléfono no pudo preparar los clips encontrados " +
                                    "(el último, de ${bad.credit.source}: ${bad.credit.id})", e
                            )
                        }
                        pool.warnings += "Escena ${i + 1}: se descartó un clip de ${bad.credit.source} " +
                            "(${bad.credit.id}) que el teléfono no pudo preparar: " + failureDetail(e).take(200)
                        val key = bad.credit.key
                        if (sceneClips.none { it.credit.key == key } &&
                            sceneResults.none { scene -> scene.clips.any { it.credit.key == key } }) {
                            credits.remove(key)
                        }
                        inspections.removeAt(inspections.lastIndex)
                        bad.file.delete()
                        previous = null
                        end("preparacion", prep)
                        continue
                    }
                    if (image) path?.delete()
                    val overlay = OverlayEffect(listOf(SceneOverlay(cut, format.aspect,
                        60.0 / script.music.bpm, i == cuts.lastIndex, req.settings.titleStyle == "animado")))
                    video += EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(intermediate)))
                        .setRemoveAudio(true).setFrameRate(30)
                        .setEffects(Effects(emptyList(), listOf(overlay))).build()
                    val credit = previous?.credit ?: input.generatedPrompt?.let { prompt ->
                        ClipCredit(GENERATED_CREDIT, input.uri.toString(), author = "Qualcomm AI Research",
                            license = "BSD-3-Clause-Clear; licencia de IA responsable de Qualcomm",
                            generatedPrompt = prompt, generatedSeed = input.generatedSeed)
                    }
                    if (credit != null) credits[credit.key] = credit
                    if (credit != null) sceneClips += SceneClip(credit,
                        (cut.start * 1000).roundToLong() + offsetMs, ms,
                        previous?.relevance?.score, previous?.relevance?.matched.orEmpty(),
                        previous?.relevance?.avoided.orEmpty(), previous?.visual?.copy(startMs = start))
                    prepared += CachedPart(input.scene.id, intermediate.name, offsetMs, ms, start,
                        credit?.key ?: input.uri.toString(), format.aspect)
                    offsetMs += ms
                    end("preparacion", prep)
                }
                previous?.file?.delete()
                images[input.scene.id] = inspections.toList()
                sceneResults += SceneResult(input.scene.id, input.scene.title, (cut.start * 1000).roundToLong(),
                    lengthMs, input.source == Source.BIBLIOTECA, sceneClips, approximate, foundBy.joinToString("; "),
                    terms, pool.attemptedSteps.toList(), pool.candidatesSeen, pool.rejectedByText,
                    inspections, pool.rejectedBlack, pool.rejectedFrozen, pool.rejectedRepeated,
                    pool.rejectedByAvoid, pool.relatedTermsUsed.toList(), pool.rejectedVisual, pool.sceneVisualMs)
                if (reused) reusedScenes++
            }

            progress("Composición H.264 y AAC", 0.77f)
            val enc = clock.begin()
            val finalAudio = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio)))
                .setRemoveVideo(true).build()
            val composition = Composition.Builder(listOf(
                EditedMediaItemSequence.withVideoFrom(video),
                EditedMediaItemSequence.withAudioFrom(listOf(finalAudio))
            )).setTransmuxAudio(true).build()
            val output = File(dir, "result.mp4")
            try {
                export(composition, output, format)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw RenderFailure("No se pudo componer el video final", e)
            }
            end("composicion_video", enc)
            val quality = FinalQuality.evaluate(
                withContext(Dispatchers.IO) { MediaQuality.probe(output.path) },
                cuts, sceneResults, audioData.level, audioData.peak, audioData.label.startsWith("Silencio"),
                if (audioData.weightedLines == 0) "tiempos reales"
                else if (audioData.alignedLines == 0) "por letras"
                else "tiempos reales / por letras",
                visualEnabled = visualReviewer.enabled,
            )

            progress("Guardar", 0.98f)
            val save = clock.begin()
            val uri = withContext(Dispatchers.IO) { saveMovie(output) }
            end("guardar", save)
            val ram = ActivityManager.MemoryInfo().also {
                requireNotNull(context.getSystemService(ActivityManager::class.java)).getMemoryInfo(it)
            }
            val seconds = clock.snapshot().toMutableMap()
            seconds["revision_clips"] = (seconds["revision_clips"] ?: 0.0) + pool.reviewSeconds
            seconds["descarga_clips"] = ((seconds["descarga_clips"] ?: 0.0) - pool.reviewSeconds).coerceAtLeast(0.0)
            if (visualReviewer.enabled) {
                seconds["revision_visual"] = pool.visualMs / 1000.0
                seconds["descarga_clips"] = ((seconds["descarga_clips"] ?: 0.0) - pool.visualMs / 1000.0)
                    .coerceAtLeast(0.0)
            }
            listOf("descarga_clips", "lectura_local", "pausa_termica", "musica", "alineacion").forEach {
                seconds.putIfAbsent(it, 0.0)
            }
            val mixWarnings = if (req.settings.musicEnabled &&
                (audioData.level == null || abs(audioData.level + 14.0) > 1.0 ||
                    audioData.peak == null || audioData.peak > -1.4)) {
                listOf("Mezcla: sonoridad o pico fuera del objetivo de −14 LUFS y −1,5 dBTP")
            } else emptyList()
            val measurement = Measurement(seconds, Build.MODEL, Build.VERSION.RELEASE, ram.totalMem,
                initial, thermal(), output.length(), audioData.label, audioData.level, audioData.peak, audioData.timings,
                script.aspect, cuts.size, total, reusedScenes, thermalStages, req.settings.scriptEngine,
                credits.values.toList(), sceneResults, pool.warnings.toList() + mixWarnings + audioData.voiceWarnings,
                publicationText(script.title, credits.values.toList()), req.settings.musicEnabled,
                script.music.mood, script.music.bpm, req.settings.musicVolume,
                req.settings.musicKind, req.settings.effectiveGenre, req.effectiveSeed(),
                audioData.keyName, audioData.mode, audioData.tempo, audioData.voiceGainDb,
                audioData.synthesized, audioData.cacheHits, audioData.removedSeconds, quality,
                audioData.alignedLines, audioData.weightedLines, audioData.retriedLines,
                singlePassClips = pool.singlePassClips, singlePassFallbacks = pool.singlePassFallbacks)
            withContext(Dispatchers.IO) {
                if (StatFs(dir.path).availableBytes > 64L * 1024 * 1024) {
                    LastRenderCache.store(context, dir, cacheKey, visualKey, audioData, prepared, sceneResults, visuals)
                }
            }
            return uri to measurement
        } finally {
            visualReviewer.close()
            withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    private suspend fun export(
        composition: Composition, dest: File, format: VideoFormat? = null, prepared: Boolean = false,
    ) =
        withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine<Unit>{ cont->
            val builder = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
            if (format != null) {
                builder.setEncoderFactory(DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(format.bitrate * if (prepared) 2 else 1).build())
                    .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder()
                        .setBitrate(AppVideo.AUDIO_BITRATE).build()).build())
            }
            val transformer = builder.addListener(object:Transformer.Listener{
                    override fun onCompleted(composition:Composition,exportResult:ExportResult){if(cont.isActive)cont.resume(Unit)}
                    override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){if(cont.isActive)cont.resumeWithException(exportException)}
                }).build()
            cont.invokeOnCancellation {
                if (Looper.myLooper() == Looper.getMainLooper()) transformer.cancel()
                else Handler(Looper.getMainLooper()).post { transformer.cancel() }
            }
            if(cont.isActive)try{transformer.start(composition,dest.path)}catch(e:Exception){if(cont.isActive)cont.resumeWithException(e)}
        }
    }
    private suspend fun writeWav(file: File, pcm: File, rate: Int, scale: Double) {
        val samples = (pcm.length() / 4).toInt()
        val bytes = samples * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        DataInputStream(pcm.inputStream().buffered()).use { input ->
            file.outputStream().buffered().use { out ->
                out.write(header.array())
                val buffer = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
                repeat(samples) { i ->
                    if (i % 4096 == 0) currentCoroutineContext().ensureActive()
                    val sample = (input.readFloat() * scale).coerceIn(-1.0, 1.0)
                    buffer.putShort((sample * 32767).roundToInt().toShort())
                    if (!buffer.hasRemaining()) {
                        out.write(buffer.array())
                        buffer.clear()
                    }
                }
                out.write(buffer.array(), 0, buffer.position())
            }
        }
    }
    private suspend fun saveMovie(output:File):Uri{
        val name="Clipoteca-"+UUID.randomUUID()+".mp4"
        if(Build.VERSION.SDK_INT<29){
            val dir=File(context.filesDir,"movies").apply{mkdirs()}
            val file=File(dir,name)
            try{output.inputStream().use{i->file.outputStream().use{o->copy(i,o)}}}
            catch(e:Exception){file.delete();throw e}
            return FileProvider.getUriForFile(context,context.packageName+".files",file)
        }
        val resolver=context.contentResolver
        val values=ContentValues().apply{
            put(MediaStore.Video.Media.DISPLAY_NAME,name);put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/Clipoteca");put(MediaStore.Video.Media.IS_PENDING,1)
        }
        val uri=requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values))
        try {
            resolver.openOutputStream(uri)?.use{o->output.inputStream().use{i->copy(i,o)}} ?: error("No se pudo guardar")
            currentCoroutineContext().ensureActive()
            check(resolver.update(uri,ContentValues().apply{put(MediaStore.Video.Media.IS_PENDING,0)},null,null)==1)
            return uri
        } catch(e:Exception){resolver.delete(uri,null,null);throw e}
    }
    private suspend fun copy(i:InputStream,o:OutputStream){
        val buf=ByteArray(65536)
        while(true){currentCoroutineContext().ensureActive();val n=i.read(buf);if(n<0)break;o.write(buf,0,n)}
    }
}
