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
        val file = File(cache, hash("relevance-v1\n" + name + "\n" + language + "\n" + normalized + "\n" + cacheOrientation(orientation)) + ".json")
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
    val inspection: ClipInspection = ClipInspection(), val relevance: TextRelevance.Evidence? = null,
    val visual: VisualEvidence? = null, val indexless: Boolean = false)

internal class ClipPool(private val context: Context, settings: EngineSettings,
    private val convertHls: suspend (File, File, VideoFormat) -> Unit,
    private val visualReviewer: VisualReviewer? = null,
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
    private val avoidedKeys = mutableSetOf<String>()
    val rejectedByAvoid get() = avoidedKeys.size
    val relatedTermsUsed = linkedSetOf<String>()
    private var relatedPlan: Map<String, List<String>>? = null
    var rejectedBlack = 0
        private set
    var rejectedFrozen = 0
        private set
    var rejectedRepeated = 0
        private set
    private var imageRejects = 0
    var rejectedVisual = 0
        private set
    var visualMs = 0L
        private set
    var sceneVisualMs = 0L
        private set
    var reviewSeconds = 0.0
        private set

    var singlePassClips = 0
        private set
    var singlePassFallbacks = 0
        private set
    private var firstPassFailure: String? = null

    fun recordPass(source: String, failure: String?, fallback: Boolean) {
        if (failure == null) singlePassClips++ else {
            if (fallback) singlePassFallbacks++
            if (firstPassFailure == null) {
                firstPassFailure = failure
                warnings += "Lectura en una pasada no disponible para un clip de $source: $failure"
            }
        }
    }

    fun beginScene(replace: Boolean = false) {
        candidatesByBank.clear()
        attemptedSteps.clear()
        candidatesSeen = 0
        rejectedByText = 0
        avoidedKeys.clear()
        relatedTermsUsed.clear()
        relatedPlan = null
        rejectedBlack = 0
        rejectedFrozen = 0
        rejectedRepeated = 0
        imageRejects = 0
        rejectedVisual = 0
        sceneVisualMs = 0L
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
        avoid: List<String> = emptyList(),
        suppliedRelated: Related? = null,
    ): ResolvedClip = withContext(Dispatchers.IO) {
        val minimum = minOf(100L, remaining)
        val orientation = StockClips.orientation(format)
        val searchDeadline = deadline - 15_000
        fun now() = android.os.SystemClock.elapsedRealtime()
        data class Option(
            val credit: ClipCredit, val foundBy: String, val seconds: Double,
            val relevance: TextRelevance.Evidence, val bank: String? = null, val related: Boolean = false,
            val load: suspend (Long) -> File?,
        )
        val primary = terms.values.flatten()
        val approximate = linkedMapOf<String, Option>()
        val repeated = linkedMapOf<String, Option>()
        val avoided = linkedMapOf<String, Option>()
        val rank = Comparator<Option> { left, right ->
            TextRelevance.order.compare(left.relevance, right.relevance)
        }

        fun evidence(title: String, origin: String, text: String, description: String, related: String?):
            TextRelevance.Evidence {
            val head = TextRelevance.head(title, origin, text)
            val result = TextRelevance.evaluate(
                if (related == null) primary else primary + related, avoid, head, origin, text,
                listOfNotNull(related), description,
            )
            return if (related == null) result else result.copy(sufficient =
                TextRelevance.relatedMatch(listOf(related), head, origin, description) != null)
        }
        val attempted = mutableSetOf<Pair<String, Long>>()

        var fallback: ResolvedClip? = null
        var visualFallback: ResolvedClip? = null
        val english = terms["en"].orEmpty().filter { it.isNotBlank() }.take(2)
        val prompt = english.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "a photo of ")

        fun accepted(clip: ResolvedClip): ResolvedClip {
            used.add(clip.credit.key)
            if (clip.relevance?.avoided?.isNotEmpty() == true) {
                warnings += "Escena $scene: el clip contiene algo que pediste evitar"
            }
            if (clip.inspection.bad) warnings += "Escena $scene: clip aceptado con aviso de imagen"
            if (!clip.inspection.reviewed) warnings += "Escena $scene: clip sin revisar"
            if (fallback?.file == clip.file) fallback = null
            if (visualFallback?.file == clip.file) visualFallback = null
            return clip
        }

        suspend fun inspect(file: File, credit: ClipCredit, frames: MutableList<VisualFrame>? = null):
            ClipInspection {
            val started = now()
            val result = try {
                val duration = durationMs(file)
                val indexless = file.fragmentedWithoutIndex()
                val begin = if (indexless) 0L else RenderReuse.archiveStart(duration, remaining)
                val length = RenderReuse.segmentMs(duration - begin, remaining)
                MediaQuality.inspect(context, android.net.Uri.fromFile(file), begin, length,
                    visualFrames = frames, visualLengthMs = if (indexless) minOf(duration, length + 500) else duration,
                    visualDeadline = deadline, onPass = { reason, fallback -> recordPass(credit.source, reason, fallback) },
                    onVisualFailure = { error ->
                        visualReviewer?.disable(error)
                        visualReviewer?.warning?.let { warnings += it }
                    })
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

        fun framesForReview(): MutableList<VisualFrame>? {
            visualReviewer?.warning?.let { if (it !in warnings) warnings += it }
            return if (visualReviewer?.active == true && prompt != null && rejectedVisual < 4 && now() < deadline) {
                visualReviewer.warm()
                mutableListOf()
            } else null
        }

        fun review(clip: ResolvedClip, frames: List<VisualFrame>?): ResolvedClip {
            if (frames.isNullOrEmpty() || visualReviewer?.active != true || prompt == null ||
                now() >= deadline) return clip
            val start = now()
            val evidence = try {
                visualReviewer.evaluate(frames, prompt, minOf(durationMs(clip.file), 120_000) / 1000.0,
                    remaining / 1000.0, deadline, start = if (clip.indexless) 0.0 else null)
            } catch (e: Throwable) {
                visualReviewer.disable(e)
                null
            } finally {
                val elapsed = now() - start
                visualMs += elapsed
                sceneVisualMs += elapsed
            }
            visualReviewer.warning?.let { warnings += it }
            return clip.copy(visual = evidence)
        }

        fun rejectVisual(clip: ResolvedClip): Boolean {
            val evidence = clip.visual ?: return false
            if (evidence.related || rejectedVisual >= 4) return false
            rejectedVisual++
            val old = visualFallback
            if (old == null || evidence.sim > (old.visual?.sim ?: -1.0)) {
                if (old?.file != previous?.file && old?.file != clip.file) old?.file?.delete()
                visualFallback = clip
            } else if (clip.file != previous?.file && clip.file != old.file) clip.file.delete()
            return true
        }

        fun visualAlternative(): ResolvedClip? = visualFallback?.let {
            warnings += "Escena $scene: ningún clip pasó la revisión visual"
            accepted(it)
        }

        suspend fun choose(option: Option, isApproximate: Boolean): ResolvedClip? {
            for (size in listOf(remaining, minimum).distinct()) {
                if (now() >= deadline || (option.seconds > 0 && option.seconds * 1000 < size)) continue
                if (!attempted.add(option.credit.key to size)) continue
                if (option.bank != null && option.relevance.sufficient) {
                    val seen = candidatesByBank.getOrPut(option.bank) { mutableSetOf() }
                    if (option.credit.key !in seen && seen.size >= (if (replacing) 12 else 4)) continue
                    seen.add(option.credit.key)
                }
                val local = option.load(size) ?: continue
                val frames = framesForReview()
                val selected = try {
                    ResolvedClip(local, option.credit, isApproximate, option.foundBy,
                        inspect(local, option.credit, frames), option.relevance, indexless = local.fragmentedWithoutIndex())
                } catch (e: CancellationException) {
                    local.delete()
                    throw e
                }
                if (!reject(selected.inspection)) {
                    val checked = review(selected, frames)
                    if (!rejectVisual(checked)) return accepted(checked)
                    // The verdict is about the whole clip: the shorter cut of the same file cannot change it.
                    return if (rejectedVisual >= 4) visualAlternative() else null
                }
                if (fallback == null) fallback = selected else local.delete()
                if (imageRejects >= 6) return visualAlternative() ?: accepted(requireNotNull(fallback))
            }
            return null
        }

        suspend fun consider(option: Option): ResolvedClip? {
            candidatesSeen++
            if (!RenderReuse.allowed(option.credit, excluded)) return null
            val match = option.relevance.sufficient
            if (!match) rejectedByText++
            if (!match && option.related) return null
            if (option.credit.key in used && replacing) return null
            if (option.relevance.avoided.isNotEmpty()) {
                avoidedKeys.add(option.credit.key)
                val old = avoided[option.credit.key]
                if (old == null || rank.compare(option, old) < 0) avoided[option.credit.key] = option
                return null
            }
            if (option.credit.key in used) {
                repeated.putIfAbsent(option.credit.key, option)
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
                    // A slow server used to hold the whole render here: the scene deadline was only
                    // checked before the download started, never while it ran.
                    val began = now()
                    val budget = deadline + DownloadPace.GRACE_MS - began
                    request(file.url) { input ->
                        local.outputStream().use { output ->
                            copyBounded(input, output, StockClips.MAX_BYTES) { done ->
                                if (DownloadPace.hopeless(file.bytes, done, now() - began, budget)) {
                                    throw StockError("una descarga iba demasiado lenta y se saltó")
                                }
                            }
                        }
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
        fun plan(values: Map<String, List<String>>) = SearchTerms.plan(sources, values).filter {
            it.source != libraryName || it.language in listOf("es", "en")
        }
        suspend fun search(steps: List<SearchTerms.Step>, related: Boolean): ResolvedClip? {
            for (step in steps) {
                if (now() >= searchDeadline) break
                val foundBy = step.source + " con «" + step.term + "» (" + step.language + ")" +
                    if (related) " · término relacionado" else ""
                val relatedTerm = step.term.takeIf { related }
                if (related) relatedTermsUsed.add(step.term)
                attemptedSteps += foundBy
                progress(step.source)
                try {
                    if (step.source == libraryName) {
                        val options = library.search(step.term).sortedByDescending { it.pixels }
                            .filter { it.id !in excluded }.map { clip ->
                            Option(clip.credit, foundBy, clip.duration,
                                evidence(clip.title, clip.originText, clip.text, clip.description, relatedTerm),
                                related = related) { size ->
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
                        }
                        for (option in options.sortedWith(rank)) {
                            consider(option)?.let { return it }
                        }
                    } else {
                        val bank = banks.first { it.name == step.source }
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
                            val options = candidates.map { candidate ->
                                Option(candidate.credit, detail, candidate.seconds,
                                    evidence(candidate.title, candidate.originText,
                                        candidate.text + " " + candidate.credit.author, candidate.description,
                                        relatedTerm),
                                    bank.name, related) { size ->
                                    loadBank(bank, candidate, direction, size)
                                }
                            }
                            for (option in options.sortedWith(rank)) {
                                consider(option)?.let { return it }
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
            return null
        }
        search(plan(terms.mapValues { it.value.take(4) }), false)?.let { return@withContext it }
        if (now() < searchDeadline && sources.isNotEmpty()) {
            val related = relatedPlan ?: run {
                val values = if (suppliedRelated != null) {
                    mapOf("en" to suppliedRelated.en, "es" to suppliedRelated.es)
                } else if (!metered) {
                    RelatedLookup.find(context, terms["en"]?.firstOrNull().orEmpty(), searchDeadline)
                } else emptyMap()
                val allowed = TextRelevance.filterRelated(values.values.flatten(), primary)
                    .map(TextRelevance::fold).toSet()
                val emitted = mutableSetOf<String>()
                values.mapValues { (_, list) -> list.map(String::trim)
                    .filter { TextRelevance.fold(it) in allowed && emitted.add(TextRelevance.fold(it)) } }
                    .also { relatedPlan = it }
            }
            search(plan(related), true)?.let { return@withContext it }
        }
        for (option in approximate.values.sortedWith(rank)) {
            if (option.credit.key !in used) choose(option, true)?.let { return@withContext it }
        }
        if (!replacing) {
            if (previous != null && previous.relevance?.avoided.orEmpty().isEmpty() &&
                RenderReuse.allowed(previous.credit, excluded) &&
                previous.file.isFile && durationMs(previous.file) >= minimum) {
                val frames = framesForReview()
                val checked = previous.copy(inspection = inspect(previous.file, previous.credit, frames),
                    visual = null, indexless = previous.file.fragmentedWithoutIndex())
                if (!reject(checked.inspection)) {
                    val reviewed = review(checked, frames)
                    if (!rejectVisual(reviewed)) return@withContext accepted(reviewed)
                    if (rejectedVisual >= 4) return@withContext requireNotNull(visualAlternative())
                } else if (imageRejects >= 6 || fallback == null) {
                    return@withContext visualAlternative() ?: accepted(checked)
                }
            }
            for (option in repeated.values.sortedWith(rank)) {
                choose(option, !option.relevance.sufficient)?.let { return@withContext it }
            }
        }
        visualAlternative()?.let { return@withContext it }
        fallback?.let { return@withContext accepted(it) }
        for (option in avoided.values.sortedWith(rank)) {
            if (!replacing || option.credit.key !in used) {
                choose(option, !option.relevance.sufficient)?.let { return@withContext it }
            }
        }
        if (!replacing && previous != null && previous.relevance?.avoided.orEmpty().isNotEmpty() &&
            RenderReuse.allowed(previous.credit, excluded) && previous.file.isFile &&
            durationMs(previous.file) >= minimum) {
            val frames = framesForReview()
            val checked = previous.copy(inspection = inspect(previous.file, previous.credit, frames), visual = null,
                indexless = previous.file.fragmentedWithoutIndex())
            val reviewed = if (checked.inspection.bad) checked else review(checked, frames)
            if (!rejectVisual(reviewed)) return@withContext accepted(reviewed)
            return@withContext requireNotNull(visualAlternative())
        }
        visualAlternative()?.let { return@withContext it }
        fallback?.let { return@withContext accepted(it) }
        if (replacing) throw StockError(
            "No quedan clips nuevos para esta escena: cambia el término o activa más fuentes"
        )
        throw StockError("Escena $scene: sin clips. Cambia el término, activa un banco o usa un medio propio.")
        } finally {
            fallback?.file?.delete()
            visualFallback?.file?.takeIf { it != previous?.file }?.delete()
        }
    }
}
