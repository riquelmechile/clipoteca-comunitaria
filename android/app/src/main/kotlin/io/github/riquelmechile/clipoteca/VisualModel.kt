package io.github.riquelmechile.clipoteca

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.riquelmechile.clipoteca.core.ClipTokenizer
import io.github.riquelmechile.clipoteca.core.VisualEvidence
import io.github.riquelmechile.clipoteca.core.VisualScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.*

internal fun visualRequested(settings: EngineSettings): Boolean =
    settings.get("stock", "visualReview", "false") == "true"

internal class VisualModel(private val context: Context) {
    private data class Asset(val name: String, val size: Long, val sha: String)
    private companion object {
        val lock = Mutex()
        const val BASE = "https://github.com/riquelmechile/clipoteca-comunitaria/releases/download/models-v1/"
        val assets = listOf(
            Asset("vision_model_quantized.onnx", 89117001,
                "583fd1110a514667812fee7d684952aaf82a99b959760c8d7dca7e0ab9839299"),
            Asset("text_model_quantized.onnx", 64504507,
                "73baab855d406190da9faa498cfedf65f15cf309f4cc7385b7b032e6d08e5c3a"),
            Asset("tokenizer.json", 2224119,
                "f7f3b7af117d467b58374797691a6438d3e6b9e9cef800dfd5dced7f697a90cd"),
        )
        val marker = assets.joinToString("\n") { it.sha }
    }

    private val parent = File(context.filesDir, "visual")
    private val target = File(parent, "clip-vit-b32-v1")

    fun ready(): Boolean = runCatching {
        File(target, ".verified").readText() == marker &&
            assets.all { File(target, it.name).let { f -> f.isFile && f.length() == it.size } }
    }.getOrDefault(false)

    private fun checkNetwork() {
        if (EngineSettings(context).get("stock", "wifiOnly", "true") != "true") return
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
        check(network != null && manager?.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
            "Descarga solo con Wi-Fi: conecta el teléfono a Wi-Fi"
        }
    }

    suspend fun install(progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (ready()) return@withLock
            checkNetwork()
            check(parent.mkdirs() || parent.isDirectory)
            require(parent.usableSpace >= 400_000_000L) { "Se necesitan 400 MB libres para instalar" }
            val stage = File(parent, "install-" + UUID.randomUUID())
            try {
                check(stage.mkdir())
                var offset = 0L
                val total = assets.sumOf { it.size }
                progress(0f)
                for (asset in assets) {
                    checkNetwork()
                    val part = File(stage, asset.name + ".part")
                    request(BASE + "clip-vit-b32." + asset.name) { input ->
                        part.outputStream().use { output ->
                            copyBounded(input, output, asset.size) {
                                checkNetwork()
                                progress(((offset + it).toDouble() / total * .99).toFloat())
                            }
                        }
                    }
                    require(part.length() == asset.size && sha256(part) == asset.sha) {
                        "Tamaño o SHA-256 incorrecto: " + asset.name
                    }
                    check(part.renameTo(File(stage, asset.name)))
                    offset += asset.size
                }
                File(stage, ".verified").writeText(marker)
                currentCoroutineContext().ensureActive()
                if (target.exists()) check(target.deleteRecursively())
                check(stage.renameTo(target)) { "No se pudo instalar la revisión visual" }
                progress(1f)
            } finally {
                stage.deleteRecursively()
            }
        }
    }

    suspend fun remove() = withContext(Dispatchers.IO) {
        lock.withLock { check(target.deleteRecursively()) { "No se pudo eliminar el modelo" } }
    }

    fun file(name: String): File = File(target, name)
}

