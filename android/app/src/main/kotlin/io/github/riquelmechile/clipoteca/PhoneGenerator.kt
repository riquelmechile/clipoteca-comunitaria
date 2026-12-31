package io.github.riquelmechile.clipoteca

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.neodragon.demo.FirstFrame
import com.neodragon.demo.NdFiles
import com.neodragon.demo.QnnRunner
import com.neodragon.demo.Video
import com.neodragon.demo.VideoWriter
import io.github.riquelmechile.clipoteca.core.ToneHold
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Image and video generation on the phone's own processor (Neodragon on the Hexagon NPU).
 *
 * This is the only door between the app and the generator: what the chip is, what has to be
 * downloaded, and the calls that produce a picture or a clip. Every call blocks, so none of
 * them belongs on the main thread. The engine underneath is the code in `com.neodragon.demo`,
 * see `android/third_party/neodragon-demo/README.md`.
 */
internal object PhoneGenerator {
    /** What to download. [VIDEO] includes everything in [IMAGE]. */
    enum class Pack { IMAGE, VIDEO }

    /** The generator cannot be used here and now; the message says why, in words for the user. */
    class Unavailable(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

    const val WIDTH = 1024
    const val HEIGHT = 640
    const val FPS = 24

    /** Frames of one generation, and frames each chained generation adds after it. */
    const val FIRST_FRAMES = 49
    const val NEXT_FRAMES = 48

    const val MODELS_PAGE = "https://huggingface.co/AbrahamPJ/neodragon-npu-s25u"
    const val ORIGIN_PAGE = "https://huggingface.co/Qualcomm-AI-Research/Neodragon"
    const val USE_TERMS = "https://www.qualcomm.com/site/responsible-ai-license"

    private const val SOURCE =
        "$MODELS_PAGE/resolve/fde55241e028a8a4bd7b9aec312838488b73aa55/"
    private const val PROBE = "quicksrm2x"
    private const val MARGIN = 500_000_000L

    private class Item(val path: String, val size: Long, val sha: String) {
        val table get() = path.startsWith("assets/")
        val name get() = path.substringAfterLast('/')
    }

    /** Tokenizer vocabularies, constant tables and the small graph used to prove the chip. */
    private val baseItems = listOf(
        Item("assets/clip_merges.txt", 524_619, "9fd691f7c8039210e0fced15865466c65820d09b63988b0174bfe25de299051a"),
        Item("assets/clip_vocab.json", 1_059_962, "e089ad92ba36837a0d31433e555c8f45fe601ab5c221d4f607ded32d9f7a4349"),
        Item("assets/pipeline_config.json", 565, "2ff164699d5242de3a45fe74d7ac05310ff2f7e88e77d84a989cc020e58ae4f8"),
        Item("assets/t5_unigram.tsv", 649_836, "f760a0887abad1ac2f8182df4798aa349fb864306e653058c28d6071d299369a"),
        Item("assets/video_structure.json", 12_972, "ace9786cfded6a20b3e4262ce46c91a4eea4458d03d99293b3695531377326a4"),
        Item("assets/mmdit_temb.ndw", 33_055_080, "29ab941f7f8b144efee864e6e8d80763072f4ead5f439777ce8fea1ac94e8677"),
        Item("assets/ssd1b_addembed.ndw", 20_981_936, "eb3d5671fc56962110d5591a01d8167324785823088bcc6570fee371a5f881bd"),
        Item("assets/video_structure.ndw", 4_402_736, "dc937773f691f54ba4b664964992e15d805f55c1495d8a5c09481779bf11cbf7"),
        Item("quicksrm2x_v79.bin", 377_880, "ed68c4f6087d33fdcdde7fbee0b677890770f5f000cfa114dd641a74636edd25"),
    )
    private val imageItems = listOf(
        Item("clipl_v79.bin", 233_993_824, "70f33dd9861dd4c55e94cf9d712b8065e5207f22e0c8a9abc2d213d8fa2424e9"),
        Item("ssd1bvaedec_v79.bin", 85_467_216, "562bf3c50d9ae6e7e9c9c2f6b9646d59512e511a0de22b7c5e8ebccfd861e90b"),
        Item("clipg_v79.bin", 1_402_277_416, "14b3eedffae9d043d8abb6109feb601b4039e377944ae7770e77dc839fcd47cc"),
        Item("ssd1bunet_v79.bin", 1_358_184_480, "9e5e13d33edee384a1c4c742bfd2fe03c3be5500beb4c190b738e0dee628ab0a"),
    )
    private val videoItems = listOf(
        Item("vaedecsn_v79.bin", 12_104_632, "8e4f6932a1868c95931852986b9d1ad34df37d21b872921be5cb80891e41bd3b"),
        Item("vaeenc_v79.bin", 41_667_768, "16ea108929fdd311179a1317c77542926986b3225c377cf3275bf2218ceb1c65"),
        Item("cliplp_v79.bin", 249_451_112, "135afbb0de6d9d02f6808c135f6ad29654a561b1228e478f53fd74035451a91f"),
        Item("distilt5f_v79.bin", 260_050_504, "5a359f74ca88ea3d382e9045a2a2020749ad3fac6b79851cb3f0987430d1d17b"),
        Item("ctxadaptfp16_v79.bin", 260_531_784, "3a36983433862425e84375d09696f42d7c5f08ffdb93ab775955b16ab9f38be0"),
        Item("mmdit_s0fs_v79.bin", 1_525_163_128, "2e8f1424946b685dcf452645195d3b07e7a3c3a4319ec5477d6acc7d043799c3"),
        Item("mmdit_s1fs_v79.bin", 1_533_523_064, "ffde0039df8dfacd7bd45d272f710a7ba8d6e26cd1b117511bfa78932c00a78b"),
        Item("mmdit_s2fs_v79.bin", 1_573_344_888, "1c3a469b8035809a7ef49e767ab2a1bf9c6268c705c01175e11b65db8713bf52"),
    )

    private fun items(pack: Pack) =
        if (pack == Pack.IMAGE) baseItems + imageItems else baseItems + imageItems + videoItems

    private fun place(context: Context, item: Item) =
        File(if (item.table) NdFiles.tables(context) else NdFiles.models(context), item.name)

    private fun partial(context: Context, item: Item) = File(place(context, item).path + ".part")

    private fun seal(file: File) = File(file.parentFile, file.name + ".sha256")

    private fun present(context: Context, item: Item): Boolean {
        val file = place(context, item)
        return file.isFile && file.length() == item.size &&
            runCatching { seal(file).readText() }.getOrNull() == item.sha
    }

    // ---------------------------------------------------------------- the phone

    /** The chip as the phone names it, to show next to the verdict. */
    fun chip(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL
        else Build.HARDWARE

    /**
     * Whether this phone carries the one chip the published models were compiled for
     * (Snapdragon 8 Elite, SM8750). It is a cheap gate to decide whether to offer the download
     * at all; the proof is [probe], which runs once the small files are in place.
     */
    fun chipSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Build.SOC_MODEL.startsWith("SM8750")

    // ---------------------------------------------------------------- the files

    fun totalBytes(pack: Pack): Long = items(pack).sumOf { it.size }

    /** Bytes still to fetch for [pack]; what a stopped download already brought is discounted. */
    fun missingBytes(context: Context, pack: Pack): Long = items(pack).sumOf { item ->
        if (present(context, item)) 0L
        else (item.size - partial(context, item).length()).coerceAtLeast(0L)
    }

    fun ready(context: Context, pack: Pack): Boolean = items(pack).all { present(context, it) }

    /** Bytes the generator holds on this phone, partial downloads included. */
    fun storedBytes(context: Context): Long =
        NdFiles.root(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private val fetching = AtomicBoolean(false)

    /** Whether a [download] is running right now. */
    fun downloading(): Boolean = fetching.get()

    private fun onWifi(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    /**
     * Fetches what [pack] still lacks. It continues files a previous call left half way, checks
     * every file against its SHA-256 and can be called again after a failure or a stop.
     *
     * The small files come first and [probe] runs right after them, so a phone that cannot load
     * the models finds out before the gigabytes, not after.
     *
     * @param progress bytes in place and bytes in total, for the whole pack.
     * @throws Unavailable when the phone cannot run the generator.
     * @throws IOException when the network or the storage fails; calling again resumes.
     * @throws CancellationException when [cancelled] answers true.
     */
    fun download(
        context: Context, pack: Pack, wifiOnly: Boolean,
        cancelled: () -> Boolean = { false }, progress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        if (!chipSupported()) throw Unavailable("Este teléfono no puede generar: hace falta un Snapdragon 8 Elite")
        if (!fetching.compareAndSet(false, true)) throw Unavailable("Ya hay una descarga en curso")
        try {
            val app = context.applicationContext
            val wanted = items(pack)
            val total = wanted.sumOf { it.size }
            val root = NdFiles.root(app)
            if (!NdFiles.tables(app).isDirectory && !NdFiles.tables(app).mkdirs()) throw IOException("No se pudo crear la carpeta")
            if (!NdFiles.models(app).isDirectory && !NdFiles.models(app).mkdirs()) throw IOException("No se pudo crear la carpeta")
            for (item in wanted) partial(app, item).let { if (it.length() > item.size) it.delete() }
            val missing = missingBytes(app, pack)
            if (root.usableSpace < missing + MARGIN) {
                throw IOException("Falta espacio: se necesitan %.1f GB libres".format((missing + MARGIN) / 1e9))
            }
            var done = total - missing
            progress(done, total)
            var probed = false
            for (item in wanted) {
                if (!item.table && item.name != PROBE + "_" + NdFiles.HTP_ARCH + ".bin" && !probed) {
                    probe(app)?.let { throw Unavailable("Este teléfono no pudo cargar los modelos: $it") }
                    probed = true
                }
                if (present(app, item)) continue
                val target = place(app, item)
                val part = partial(app, item)
                val before = part.length()
                fetch(app, item, part, wifiOnly, cancelled) { inFile -> progress(done - before + inFile, total) }
                if (part.length() != item.size || sha256(part) != item.sha) {
                    part.delete()
                    throw IOException("Tamaño o SHA-256 incorrecto: " + item.name)
                }
                seal(target).delete()
                target.delete()
                if (!part.renameTo(target)) throw IOException("No se pudo guardar " + item.name)
                seal(target).writeText(item.sha)
                done += item.size - before
                progress(done, total)
            }
        } finally {
            fetching.set(false)
        }
    }

    /** One file, with resume and up to four attempts in a row that bring nothing. */
    private fun fetch(
        context: Context, item: Item, part: File, wifiOnly: Boolean,
        cancelled: () -> Boolean, progress: (Long) -> Unit,
    ) {
        var idle = 0
        while (part.length() < item.size) {
            if (cancelled()) throw CancellationException("Descarga detenida")
            if (wifiOnly && !onWifi(context)) throw IOException("Descarga solo con Wi-Fi: conecta el teléfono a Wi-Fi")
            val start = part.length()
            try {
                transfer(SOURCE + item.path, part, item.size, cancelled, progress)
            } catch (e: IOException) {
                if (part.length() > start) idle = 0 else if (++idle >= 4) throw e
                Thread.sleep(1500L * (idle + 1))
            }
        }
    }

    private fun transfer(
        address: String, part: File, size: Long, cancelled: () -> Boolean, progress: (Long) -> Unit,
    ) {
        val from = part.length()
        var url = URL(address)
        repeat(6) {
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 20_000
                connection.readTimeout = 45_000
                connection.setRequestProperty("User-Agent", "Clipoteca-Android/" + BuildConfig.VERSION_NAME)
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (from > 0) connection.setRequestProperty("Range", "bytes=$from-")
                val status = connection.responseCode
                if (status in 300..399) {
                    val next = connection.getHeaderField("Location") ?: throw IOException("Redirección sin destino")
                    url = URL(url, next)
                    if (url.protocol != "https") throw IOException("Redirección fuera de HTTPS")
                    return@repeat
                }
                // A server that ignores the range answers 200 with the whole file: start over.
                val offset = when (status) {
                    HttpURLConnection.HTTP_PARTIAL -> {
                        val range = connection.getHeaderField("Content-Range").orEmpty()
                        if (!range.startsWith("bytes $from-")) throw IOException("Respuesta de rango inesperada")
                        from
                    }
                    HttpURLConnection.HTTP_OK -> 0L
                    else -> throw IOException("Descarga HTTP $status")
                }
                RandomAccessFile(part, "rw").use { out ->
                    out.setLength(offset)
                    out.seek(offset)
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(1 shl 16)
                        var written = offset
                        var told = offset
                        while (true) {
                            if (cancelled()) throw CancellationException("Descarga detenida")
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (written + n > size) throw IOException("El archivo es más grande de lo esperado")
                            out.write(buffer, 0, n)
                            written += n
                            if (written - told >= 4_000_000L) { told = written; progress(written) }
                        }
                        progress(written)
                    }
                }
                return
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Demasiadas redirecciones")
    }

    /** Deletes every downloaded file. */
    fun remove(context: Context) {
        if (fetching.get()) throw Unavailable("Hay una descarga en curso")
        release()
        val root = NdFiles.root(context.applicationContext)
        if (root.exists() && !root.deleteRecursively()) throw IOException("No se pudieron borrar los modelos")
    }

    // ---------------------------------------------------------------- the engine

    private val lock = Any()
    private var runner: QnnRunner? = null

    private fun runner(context: Context): QnnRunner =
        runner ?: QnnRunner(context.applicationContext).also { runner = it }

    private fun reason(e: Throwable): String = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    /**
     * Brings the NPU up and loads the smallest graph. Answers null when it works and the reason
     * when it does not. It needs the small files of [download].
     */
    fun probe(context: Context): String? = synchronized(lock) {
        try {
            val runner = runner(context)
            runner.handleOf(PROBE)
            runner.release(PROBE)
            null
        } catch (e: Throwable) {
            reason(e)
        }
    }

    private fun ensure(context: Context, pack: Pack) {
        if (!chipSupported()) throw Unavailable("Este teléfono no puede generar: hace falta un Snapdragon 8 Elite")
        if (!ready(context, pack)) throw Unavailable("Faltan modelos por descargar")
    }

    /**
     * One picture of [WIDTH] x [HEIGHT] from a description in English. About two seconds once the
     * models are loaded; the first call also loads them. The models stay loaded for the next
     * picture, so call [release] when the batch is over.
     */
    fun image(
        context: Context, prompt: String, seed: Long = 0L,
        log: (String) -> Unit = {}, step: (Int, Int) -> Unit = { _, _ -> },
    ): Bitmap = synchronized(lock) {
        ensure(context, Pack.IMAGE)
        val app = context.applicationContext
        try {
            FirstFrame(app, runner(app), log).generate(prompt, seed, step)
        } catch (e: Throwable) {
            releaseQuietly()
            if (e is CancellationException) throw e
            throw Unavailable("No se pudo generar la imagen: " + reason(e), e)
        }
    }

    /** Generations needed to cover [seconds]: the first gives [FIRST_FRAMES], each next [NEXT_FRAMES]. */
    fun parts(seconds: Double): Int {
        val frames = kotlin.math.ceil(seconds * FPS).toInt().coerceAtLeast(1)
        return if (frames <= FIRST_FRAMES) 1 else 1 + (frames - FIRST_FRAMES + NEXT_FRAMES - 1) / NEXT_FRAMES
    }

    /**
     * A clip of at least [seconds] seconds written to [target] as H.264 at [WIDTH] x [HEIGHT] and
     * [FPS] frames per second. Each generation gives about two seconds; longer clips chain several,
     * each one continuing from the last frame of the one before. About twenty seconds of work per
     * generation.
     *
     * @param first animates this picture instead of generating a first frame from the text.
     * @param progress fraction done, from 0 to 1, and the part in progress counted from 1.
     * @return the duration written, in seconds.
     * @throws CancellationException when [cancelled] answers true; [target] is removed.
     */
    fun clip(
        context: Context, prompt: String, seconds: Double, target: File, seed: Long = 0L,
        first: Bitmap? = null, cancelled: () -> Boolean = { false },
        log: (String) -> Unit = {}, progress: (Float, Int) -> Unit = { _, _ -> },
    ): Double = synchronized(lock) {
        ensure(context, Pack.VIDEO)
        val app = context.applicationContext
        val parts = parts(seconds)
        target.parentFile?.mkdirs()
        val writer = try {
            VideoWriter(target, WIDTH, HEIGHT, FPS)
        } catch (e: Throwable) {
            throw Unavailable("No se pudo abrir el codificador de video: " + reason(e), e)
        }
        var carried: Bitmap? = null
        val hold = ToneHold()
        val buffer = IntArray(WIDTH * HEIGHT)
        try {
            for (part in 0 until parts) {
                if (cancelled()) throw CancellationException("Generación detenida")
                progress(part.toFloat() / parts, part + 1)
                val start = carried ?: first
                val result = Video(app, runner(app), log).generate(prompt, seed + part, start) { what, i, n ->
                    if (cancelled()) throw CancellationException("Generación detenida")
                    if (what.startsWith("MMDiT") && n > 0) {
                        progress((part + 0.05f + 0.85f * i / n) / parts, part + 1)
                    }
                }
                val frames = result.frames
                check(frames.isNotEmpty()) { "la generación no entregó cuadros" }
                // Each part comes out darker towards its end and the next one starts from its last frame:
                // every frame is brought back to the brightness of the first one, and what is handed
                // over is the corrected frame.
                hold.startPart()
                var last: Bitmap? = null
                var exponent = 1.0
                for (index in frames.indices) {
                    val frame = frames[index]
                    val shown = retoned(frame, hold, buffer) { exponent = it }
                    if (shown !== frame) frame.recycle()
                    // The first frame of a chained part repeats the last frame of the part before it.
                    if (part == 0 || index > 0) writer.add(shown)
                    if (index == frames.lastIndex) last = shown else shown.recycle()
                }
                log("tone hold: part ${part + 1} ends at exponent " + String.format(java.util.Locale.ROOT, "%.2f", exponent))
                carried?.recycle()
                carried = last
            }
            val written = writer.frames
            writer.close()
            progress(1f, parts)
            written.toDouble() / FPS
        } catch (e: Throwable) {
            try { writer.close() } catch (_: Throwable) { }
            target.delete()
            releaseQuietly()
            if (e is CancellationException) throw e
            throw Unavailable("No se pudo generar el video: " + reason(e), e)
        } finally {
            carried?.recycle()
        }
    }

    /**
     * [frame] at the brightness [hold] keeps, or [frame] itself when there is nothing to change.
     * [buffer] is scratch space; [used] receives the exponent applied.
     */
    private fun retoned(frame: Bitmap, hold: ToneHold, buffer: IntArray, used: (Double) -> Unit): Bitmap {
        val width = frame.width
        val height = frame.height
        val pixels = if (buffer.size == width * height) buffer else IntArray(width * height)
        frame.getPixels(pixels, 0, width, 0, 0, width, height)
        val histogram = IntArray(256)
        // Every seventh pixel is plenty for a mean, and seven does not divide the width into columns.
        var sample = 0
        while (sample < pixels.size) {
            val p = pixels[sample]
            histogram[(299 * (p shr 16 and 255) + 587 * (p shr 8 and 255) + 114 * (p and 255) + 500) / 1000]++
            sample += 7
        }
        val exponent = hold.next(histogram)
        used(exponent)
        if (kotlin.math.abs(exponent - 1.0) < 0.01) return frame
        val table = ToneHold.table(exponent)
        for (i in pixels.indices) {
            val p = pixels[i]
            pixels[i] = (p and -0x1000000) or (table[p shr 16 and 255] shl 16) or
                (table[p shr 8 and 255] shl 8) or table[p and 255]
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun releaseQuietly() {
        try { runner?.releaseAll() } catch (_: Throwable) { }
    }

    /**
     * Frees the models the generator keeps loaded (up to about 3 GB after pictures). Call it when
     * a batch of generations is over and before rendering. It waits for a generation in progress.
     */
    fun release() = synchronized(lock) { releaseQuietly() }
}
