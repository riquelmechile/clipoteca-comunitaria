package io.github.riquelmechile.clipoteca

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal const val BASE = "https://clipoteca-worker.clipoteca.workers.dev"
internal const val MODEL_SHA = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"
internal const val MODEL_SIZE = 128774318L
internal const val MODEL_URL = "https://github.com/riquelmechile/clipoteca-comunitaria/releases/download/models-v1/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
private const val VIDEO_LIMIT=100L*1024*1024

internal fun hash(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it)}
internal suspend fun copyBounded(
    input: InputStream,
    output: OutputStream,
    limit: Long,
    progress: (Long) -> Unit = {}
) {
    val buf = ByteArray(65536)
    var total = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = input.read(buf)
        if (n < 0) break
        total += n
        require(total <= limit) { "Archivo excede límite" }
        output.write(buf, 0, n)
        progress(total)
    }
}
internal class DownloadHttpException(val status: Int) : java.io.IOException("Descarga HTTP " + status)

internal suspend fun request(url: String, body: String? = null, consume: suspend (InputStream) -> Unit) {
    require(URL(url).protocol=="https")
    var address=url
    repeat(6) {
        currentCoroutineContext().ensureActive()
        val connection=(URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 20000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", STOCK_USER_AGENT)
            if (body != null) {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if(body!=null)connection.outputStream.use { it.write(body.toByteArray()) }
            val status=connection.responseCode
            if(status in 300..399 && body==null) {
                address=URL(URL(address),connection.getHeaderField("Location") ?: error("Redirección inválida")).toString()
                require(URL(address).protocol=="https")
            } else {
                if (status != 200) throw DownloadHttpException(status)
                connection.inputStream.use { consume(it) }
                return
            }
        } finally { connection.disconnect() }
    }
    error("Demasiadas redirecciones")
}
internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal data class LibraryClip(
    val id: String,
    val url: String,
    val duration: Double,
    val pixels: Long,
    val bytes: Long,
    val sha: String,
    val credit: ClipCredit,
    val text: String = "",
    val title: String = "",
    val originText: String = "",
    val description: String = "",
)

class Library(private val context: Context) : FuenteClips {
    override val capabilities = Capabilities(true, false, false)

    override suspend fun resolve(query: String): String =
        resolve(listOf(query), 0L, mutableSetOf(), query, null)

    private val searches = mutableMapOf<String, List<LibraryClip>>()

    internal suspend fun search(query: String): List<LibraryClip> {
        searches[query]?.let { return it }
        val response = ByteArrayOutputStream()
        val address = BASE + "/v1/clips?q=" + encoded(query) + "&limit=20"
        // No redirects: the catalog must be read from the configured HTTPS host.
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 20000
            connection.setRequestProperty("User-Agent", STOCK_USER_AGENT)
            when (val status = connection.responseCode) {
                401, 403 -> throw StockError("La biblioteca rechazó la consulta (HTTP $status)")
                429 -> throw StockError("Límite de peticiones alcanzado")
                200 -> connection.inputStream.use { copyBounded(it, response, 1024 * 1024) }
                else -> throw StockError("La biblioteca rechazó la consulta (HTTP $status)")
            }
        } finally {
            connection.disconnect()
        }
        val clips = Json.parseToJsonElement(response.toString("UTF-8"))
            .jsonObject.getValue("items").jsonArray
        return clips.mapNotNull { element ->
            runCatching {
                val clip = element.jsonObject
                val media = clip.getValue("media").jsonObject
                val url = clip.getValue("storage").jsonObject.getValue("asset_url").jsonPrimitive.content
                LibraryClip(
                    clip.getValue("id").jsonPrimitive.content,
                    url,
                    media.getValue("duration_seconds").jsonPrimitive.double,
                    media.getValue("width").jsonPrimitive.long * media.getValue("height").jsonPrimitive.long,
                    media.getValue("size_bytes").jsonPrimitive.long,
                    media.getValue("sha256").jsonPrimitive.content.lowercase(),
                    ClipCredit(
                        "Biblioteca de Clipoteca", clip.getValue("id").jsonPrimitive.content,
                        origin = (clip["source"] as? JsonObject)?.get("provider")?.jsonPrimitive
                            ?.contentOrNull.orEmpty()
                    ),
                    clipText(clip["title"], clip["description"], clip["tags"],
                        (clip["source"] as? JsonObject)?.get("source_title")),
                    title = clipTitle(clip),
                    originText = (clip["source"] as? JsonObject)?.let { source ->
                        clipText(source["source_title"], source["commons_category"], source["commons_place_aliases"])
                    }.orEmpty(),
                    description = clipDescription(clip),
                )
            }.getOrNull()
        }.also { searches[query] = it }
    }

    internal suspend fun download(clip: LibraryClip, minimumMs: Long): File {
        require(clip.bytes in 1..VIDEO_LIMIT && clip.sha.matches(Regex("[a-f0-9]{64}")))
        val dir = File(context.cacheDir, "clips").apply { mkdirs() }
        val target = File(dir, clip.sha + ".mp4")
        if (!target.isFile || target.length() != clip.bytes || sha256(target) != clip.sha) {
            target.delete()
            val part = File.createTempFile("clip-", ".part", dir)
            try {
                request(clip.url) { input ->
                    part.outputStream().use { copyBounded(input, it, clip.bytes) }
                }
                require(part.length() == clip.bytes && sha256(part) == clip.sha) {
                    "Clip con tamaño o SHA-256 incorrecto"
                }
                require(part.renameTo(target)) { "No se pudo guardar clip" }
            } finally {
                part.delete()
            }
        }
        require(durationMs(target) >= minimumMs) { "Duración real insuficiente" }
        target.setLastModified(System.currentTimeMillis())
        var total = 0L
        for (file in dir.listFiles().orEmpty().filter { it.extension == "mp4" }
            .sortedByDescending { it.lastModified() }) {
            total += file.length()
            if (total > 300L * 1024 * 1024 && file != target) file.delete()
        }
        return target
    }

    suspend fun resolve(
        queries: List<String>,
        minimumMs: Long,
        used: MutableSet<String>,
        scene: String,
        renderDir: File?,
        excluded: Set<String> = emptySet(),
        selectedId: (String) -> Unit = {},
        allowRepeated: Boolean = true,
        selectedCredit: (ClipCredit) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        val repeated = linkedMapOf<String, LibraryClip>()
        val attempted = mutableSetOf<String>()
        suspend fun attempt(clip: LibraryClip): String? {
            if (!attempted.add(clip.id)) return null
            return try {
                val cached = download(clip, minimumMs)
                val result = if (renderDir == null) cached else {
                    val local = File.createTempFile("library-", ".mp4", renderDir)
                    cached.inputStream().use { input ->
                        local.outputStream().use { copyBounded(input, it, clip.bytes) }
                    }
                    local
                }
                used.add(clip.credit.key)
                selectedId(clip.id)
                selectedCredit(clip.credit)
                result.absolutePath
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        for (query in queries.map { it.trim() }.filter {
            it.length in 1..200 && SearchTerms.detectLanguage(it) in listOf("es", "en")
        }.distinct()) {
            currentCoroutineContext().ensureActive()
            val candidates = search(query)
                .filter { it.duration.isFinite() && it.duration * 1000 >= minimumMs }
                .sortedByDescending { it.pixels }
            for (clip in candidates) {
                if (clip.id in excluded || !RenderReuse.allowed(clip.credit, excluded)) continue
                if (clip.credit.key in used) repeated.putIfAbsent(clip.id, clip)
                else attempt(clip)?.let { return@withContext it }
            }
        }
        if (allowRepeated) {
            for (clip in repeated.values) attempt(clip)?.let { return@withContext it }
        }
        throw IllegalArgumentException(
            "Escena $scene: no hay un clip válido de duración suficiente. Cambia el término o usa un medio propio."
        )
    }
}

internal fun searchTermsFor(input: Input): Map<String, List<String>> {
    if (input.searchTerms.isNotEmpty()) return SearchTerms.expand(input.searchTerms)
    val q = input.scene.query
    val manual = q != null && q.es == listOf(input.search.take(80)) && q.en == q.es
    return if (manual || q == null) SearchTerms.expand(mapOf(
        SearchTerms.detectLanguage(input.search) to listOf(input.search.trim()),
    )) else SearchTerms.expand(mapOf("es" to q.es, "en" to q.en))
}

internal fun phrasesFor(input: Input): List<String> =
    listOf(input.search) + input.scene.query?.es.orEmpty() + input.scene.query?.en.orEmpty()

internal fun queriesFor(input: Input): List<String> {
    val stop = setOf("para", "como", "desde", "entre", "sobre", "del", "los", "las", "una", "con", "the", "and")
    val words = Regex("[\\p{L}\\p{N}]+").findAll(input.search).map { it.value }
        .filter { it.length >= 3 && it.lowercase() !in stop }.toList()
    return phrasesFor(input) + words
}

class OwnMedia(
    private val context: Context, private val input: Input, private val dir: File,
    private val format: VideoFormat = VideoFormat.VERTICAL
) : FuenteClips {
    override val capabilities=Capabilities(false,false,false)
    override suspend fun resolve(query:String):String=withContext(Dispatchers.IO) {
        val uri=requireNotNull(input.uri){"Selecciona medio propio"}
        if (input.source == Source.VIDEO) uri.toString()
        else cleanPhoto(context, uri, dir, input.framing, format).absolutePath
    }
}

private fun cleanPhoto(context: Context, uri: Uri, dir: File, framing: String, format: VideoFormat): File {
    val resolver = context.contentResolver
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    require(opts.outWidth > 0 && opts.outHeight > 0) { "Foto ilegible" }
    val exif = resolver.openInputStream(uri)?.use { ExifInterface(it) } ?: error("Foto ilegible")
    val swapped = exif.rotationDegrees % 180 != 0
    val originalWidth = if (swapped) opts.outHeight else opts.outWidth
    val originalHeight = if (swapped) opts.outWidth else opts.outHeight
    val scale = Motion.framing(originalWidth, originalHeight, format.photoWidth, format.photoHeight, framing)
    var sample = 1
    while (sample < (1 shl 29) &&
        (originalWidth.toLong() / sample * (originalHeight / sample) > 12_000_000L ||
            scale * sample * 2 <= 1.0)) {
        sample *= 2
    }
    val photo = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("Foto ilegible")
    val matrix=Matrix().apply { if(exif.isFlipped)postScale(-1f,1f);postRotate(exif.rotationDegrees.toFloat()) }
    val rotated=Bitmap.createBitmap(photo,0,0,photo.width,photo.height,matrix,true)
    // Conserva resolución para el zoom máximo sin ampliar la foto original.
    val desiredWidth = format.photoWidth
    val desiredHeight = format.photoHeight
    val desiredScale = Motion.framing(rotated.width, rotated.height, desiredWidth, desiredHeight, framing)
    val factor = minOf(1.0, 1.0 / desiredScale)
    val width = (desiredWidth * factor).toInt().coerceAtLeast(1)
    val height = (desiredHeight * factor).toInt().coerceAtLeast(1)
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        val canvas=Canvas(out);canvas.drawColor(Color.rgb(11,23,49))
        val scale=Motion.framing(rotated.width, rotated.height, width, height, framing).toFloat()
        val w=rotated.width*scale;val h=rotated.height*scale
        canvas.drawBitmap(rotated,null,RectF((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2),Paint(Paint.FILTER_BITMAP_FLAG))
        return File.createTempFile("photo-",".png",dir).also { file->file.outputStream().use { check(out.compress(Bitmap.CompressFormat.PNG,100,it)) } }
    } finally { out.recycle(); if(rotated!==photo)rotated.recycle();photo.recycle() }
}
internal fun durationMs(file:File):Long {
    val retriever=MediaMetadataRetriever()
    return try { retriever.setDataSource(file.path);retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: error("Duración ilegible") }
    finally { retriever.release() }
}

internal fun durationMs(context: Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?: error("Duración ilegible")
    } finally {
        retriever.release()
    }
}