internal data class VisualFrame(
    val time: Double, val pixels: FloatArray, val gray: IntArray, val sharp: Double, val bright: Double,
) {
    companion object {
        private val mean = floatArrayOf(.48145466f, .4578275f, .40821073f)
        private val std = floatArrayOf(.26862954f, .26130258f, .27577711f)

        fun from(bitmap: Bitmap, time: Double): VisualFrame {
            val scale = 224.0 / min(bitmap.width, bitmap.height)
            val w = (bitmap.width * scale).roundToInt().coerceAtLeast(224)
            val h = (bitmap.height * scale).roundToInt().coerceAtLeast(224)
            val resized = Bitmap.createScaledBitmap(bitmap, w, h, true)
            val rgb = IntArray(224 * 224)
            try {
                resized.getPixels(rgb, 0, 224, (w - 224) / 2, (h - 224) / 2, 224, 224)
            } finally {
                if (resized !== bitmap) resized.recycle()
            }
            val pixels = FloatArray(rgb.size * 3)
            val gray = IntArray(rgb.size)
            for (i in rgb.indices) {
                val r = rgb[i] shr 16 and 255
                val g = rgb[i] shr 8 and 255
                val b = rgb[i] and 255
                pixels[i] = (r / 255f - mean[0]) / std[0]
                pixels[i + rgb.size] = (g / 255f - mean[1]) / std[1]
                pixels[i + rgb.size * 2] = (b / 255f - mean[2]) / std[2]
                gray[i] = (299 * r + 587 * g + 114 * b + 500) / 1000
            }
            var sum = 0.0
            var squares = 0.0
            for (y in 1 until 223) for (x in 1 until 223) {
                val i = y * 224 + x
                val lap = (gray[i - 1] + gray[i + 1] + gray[i - 224] + gray[i + 224] - 4 * gray[i]).toDouble()
                sum += lap
                squares += lap * lap
            }
            val count = 222.0 * 222
            return VisualFrame(time, pixels, gray, (squares / count - (sum / count).pow(2)).coerceAtLeast(0.0),
                gray.average())
        }
    }
}

