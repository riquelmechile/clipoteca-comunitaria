package io.github.riquelmechile.clipoteca

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import io.github.riquelmechile.clipoteca.core.Capabilities
import io.github.riquelmechile.clipoteca.core.MotorVoz
import io.github.riquelmechile.clipoteca.core.Pcm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.util.UUID

internal const val MODEL_LICENSE = "https://github.com/supertone-inc/supertonic/blob/main/LICENSE"

internal class VoiceModel(private val context: Context) {
    private val parent = File(context.filesDir, "voice")
    private val installed = File(parent, "supertonic-" + MODEL_SHA)
    private val names = listOf(
        "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx",
        "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin"
    )

    private fun paths(dir: File): Map<String, String> {
        val files = dir.walkTopDown().filter { it.isFile && it.name in names }.groupBy { it.name }
        return names.associateWith { name ->
            val file = files[name]?.singleOrNull()
                ?: throw IllegalArgumentException("Modelo incompleto: falta o se repite $name")
            require(file.length() > 0) { "Archivo vacío del modelo: $name" }
            file.absolutePath
        }
    }

    fun ready(): Boolean = installed.isDirectory &&
        File(installed, ".verified").let { it.isFile && runCatching { it.readText() == MODEL_SHA }.getOrDefault(false) } &&
        runCatching { paths(installed) }.isSuccess

    suspend fun ensure(progress: (String, Float) -> Unit): Map<String, String> = withContext(Dispatchers.IO) {
        if (ready()) return@withContext paths(installed)
        check(parent.mkdirs() || parent.isDirectory)
        val temp = File(parent, "extract-" + UUID.randomUUID())
        val archive = File.createTempFile("model-", ".part", parent)
        try {
            progress("Descargando modelo de voz", 0f)
            request(MODEL_URL) { input ->
                archive.outputStream().use { output ->
                    copyBounded(input, output, MODEL_SIZE) { bytes ->
                        progress("Descargando modelo de voz", (bytes.toDouble() / MODEL_SIZE).toFloat() * 0.85f)
                    }
                }
            }
            require(archive.length() == MODEL_SIZE && sha256(archive) == MODEL_SHA) {
                "Modelo de voz: tamaño o SHA-256 incorrecto; vuelve a intentar."
            }
            progress("Extrayendo modelo de voz", 0.85f)
            check(temp.mkdir())
            extract(archive, temp)
            paths(temp)
            File(temp, ".verified").writeText(MODEL_SHA)
            currentCoroutineContext().ensureActive()
            if (installed.exists()) check(installed.deleteRecursively())
            check(temp.renameTo(installed)) { "No se pudo instalar el modelo de voz" }
            progress("Modelo instalado", 1f)
            paths(installed)
        } finally {
            archive.delete()
            temp.deleteRecursively()
        }
    }

    private suspend fun extract(archive: File, destination: File) {
        val limit = 512L * 1024 * 1024
        val root = destination.canonicalFile
        var total = 0L
        var count = 0
        val seen = mutableSetOf<String>()
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = tar.nextEntry ?: break
                val name = entry.name
                require(++count <= 4096 && name.isNotBlank() && !name.startsWith("/") && !name.contains('\\') &&
                    !name.contains(':') && name.split('/').none { it == ".." } &&
                    !entry.isSymbolicLink && !entry.isLink && (entry.isDirectory || entry.isFile) &&
                    tar.canReadEntryData(entry)) { "Entrada insegura del modelo" }
                val target = File(root, name).canonicalFile
                require(target.path.startsWith(root.path + File.separator) || (target == root && entry.isDirectory)) {
                    "Ruta fuera del modelo"
                }
                require(seen.add(target.path)) { "Entrada repetida del modelo" }
                if (entry.isDirectory) {
                    check(target.mkdirs() || target.isDirectory)
                } else {
                    require(entry.size >= 0 && entry.size <= limit - total) { "Modelo extraído excede límite" }
                    total += entry.size
                    check(target.parentFile!!.mkdirs() || target.parentFile!!.isDirectory)
                    check(!target.exists())
                    target.outputStream().use { copyBounded(tar, it, entry.size) }
                    require(target.length() == entry.size)
                }
            }
        }
    }
}

