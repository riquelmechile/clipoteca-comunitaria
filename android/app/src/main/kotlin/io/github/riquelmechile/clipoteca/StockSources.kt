package io.github.riquelmechile.clipoteca

import android.content.Context
import android.os.StatFs
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

internal enum class ClipMode(val label: String) {
    LIBRARY("Solo biblioteca"),
    FALLBACK("Biblioteca y después bancos"),
    BANKS("Solo bancos")
}

internal class StockError(message: String) : IllegalArgumentException(message)

private fun encoded(value: String): String = URLEncoder.encode(value, "UTF-8")

private suspend fun bankRequest(address: String, headers: Map<String, String>): String =
    withContext(Dispatchers.IO) {
        val connection = URL(address).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 20000
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val status = connection.responseCode
            when (status) {
                401, 403 -> throw StockError("Clave inválida o sin permisos")
                429 -> {
                    val retry = connection.getHeaderField("Retry-After")?.toLongOrNull()
                    val reset = connection.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
                    val now = System.currentTimeMillis() / 1000
                    val seconds = retry ?: reset?.let { if (it > 1_000_000_000) it - now else it }
                    val extra = seconds?.takeIf { it >= 0 }?.let { " · quedan aproximadamente $it s" }.orEmpty()
                    throw StockError("Límite de peticiones alcanzado" + extra)
                }
                !in 200..299 -> throw StockError("El banco rechazó la consulta (HTTP $status)")
            }
            val out = ByteArrayOutputStream()
            connection.inputStream.use { copyBounded(it, out, 4L * 1024 * 1024) }
            out.toString("UTF-8")
        } catch (_: IOException) {
            // Do not surface exception messages: Pixabay's URL contains the API key.
            throw StockError("Sin red o el banco no respondió")
        } finally {
            connection.disconnect()
        }
    }

internal abstract class StockSource(
    private val context: Context,
    protected val key: String,
    val name: String,
) : FuenteClips {
    override val capabilities = Capabilities(true, false, false)
    private val cache = File(context.cacheDir, "stock-search-v1")
    private val lifetime = 24 * 60 * 60 * 1000L

    protected abstract suspend fun fetch(query: String, orientation: String): List<StockClip>

    suspend fun search(query: String, orientation: String): List<StockClip> = withContext(Dispatchers.IO) {
        require(key.isNotBlank()) { "Configura la clave en Motores" }
        val normalized = query.trim().take(100)
        if (normalized.isBlank()) return@withContext emptyList()
        cache.mkdirs()
        val file = File(cache, hash(name + "\n" + normalized + "\n" + orientation) + ".json")
        val now = System.currentTimeMillis()
        fun fresh() = file.isFile && now - file.lastModified() in 0 until lifetime
        if (fresh() && file.length() <= 4L * 1024 * 1024) {
            runCatching { Json.decodeFromString<List<StockClip>>(file.readText()) }.getOrNull()?.let {
                return@withContext it
            }
        }
        cache.listFiles().orEmpty().filter { now - it.lastModified() >= lifetime }.forEach { it.delete() }
        val result = fetch(normalized, orientation).filter { clip ->
            // Only normalized records are stored. No request URLs, headers, or provider envelopes.
            val serialized = Json.encodeToString(StockClip.serializer(), clip)
            !serialized.contains(key) && !serialized.contains(encoded(key))
        }
        val part = File.createTempFile("search-", ".part", cache)
        try {
            part.writeText(Json.encodeToString(result))
            if (!part.renameTo(file)) throw StockError("No se pudo guardar la caché de búsquedas")
        } finally {
            part.delete()
        }
        result
    }

    suspend fun test(): Boolean {
        require(key.isNotBlank()) { "Configura la clave en Motores" }
        // Explicitly test the current key, not a response cached under an older credential.
        return fetch("naturaleza", "landscape").isNotEmpty()
    }

    override suspend fun resolve(query: String): String =
        StockClips.candidates(search(query, "landscape"), 100, "landscape").firstOrNull()?.second?.url
            ?: throw StockError("No se encontraron clips")
}

internal class PexelsSource(context: Context, key: String) : StockSource(context, key, "Pexels") {
    override suspend fun fetch(query: String, orientation: String): List<StockClip> {
        val url = "https://api.pexels.com/v1/videos/search?query=" + encoded(query) +
            "&orientation=" + orientation + "&size=medium&locale=es-ES&per_page=40"
        return StockClips.pexels(Json.parseToJsonElement(bankRequest(url, mapOf("Authorization" to key))))
    }
}

