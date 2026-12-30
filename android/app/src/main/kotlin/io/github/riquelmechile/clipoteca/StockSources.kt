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
    FALLBACK("Biblioteca y después fuentes"),
    BANKS("Solo fuentes")
}

internal class StockError(message: String) : IllegalArgumentException(message)

internal val STOCK_USER_AGENT = "Clipoteca Android/${BuildConfig.VERSION_NAME} " +
    "(https://github.com/riquelmechile/clipoteca-comunitaria)"

internal fun encoded(value: String): String = URLEncoder.encode(value, "UTF-8")

internal suspend fun bankRequest(
    address: String,
    headers: Map<String, String>,
    body: String? = null,
    timeout: Int = 20000,
): String =
    withContext(Dispatchers.IO) {
        val connection = URL(address).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = timeout
            connection.setRequestProperty("User-Agent", STOCK_USER_AGENT)
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
            }
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) connection.outputStream.use { it.write(body.toByteArray()) }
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
    open val requiresKey: Boolean = true
    open fun cacheOrientation(orientation: String): String = orientation
    open suspend fun hydrate(clip: StockClip): StockClip = clip

    suspend fun search(query: String, orientation: String): List<StockClip> = withContext(Dispatchers.IO) {
        require(!requiresKey || key.isNotBlank()) { "Configura la clave en Motores" }
        val normalized = query.trim().take(100)
        if (normalized.isBlank()) return@withContext emptyList()
        cache.mkdirs()
        val file = File(cache, hash(name + "\n" + normalized + "\n" + cacheOrientation(orientation)) + ".json")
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
            key.isBlank() || (!serialized.contains(key) && !serialized.contains(encoded(key)))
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
        require(!requiresKey || key.isNotBlank()) { "Configura la clave en Motores" }
        // Explicitly test the current key, not a response cached under an older credential.
        return fetch("naturaleza", "landscape").isNotEmpty()
    }

    override suspend fun resolve(query: String): String {
        for (candidate in search(query, "landscape")) {
            val clip = hydrate(candidate)
            StockClips.choose(clip.files, "landscape")?.let { return it.url }
        }
        throw StockError("No se encontraron clips")
    }
}

internal class PexelsSource(context: Context, key: String) : StockSource(context, key, "Pexels") {
    override suspend fun fetch(query: String, orientation: String): List<StockClip> {
        val url = "https://api.pexels.com/v1/videos/search?query=" + encoded(query) +
            "&orientation=" + orientation + "&size=medium&locale=es-ES&per_page=40"
        return StockClips.pexels(Json.parseToJsonElement(bankRequest(url, mapOf("Authorization" to key))))
    }
}

internal class PixabaySource(context: Context, key: String) : StockSource(context, key, "Pixabay") {
    override fun cacheOrientation(orientation: String) = ""
    override suspend fun fetch(query: String, orientation: String): List<StockClip> {
        val url = "https://pixabay.com/api/videos/?key=" + encoded(key) + "&q=" + encoded(query) +
            "&lang=es&video_type=film&safesearch=true&per_page=40&order=popular"
        return StockClips.pixabay(Json.parseToJsonElement(bankRequest(url, emptyMap())))
    }
}

internal data class ResolvedClip(val file: File, val credit: ClipCredit)

