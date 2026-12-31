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

    protected abstract suspend fun fetch(query: String, orientation: String, language: String): List<StockClip>
    open val requiresKey: Boolean = true
    open fun cacheOrientation(orientation: String): String = orientation
    open suspend fun hydrate(clip: StockClip): StockClip = clip

    suspend fun search(query: String, orientation: String, language: String = SearchTerms.detectLanguage(query)): List<StockClip> = withContext(Dispatchers.IO) {
        require(!requiresKey || key.isNotBlank()) { "Configura la clave en Motores" }
        val normalized = query.trim().take(100)
        if (normalized.isBlank()) return@withContext emptyList()
        cache.mkdirs()
        val file = File(cache, hash(name + "\n" + language + "\n" + normalized + "\n" + cacheOrientation(orientation)) + ".json")
        val now = System.currentTimeMillis()
        fun fresh() = file.isFile && now - file.lastModified() in 0 until lifetime
        if (fresh() && file.length() <= 4L * 1024 * 1024) {
            runCatching { Json.decodeFromString<List<StockClip>>(file.readText()) }.getOrNull()?.let {
                return@withContext it
            }
        }
        cache.listFiles().orEmpty().filter { now - it.lastModified() >= lifetime }.forEach { it.delete() }
        val result = fetch(normalized, orientation, language).filter { clip ->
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
        return fetch("naturaleza", "landscape", "es").isNotEmpty()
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
    override suspend fun fetch(query: String, orientation: String, language: String): List<StockClip> {
        val url = "https://api.pexels.com/v1/videos/search?query=" + encoded(query) +
            "&orientation=" + orientation + "&size=medium&per_page=40"
        return StockClips.pexels(Json.parseToJsonElement(bankRequest(url, mapOf("Authorization" to key))))
    }
}

internal class PixabaySource(context: Context, key: String) : StockSource(context, key, "Pixabay") {
    override fun cacheOrientation(orientation: String) = ""
    override suspend fun fetch(query: String, orientation: String, language: String): List<StockClip> {
        val url = "https://pixabay.com/api/videos/?key=" + encoded(key) + "&q=" + encoded(query) +
            "&lang=" + encoded(language) + "&video_type=film&safesearch=true&per_page=40&order=popular"
        return StockClips.pixabay(Json.parseToJsonElement(bankRequest(url, emptyMap())))
    }
}

internal data class ResolvedClip(val file: File, val credit: ClipCredit,
    val approximate: Boolean = false, val foundBy: String = "",
    val inspection: ClipInspection = ClipInspection())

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
    private val memory = mutableMapOf<List<String>, List<StockClip>>()

    private val hydrated = mutableMapOf<String, StockClip>()
    private val candidatesByBank = mutableMapOf<String, MutableSet<String>>()
    private var deadline = 0L

    val attemptedSteps = mutableListOf<String>()
    var candidatesSeen = 0
        private set
    var rejectedByText = 0
        private set
    private var replacing = false
    var rejectedBlack = 0
        private set
    var rejectedFrozen = 0
        private set
    var rejectedRepeated = 0
        private set
    private var imageRejects = 0
    var reviewSeconds = 0.0
        private set

    fun beginScene(replace: Boolean = false) {
        candidatesByBank.clear()
        attemptedSteps.clear()
        candidatesSeen = 0
        rejectedByText = 0
        rejectedBlack = 0
        rejectedFrozen = 0
        rejectedRepeated = 0
        imageRejects = 0
        replacing = replace
        deadline = android.os.SystemClock.elapsedRealtime() + if (replace) 90_000 else 60_000
    }

    suspend fun resolve(
        terms: Map<String, List<String>>,
        remaining: Long,
        used: MutableSet<String>,
        format: VideoFormat,
        dir: File,
        scene: String,
        previous: ResolvedClip?,
        excluded: Set<String> = emptySet(),
        otherImages: List<ClipInspection> = emptyList(),
    ): ResolvedClip = withContext(Dispatchers.IO) {
        val minimum = minOf(100L, remaining)
        val orientation = StockClips.orientation(format)
        val searchDeadline = deadline - 15_000
        fun now() = android.os.SystemClock.elapsedRealtime()
        data class Option(val credit: ClipCredit, val text: String, val foundBy: String,
            val seconds: Double, val load: suspend (Long) -> File?)
        val approximate = linkedMapOf<String, Option>()
        val repeated = linkedMapOf<String, Option>()
        val attempted = mutableSetOf<Pair<String, Long>>()

        var fallback: ResolvedClip? = null

        fun accepted(clip: ResolvedClip): ResolvedClip {
            used.add(clip.credit.key)
            if (clip.inspection.bad) warnings += "Escena $scene: clip aceptado con aviso de imagen"
            if (!clip.inspection.reviewed) warnings += "Escena $scene: clip sin revisar"
            if (fallback?.file == clip.file) fallback = null
            return clip
        }

        suspend fun inspect(file: File, credit: ClipCredit): ClipInspection {
            val started = now()
            val result = try {
                val duration = durationMs(file)
                val begin = RenderReuse.archiveStart(duration, remaining)
                val length = RenderReuse.segmentMs(duration - begin, remaining)
                MediaQuality.inspect(context, android.net.Uri.fromFile(file), begin, length)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ClipInspection()
            } finally {
                reviewSeconds += (now() - started) / 1000.0
            }
            return result.copy(key = credit.key, repeated = ClipQuality.repeats(result.hash, otherImages))
        }

        fun reject(inspection: ClipInspection): Boolean {
            if (!inspection.bad || imageRejects >= 6) return false
            imageRejects++
            if (inspection.black) rejectedBlack++
            if (inspection.frozen) rejectedFrozen++
            if (inspection.repeated) rejectedRepeated++
            return true
        }

        suspend fun choose(option: Option, isApproximate: Boolean): ResolvedClip? {
            for (size in listOf(remaining, minimum).distinct()) {
                if (now() >= deadline || (option.seconds > 0 && option.seconds * 1000 < size)) continue
                if (!attempted.add(option.credit.key to size)) continue
                val local = option.load(size) ?: continue
                val selected = try {
                    ResolvedClip(local, option.credit, isApproximate, option.foundBy, inspect(local, option.credit))
                } catch (e: CancellationException) {
                    local.delete()
                    throw e
                }
                if (!reject(selected.inspection)) return accepted(selected)
                if (fallback == null) fallback = selected else local.delete()
                if (imageRejects >= 6) return accepted(requireNotNull(fallback))
            }
            return null
        }

        suspend fun consider(option: Option): ResolvedClip? {
            candidatesSeen++
            if (!RenderReuse.allowed(option.credit, excluded)) return null
            val match = SearchTerms.matches(terms, option.text)
            if (!match) rejectedByText++
            if (option.credit.key in used) {
                if (!replacing) repeated.putIfAbsent(option.credit.key, option)
                return null
            }
            if (!match) {
                approximate.putIfAbsent(option.credit.key, option)
                return null
            }
            if (now() >= searchDeadline) return null
            return choose(option, false)
        }

        suspend fun loadBank(bank: StockSource, candidate: StockClip, direction: String, size: Long): File? {
            val local = File.createTempFile("stock-", ".mp4", dir)
            var success = false
            try {
                val clip = hydrated[candidate.credit.key] ?: bank.hydrate(candidate).also {
                    hydrated[candidate.credit.key] = it
                }
                val file = StockClips.choose(clip.files, direction) ?: return null
                require(now() < deadline)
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
                success = true
                return local
            } catch (e: CancellationException) {
                throw e
            } catch (e: StockError) {
                warnings += bank.name + ": " + e.message.orEmpty()
                return null
            } catch (_: Exception) {
                warnings += bank.name + ": no se pudo descargar un clip válido"
                return null
            } finally {
                if (!success) local.delete()
            }
        }

        try {
        val libraryName = "Biblioteca de Clipoteca"
        val sources = (if (mode == ClipMode.BANKS) emptyList() else listOf(libraryName)) + banks.map { it.name }
        val plan = SearchTerms.plan(sources, terms).filter {
            it.source != libraryName || it.language in listOf("es", "en")
        }
        for (step in plan) {
            if (now() >= searchDeadline) break
            val foundBy = step.source + " con «" + step.term + "» (" + step.language + ")"
            attemptedSteps += foundBy
            progress(step.source)
            try {
                if (step.source == libraryName) {
                    for (clip in library.search(step.term).sortedByDescending { it.pixels }) {
                        if (clip.id in excluded) continue
                        val option = Option(clip.credit, clip.text, foundBy, clip.duration) { size ->
                            var local: File? = null
                            try {
                                val cached = library.download(clip, size)
                                val target = File.createTempFile("library-", ".mp4", dir)
                                local = target
                                cached.copyTo(target, overwrite = true)
                                target
                            } catch (e: CancellationException) {
                                local?.delete()
                                throw e
                            } catch (_: Exception) {
                                local?.delete()
                                null
                            }
                        }
                        consider(option)?.let { return@withContext it }
                    }
                } else {
                    val bank = banks.first { it.name == step.source }
                    val seen = candidatesByBank.getOrPut(bank.name) { mutableSetOf() }
                    val directions = if (bank is PexelsSource && orientation == "portrait") {
                        listOf("portrait", "landscape")
                    } else listOf(orientation)
                    for (direction in directions) {
                        if (now() >= searchDeadline) break
                        val detail = if (direction != orientation) "$foundBy · horizontal" else foundBy
                        if (direction != orientation) attemptedSteps += detail
                        val key = listOf(bank.name, step.language, step.term, bank.cacheOrientation(direction))
                        val candidates = memory[key] ?: bank.search(step.term, direction, step.language)
                            .also { memory[key] = it }
                        for (candidate in candidates) {
                            if (!RenderReuse.allowed(candidate.credit, excluded)) continue
                            if (replacing && candidate.credit.key in used) continue
                            // Cap fresh download attempts, not discovery of text matches in later languages.
                            val match = SearchTerms.matches(terms, candidate.text)
                            if (match && candidate.credit.key !in seen && seen.size >= (if (replacing) 12 else 4))
                                continue
                            if (match) seen.add(candidate.credit.key)
                            val option = Option(candidate.credit, candidate.text, detail, candidate.seconds) { size ->
                                loadBank(bank, candidate, direction, size)
                            }
                            consider(option)?.let { return@withContext it }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: StockError) {
                warnings += step.source + ": " + e.message.orEmpty()
            } catch (_: Exception) {
                warnings += step.source + ": respuesta inválida o sin red"
            }
        }
        for (option in approximate.values.sortedByDescending { it.seconds >= remaining / 1000.0 }) {
            if (option.credit.key !in used) choose(option, true)?.let { return@withContext it }
        }
        if (!replacing) {
            if (previous != null && RenderReuse.allowed(previous.credit, excluded) &&
                previous.file.isFile && durationMs(previous.file) >= minimum) {
                val checked = previous.copy(inspection = inspect(previous.file, previous.credit))
                if (!reject(checked.inspection)) return@withContext accepted(checked)
                if (imageRejects >= 6 || fallback == null) return@withContext accepted(checked)
            }
            for (option in repeated.values) {
                choose(option, !SearchTerms.matches(terms, option.text))?.let { return@withContext it }
            }
        }
        fallback?.let { return@withContext accepted(it) }
        if (replacing) throw StockError(
            "No quedan clips nuevos para esta escena: cambia el término o activa más fuentes"
        )
        throw StockError("Escena $scene: sin clips. Cambia el término, activa un banco o usa un medio propio.")
        } finally {
            fallback?.file?.delete()
        }
    }
}