/** All native calls and destruction are serialized on this render's one worker. */
internal class VisualReviewer(context: Context) : AutoCloseable {
    private val model = VisualModel(context)
    val enabled = visualRequested(EngineSettings(context)) && model.ready()
    @Volatile private var failed = false
    val active get() = enabled && !failed
    @Volatile var warning: String? = null
        private set
    @Volatile private var warmed = false
    private var warming = false
    private var timeouts = 0
    private val workerHolder = lazy {
        Executors.newSingleThreadExecutor { task -> Thread(task, "visual-review").apply { isDaemon = true } }
    }
    private val worker by workerHolder
    private var vision: OrtSession? = null
    private var text: OrtSession? = null
    private var tokenizer: ClipTokenizer? = null
    private val cache = mutableMapOf<String, FloatArray>()

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
    }

    private fun open() {
        if (vision != null && text != null && tokenizer != null) return
        val env = OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1))
            vision = env.createSession(model.file("vision_model_quantized.onnx").absolutePath, opts)
            checkInterrupted()
            text = env.createSession(model.file("text_model_quantized.onnx").absolutePath, opts)
        }
        checkInterrupted()
        tokenizer = ClipTokenizer(model.file("tokenizer.json").readText())
    }

    private fun normalize(vector: FloatArray): FloatArray {
        val norm = sqrt(vector.sumOf { it.toDouble() * it }).coerceAtLeast(1e-12)
        require(vector.size == 512 && norm.isFinite())
        return FloatArray(vector.size) { (vector[it] / norm).toFloat() }
    }

    private fun textEmbedding(prompt: String): FloatArray = cache.getOrPut(prompt) {
        checkInterrupted()
        val ids = requireNotNull(tokenizer).encode(prompt)
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), LongBuffer.wrap(ids),
            longArrayOf(1, ids.size.toLong())).use { input ->
            requireNotNull(text).run(mapOf("input_ids" to input)).use { result ->
                @Suppress("UNCHECKED_CAST")
                normalize((result.get(0).value as Array<FloatArray>).first())
            }
        }
    }

    private fun imageEmbeddings(frames: List<VisualFrame>): List<FloatArray> = frames.chunked(8).flatMap { batch ->
        checkInterrupted()
        val stride = 3 * 224 * 224
        val values = FloatArray(batch.size * stride)
        batch.forEachIndexed { i, frame -> frame.pixels.copyInto(values, i * stride) }
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(values),
            longArrayOf(batch.size.toLong(), 3, 224, 224)).use { input ->
            requireNotNull(vision).run(mapOf("pixel_values" to input)).use { result ->
                @Suppress("UNCHECKED_CAST")
                (result.get(0).value as Array<FloatArray>).map(::normalize)
            }
        }
    }

    /** Starts loading both models and the fixed prompts while the first clip is still being inspected. */
    fun warm() {
        if (!active || warming) return
        warming = true
        try {
            worker.execute {
                try {
                    open()
                    VisualScore.negatives.forEach(::textEmbedding)
                    warmed = true
                } catch (e: Throwable) {
                    disable(e)
                }
            }
        } catch (e: Throwable) {
            disable(e)
        }
    }

    private fun score(frames: List<VisualFrame>, prompt: String, duration: Double, length: Double, start: Double? = null): VisualEvidence {
        open()
        val positive = textEmbedding(prompt)
        val negatives = VisualScore.negatives.map(::textEmbedding)
        warmed = true
        val ordered = frames.sortedBy { it.time }
        val vectors = imageEmbeddings(ordered)
        fun dot(a: FloatArray, b: FloatArray): Double = a.indices.sumOf { a[it].toDouble() * b[it] }
        val sims = vectors.map { dot(it, positive) }.toDoubleArray()
        val probs = VisualScore.probabilities(sims,
            vectors.map { v -> negatives.map { dot(v, it) }.toDoubleArray() }.toTypedArray())
        val series = ordered.mapIndexed { i, f ->
            val diff = if (i == 0) 0.0 else f.gray.indices.sumOf { j ->
                abs(f.gray[j] - ordered[i - 1].gray[j]).toDouble()
            } / f.gray.size
            VisualScore.Frame(f.time, sims[i], probs[i], f.sharp, f.bright, diff)
        }
        val window = VisualScore.chooseWindow(VisualScore.windows(series, duration, length, start)).first
        val chosenStart = window?.start?.takeIf { duration >= length }?.let { (it * 1000).roundToLong() }
        return VisualScore.summarize(series, chosenStart)
    }

    fun evaluate(frames: List<VisualFrame>, prompt: String, duration: Double, length: Double,
        deadline: Long, start: Double? = null): VisualEvidence? {
        if (!active || frames.isEmpty() || SystemClock.elapsedRealtime() >= deadline) return null
        val future = try {
            worker.submit<VisualEvidence> { score(frames, prompt, duration, length, start) }
        } catch (e: Throwable) {
            disable(e)
            return null
        }
        return try {
            // Until the models are loaded the wait includes reading 150 MB from storage.
            val limit = if (warmed) 5_000L else 30_000L
            val budget = min(limit, deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1)
            future.get(budget, TimeUnit.MILLISECONDS).also { timeouts = 0 }
        } catch (e: TimeoutException) {
            future.cancel(true)
            // One slow clip is skipped; only repeated timeouts turn the review off for this render.
            if (++timeouts >= 3) disable(e)
            null
        } catch (e: Throwable) {
            future.cancel(true)
            disable(e)
            null
        }
    }

    fun disable(e: Throwable) {
        failed = true
        // The class name alone did not say why the native library would not load.
        val cause = e.cause ?: e
        val detail = cause.message?.lineSequence()?.firstOrNull()?.trim()?.take(160).orEmpty()
        warning = "Revisión visual desactivada en este render: " + cause.javaClass.simpleName +
            if (detail.isBlank()) "" else " ($detail)"
    }

    override fun close() {
        if (!workerHolder.isInitialized()) return
        // A native run can ignore interruption. Never close its sessions from another thread.
        runCatching {
            worker.execute {
                runCatching { vision?.close() }
                runCatching { text?.close() }
                cache.clear()
            }
        }
        worker.shutdown()
    }
}