internal class SupertonicVoice(paths: Map<String, String>, private val threads: Int) : MotorVoz, AutoCloseable {
    override val capabilities = Capabilities(false, false, false)
    override val label = "Supertonic 3 int8 (local)"
    private val engine = try {
        OfflineTts(
            assetManager = null,
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = paths.getValue("duration_predictor.int8.onnx"),
                        textEncoder = paths.getValue("text_encoder.int8.onnx"),
                        vectorEstimator = paths.getValue("vector_estimator.int8.onnx"),
                        vocoder = paths.getValue("vocoder.int8.onnx"),
                        ttsJson = paths.getValue("tts.json"),
                        unicodeIndexer = paths.getValue("unicode_indexer.bin"),
                        voiceStyle = paths.getValue("voice.bin")
                    ),
                    numThreads = threads
                ),
                maxNumSentences = 1
            )
        )
    } catch (e: LinkageError) {
        throw IllegalArgumentException("No se pudo cargar la biblioteca nativa de voz", e)
    } catch (e: Exception) {
        throw IllegalArgumentException("No se pudo cargar el modelo de voz", e)
    }

    override suspend fun synthesize(
        text: String, language: String, voice: String, speed: Double, steps: Int, threads: Int
    ): Pcm {
        require(language == "es" && threads == this.threads)
        val voices = listOf("M1", "M2", "M3", "M4", "M5", "F1", "F2", "F3", "F4", "F5")
        val sid = voices.indexOf(voice)
        require(sid >= 0)
        val coroutine = currentCoroutineContext()
        coroutine.ensureActive()
        return try {
            val audio = engine.generateWithConfigAndCallback(
                text,
                GenerationConfig(speed = speed.toFloat(), sid = sid, numSteps = steps, extra = mapOf("lang" to "es"))
            ) { if (coroutine.isActive) 1 else 0 }
            coroutine.ensureActive()
            require(audio.samples.isNotEmpty() && audio.samples.all { it.isFinite() } && audio.sampleRate > 0)
            Pcm(audio.samples, audio.sampleRate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("No se pudo sintetizar la narración", e)
        }
    }

    override fun close() {
        engine.release()
    }
}

internal fun thermalStatus(context: Context): Int? =
    if (Build.VERSION.SDK_INT >= 29) context.getSystemService(PowerManager::class.java)?.currentThermalStatus
    else null

internal suspend fun benchmarkVoice(
    context: Context,
    stage: (String, Float) -> Unit
): VoiceBenchmark = withContext(Dispatchers.Default) {
    val initial = thermalStatus(context)
    val paths = VoiceModel(context).ensure { label, progress -> stage(label, progress * 0.35f) }
    val rows = mutableListOf<VoiceTiming>()
    val phrase = "Valparaíso se extiende entre cerros y el mar."
    for (threads in listOf(2, 4)) {
        stage("Cargando voz: $threads hilos", 0.35f + rows.size * 0.15f)
        val start = System.nanoTime()
        SupertonicVoice(paths, threads).use { voice ->
            val load = (System.nanoTime() - start) / 1e9
            voice.synthesize("Prueba de voz.", "es", "F1", 1.2, 5, threads)
            for (steps in listOf(5, 8)) {
                currentCoroutineContext().ensureActive()
                stage("Midiendo $steps pasos, $threads hilos", 0.35f + rows.size * 0.15f)
                val before = thermalStatus(context)
                val begin = System.nanoTime()
                val pcm = voice.synthesize(phrase, "es", "F1", 1.2, steps, threads)
                val elapsed = (System.nanoTime() - begin) / 1e9
                rows += VoiceTiming("frase", elapsed, pcm.seconds, elapsed / pcm.seconds, steps, threads,
                    before, thermalStatus(context), load)
            }
        }
    }
    VoiceBenchmark(rows, initial, thermalStatus(context))
}