internal class PixabaySource(context: Context, key: String) : StockSource(context, key, "Pixabay") {
    override suspend fun fetch(query: String, orientation: String): List<StockClip> {
        val url = "https://pixabay.com/api/videos/?key=" + encoded(key) + "&q=" + encoded(query) +
            "&lang=es&video_type=film&safesearch=true&per_page=40&order=popular"
        return StockClips.pixabay(Json.parseToJsonElement(bankRequest(url, emptyMap())))
    }
}

internal data class ResolvedClip(val file: File, val credit: ClipCredit)

internal class ClipPool(private val context: Context, settings: EngineSettings) {
    private val mode = settings.clipMode()
    private val library = Library(context)
    private val banks = if (mode == ClipMode.LIBRARY) emptyList() else buildList {
        val pexels = settings.key("PEXELS")
        val pixabay = settings.key("PIXABAY")
        if (pexels.isNotBlank()) add(PexelsSource(context, pexels))
        if (pixabay.isNotBlank()) add(PixabaySource(context, pixabay))
    }
    private val memory = mutableMapOf<Triple<String, String, String>, List<StockClip>>()

    suspend fun resolve(
        queries: List<String>,
        remaining: Long,
        used: MutableSet<String>,
        format: VideoFormat,
        dir: File,
        scene: String,
        previous: ResolvedClip?,
    ): ResolvedClip = withContext(Dispatchers.IO) {
        val minimum = minOf(100L, remaining)
        val sizes = listOf(remaining, minimum).distinct()
        val orientation = StockClips.orientation(format)
        var warning: String? = null
        val terms = queries.map { it.trim().take(100) }.filter { it.isNotBlank() }.distinct()
        suspend fun fromLibrary(allowRepeat: Boolean): ResolvedClip? {
            if (mode == ClipMode.BANKS) return null
            for (size in sizes) {
                var credit: ClipCredit? = null
                try {
                    val path = library.resolve(
                        terms, size, used, scene, dir, allowRepeated = allowRepeat,
                        selectedCredit = { credit = it },
                    )
                    return ResolvedClip(File(path), requireNotNull(credit))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Try the next source; the final error names the scene.
                }
            }
            return null
        }
        suspend fun fromBanks(allowRepeat: Boolean): ResolvedClip? {
            val orientations = listOf(orientation, "landscape").distinct()
            val attempted = mutableSetOf<String>()
            for (size in sizes) for (direction in orientations) for (bank in banks) for (term in terms) {
                val candidates = try {
                    val cacheKey = Triple(bank.name, term, direction)
                    memory[cacheKey] ?: bank.search(term, direction).also { memory[cacheKey] = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: StockError) {
                    warning = bank.name + ": " + e.message.orEmpty()
                    continue
                } catch (_: Exception) {
                    warning = bank.name + ": respuesta inválida o sin red"
                    continue
                }
                for ((clip, file) in StockClips.candidates(candidates, size, direction)) {
                    if (!allowRepeat && clip.credit.key in used) continue
                    if (!attempted.add(file.url)) continue
                    val local = File.createTempFile("stock-", ".mp4", dir)
                    var success = false
                    try {
                        require(StatFs(dir.path).availableBytes > StockClips.MAX_BYTES + 32L * 1024 * 1024)
                        request(file.url) { input ->
                            local.outputStream().use { copyBounded(input, it, StockClips.MAX_BYTES) }
                        }
                        require(durationMs(local) >= size)
                        used.add(clip.credit.key)
                        success = true
                        return ResolvedClip(local, clip.credit)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        warning = bank.name + ": no se pudo descargar un clip válido"
                    } finally {
                        if (!success) local.delete()
                    }
                }
            }
            return null
        }
        fromLibrary(false)?.let { return@withContext it }
        fromBanks(false)?.let { return@withContext it }
        if (previous != null && previous.file.isFile && durationMs(previous.file) >= minimum) {
            return@withContext previous
        }
        fromLibrary(true)?.let { return@withContext it }
        fromBanks(true)?.let { return@withContext it }
        val detail = warning?.let { " ($it)" }.orEmpty()
        throw StockError(
            "Escena $scene: sin clips$detail. Cambia el término, activa un banco o usa un medio propio."
        )
    }
}