internal class ClipPool(private val context: Context, settings: EngineSettings,
    private val convertHls: suspend (File, File, VideoFormat) -> Unit,
    private val progress: (String) -> Unit = {}) {
    private val mode = settings.clipMode()
    private val library = Library(context)
    val warnings = linkedSetOf<String>()
    private val metered = settings.get("stock", "wifiOnly", "true") == "true" &&
        context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
    private val banks = if (mode == ClipMode.LIBRARY || metered) emptyList() else buildList {
        for (spec in SourceSpec.entries) {
            if (!settings.sourceEnabled(spec)) continue
            val key = try {
                if (spec.requiresKey) settings.key(spec.name) else ""
            } catch (_: Exception) {
                warnings += "${spec.label}: no se pudo recuperar la clave"
                continue
            }
            if (!spec.requiresKey || key.isNotBlank()) add(spec.create(context, key))
        }
    }
    init {
        if (metered && mode != ClipMode.LIBRARY) warnings += "Fuentes externas: red de uso medido"
    }
    private val memory = mutableMapOf<Triple<String, String, String>, List<StockClip>>()

    private val hydrated = mutableMapOf<String, StockClip>()
    private val candidatesByBank = mutableMapOf<String, MutableSet<String>>()
    private var deadline = 0L

    fun beginScene() {
        candidatesByBank.clear()
        deadline = android.os.SystemClock.elapsedRealtime() + 60_000
    }

    suspend fun resolve(
        queries: List<String>,
        remaining: Long,
        used: MutableSet<String>,
        format: VideoFormat,
        dir: File,
        scene: String,
        previous: ResolvedClip?,
        phrases: List<String> = queries,
        excluded: Set<String> = emptySet(),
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
                        selectedCredit = { credit = it }, excluded = excluded,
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
            for (size in sizes) for (bank in banks) for (direction in orientations) for (term in phrases.distinct()) {
                if (android.os.SystemClock.elapsedRealtime() >= deadline) {
                    warnings += "Presupuesto de búsqueda agotado para $scene"
                    return null
                }
                progress(bank.name)
                val candidates = try {
                    val cacheKey = Triple(bank.name, term, bank.cacheOrientation(direction))
                    memory[cacheKey] ?: bank.search(term, direction).also { memory[cacheKey] = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: StockError) {
                    warning = bank.name + ": " + e.message.orEmpty()
                    warnings += requireNotNull(warning)
                    continue
                } catch (_: Exception) {
                    warning = bank.name + ": respuesta inválida o sin red"
                    warnings += requireNotNull(warning)
                    continue
                }
                for (candidate in candidates) {
                    if (!RenderReuse.allowed(candidate.credit, excluded)) continue
                    if (!allowRepeat && candidate.credit.key in used) continue
                    if (candidate.seconds > 0 && candidate.seconds * 1000 < size) continue
                    val seen = candidatesByBank.getOrPut(bank.name) { mutableSetOf() }
                    if (candidate.credit.key !in seen && seen.size >= 4) continue
                    seen.add(candidate.credit.key)
                    if (android.os.SystemClock.elapsedRealtime() >= deadline) return null
                    val clip = try {
                        hydrated[candidate.credit.key] ?: bank.hydrate(candidate).also {
                            hydrated[candidate.credit.key] = it
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        warnings += bank.name + ": no se pudo resolver el archivo"
                        continue
                    }
                    val file = StockClips.choose(clip.files, direction) ?: continue
                    if (!attempted.add(file.url)) continue
                    if (android.os.SystemClock.elapsedRealtime() >= deadline) return null
                    val local = File.createTempFile("stock-", ".mp4", dir)
                    var success = false
                    try {
                        require(StatFs(dir.path).availableBytes > StockClips.MAX_BYTES + 32L * 1024 * 1024)
                        if (file.hls) {
                            val ts = File.createTempFile("stock-", ".ts", dir)
                            try {
                                val seconds = downloadHls(file, ts, remaining / 1000.0, deadline)
                                require(seconds * 1000 >= minOf(size, 38_000L))
                                local.delete()
                                convertHls(ts, local, format)
                            } finally {
                                ts.delete()
                            }
                        } else if (file.hosts.isNotEmpty()) {
                            scopedDownload(file, local, deadline)
                        } else {
                            request(file.url) { input ->
                                local.outputStream().use { copyBounded(input, it, StockClips.MAX_BYTES) }
                            }
                        }
                        require(durationMs(local) >= if (file.hls) minOf(size, 38_000L) else size)
                        used.add(clip.credit.key)
                        success = true
                        return ResolvedClip(local, clip.credit)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        warning = bank.name + ": no se pudo descargar un clip válido"
                        warnings += requireNotNull(warning)
                    } finally {
                        if (!success) local.delete()
                    }
                }
            }
            return null
        }
        fromLibrary(false)?.let { return@withContext it }
        fromBanks(false)?.let { return@withContext it }
        if (previous != null && RenderReuse.allowed(previous.credit, excluded) &&
            previous.file.isFile && durationMs(previous.file) >= minimum) {
            return@withContext previous
        }
        fromLibrary(true)?.let { return@withContext it }
        fromBanks(true)?.let { return@withContext it }
        if (excluded.isNotEmpty()) throw StockError(
            "No quedan más clips para esta escena: cambia el término o activa otra fuente"
        )
        val detail = warning?.let { " ($it)" }.orEmpty()
        throw StockError(
            "Escena $scene: sin clips$detail. Cambia el término, activa un banco o usa un medio propio."
        )
    }
}

