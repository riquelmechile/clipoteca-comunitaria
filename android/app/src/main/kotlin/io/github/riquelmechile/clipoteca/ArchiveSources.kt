package io.github.riquelmechile.clipoteca

import android.content.Context
import android.os.SystemClock
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

internal enum class SourceSpec(val label: String, val requiresKey: Boolean, val description: String) {
    PEXELS("Pexels", true, "Banco de videos"),
    PIXABAY("Pixabay", true, "Banco de videos"),
    COVERR("Coverr", true, "Banco de videos"),
    COMMONS("Wikimedia Commons", false, "Archivo multimedia abierto"),
    NASA("NASA", false, "Archivo espacial"),
    PEERTUBE("PeerTube", false, "Videos federados"),
    ODYSEE("Odysee", false, "Videos descentralizados"),
    ARCHIVE("Internet Archive", false, "Archivo histórico audiovisual"),
    CONGRESS("Library of Congress", false, "Archivo audiovisual público"),
    EUROPEANA("Europeana", true, "Patrimonio cultural europeo"),
    NARA("NARA", true, "Archivo nacional de Estados Unidos"),
    RUTUBE("RuTube", false, EXPERIMENTAL),
    OK("OK.ru", false, EXPERIMENTAL),
    VK("VK Video", false, EXPERIMENTAL),
    DZEN("Dzen", false, EXPERIMENTAL),
    BILIBILI("Bilibili", false, EXPERIMENTAL);

    fun create(context: Context, key: String): StockSource = when (this) {
        PEXELS -> PexelsSource(context, key)
        PIXABAY -> PixabaySource(context, key)
        RUTUBE, OK, VK, DZEN, BILIBILI -> ExperimentalSource(context, this)
        else -> ArchiveSource(context, key, this)
    }
}

internal fun EngineSettings.sourceEnabled(spec: SourceSpec): Boolean =
    get(spec.name, "enabled", if (spec.description != EXPERIMENTAL && (!spec.requiresKey || get(spec.name, "secret").isNotBlank()))
        "true" else "false") ==
        "true"

private class ArchiveSource(context: Context, key: String, private val spec: SourceSpec) :
    StockSource(context, key, spec.label) {
    override val requiresKey get() = spec.requiresKey
    override fun cacheOrientation(orientation: String) = ""
    private var lastRequest = -10_000L

    private suspend fun json(
        endpoint: String,
        params: List<Pair<String, String>> = emptyList(),
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
    ): JsonElement {
        val interval = when (spec) {
            SourceSpec.ARCHIVE -> 1000L
            SourceSpec.CONGRESS -> 500L
            else -> 0L
        }
        val wait = interval - (SystemClock.elapsedRealtime() - lastRequest)
        if (wait > 0) delay(wait)
        lastRequest = SystemClock.elapsedRealtime()
        val suffix = params.joinToString("&") { encoded(it.first) + "=" + encoded(it.second) }
        val url = endpoint + if (suffix.isEmpty()) "" else "?$suffix"
        val timeout = if (spec == SourceSpec.CONGRESS) 45000 else 20000
        return Json.parseToJsonElement(bankRequest(url, headers, body, timeout))
    }

    private suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            put("params", params)
            put("id", 1)
        }
        val response = json("https://api.na-backend.odysee.com/api/v1/proxy",
            listOf("m" to method), body = body.toString()) as? JsonObject
        if (response == null || response["error"] != null) throw StockError("Respuesta RPC inválida")
        return response["result"] as? JsonObject ?: throw StockError("Respuesta RPC sin resultado")
    }

    override suspend fun fetch(query: String, orientation: String, language: String): List<StockClip> = when (spec) {
        SourceSpec.COMMONS -> ArchiveClips.commons(json("https://commons.wikimedia.org/w/api.php", listOf(
            "action" to "query", "format" to "json", "maxlag" to "5", "generator" to "search",
            "gsrsearch" to "filetype:video $query", "gsrnamespace" to "6", "gsrlimit" to "50",
            "prop" to "videoinfo|info", "inprop" to "url", "viprop" to "url|size|mime|extmetadata|derivatives"
        )))
        SourceSpec.NASA -> ArchiveClips.nasa(json("https://images-api.nasa.gov/search",
            listOf("q" to query, "media_type" to "video", "page_size" to "40")))
        SourceSpec.PEERTUBE -> ArchiveClips.peer(json("https://sepiasearch.org/api/v1/search/videos",
            listOf("search" to query, "count" to "50")))
        SourceSpec.ODYSEE -> {
            val ids = ArchiveClips.odyseeIds(json("https://lighthouse.odysee.tv/search", listOf(
                "s" to query, "size" to "40", "from" to "0", "claimType" to "file",
                "nsfw" to "false", "free_only" to "true"
            )))
            if (ids.isEmpty()) emptyList() else ArchiveClips.odysee(rpc("claim_search", buildJsonObject {
                putJsonArray("claim_ids") { ids.forEach { add(JsonPrimitive(it)) } }
                putJsonArray("claim_type") { add(JsonPrimitive("stream")) }
                putJsonArray("stream_types") { add(JsonPrimitive("video")) }
                put("has_source", true)
                put("page_size", ids.size)
            }))
        }
        SourceSpec.CONGRESS -> ArchiveClips.congress(json("https://www.loc.gov/film-and-videos/", listOf(
            "fo" to "json", "at" to "results,pagination", "c" to "20", "q" to query, "sp" to "1"
        )))
        SourceSpec.COVERR -> ArchiveClips.coverr(json("https://api.coverr.co/videos", listOf(
            "query" to query, "page" to "1", "page_size" to "25", "urls" to "true"
        ), mapOf("Authorization" to "Bearer $key")))
        SourceSpec.EUROPEANA -> ArchiveClips.europeana(json("https://api.europeana.eu/record/v2/search.json",
            listOf("query" to query, "rows" to "40", "media" to "true", "thumbnail" to "true",
                "landingpage" to "true", "qf" to "TYPE:VIDEO", "cursor" to "*"),
            mapOf("X-Api-Key" to key)))
        SourceSpec.NARA -> ArchiveClips.nara(json("https://catalog.archives.gov/api/v2/records/search",
            listOf("q" to query, "limit" to "20", "searchAfter" to "*"), mapOf("x-api-key" to key)))
        SourceSpec.ARCHIVE -> archive(query)
        else -> emptyList()
    }

    private suspend fun archive(query: String): List<StockClip> {
        val stop = setOf("a", "an", "and", "at", "by", "de", "del", "el", "en", "for", "in", "la",
            "las", "los", "of", "on", "or", "the", "to", "un", "una", "y", "with", "con", "por", "para")
        val words = Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase()).map { it.value }.toList()
        val terms = words.filterNot { it in stop }.ifEmpty { words }.distinct().take(6)
        if (terms.isEmpty()) return emptyList()
        val groups = terms.map { term ->
            listOf("title", "subject", "description", "shotlist").joinToString(" OR ", "(", ")") {
                field -> "$field:\"$term\""
            }
        }
        val fields = listOf("identifier", "title", "subject", "description", "downloads",
            "collection", "shotlist", "format", "mediatype")
        suspend fun stage(all: Boolean): List<StockClip> {
            val base = "mediatype:movies AND format:(h.264 OR \"h.264 IA\" OR \"512Kb MPEG4\" OR MPEG4)"
            val q = base + " AND " + groups.joinToString(if (all) " AND " else " OR ", "(", ")")
            val params = listOf("q" to q, "sort[]" to "downloads desc", "sort[]" to "identifier asc") +
                fields.map { "fl[]" to it } + listOf("rows" to "100", "page" to "1", "output" to "json")
            return ArchiveClips.archive(json("https://archive.org/advancedsearch.php", params))
        }
        val narrow = stage(true)
        return (narrow + if (narrow.size < 25 && terms.size > 1) stage(false) else emptyList())
            .distinctBy { it.credit.key }.take(50)
    }

    override suspend fun hydrate(clip: StockClip): StockClip {
        if (clip.files.isNotEmpty()) return clip
        val selected = when (spec) {
            SourceSpec.NASA -> ArchiveClips.nasaFile(json(
                "https://images-api.nasa.gov/asset/" + ArchiveClips.encode(clip.credit.id)))
            SourceSpec.PEERTUBE -> {
                val details = json("https://" + clip.locator + "/api/v1/videos/" + clip.credit.id)
                val media = ArchiveClips.peerFile(details)
                val license = ((details as? JsonObject)?.get("licence") as? JsonObject)
                    ?.get("label") as? JsonPrimitive
                return clip.copy(files = listOfNotNull(media),
                    credit = clip.credit.copy(license = license?.contentOrNull.orEmpty()))
            }
            SourceSpec.ODYSEE -> ArchiveClips.odyseeFile(rpc("get", buildJsonObject {
                put("uri", clip.locator)
                put("save_file", false)
            }), clip.bytes)
            SourceSpec.ARCHIVE -> ArchiveClips.archiveFile(json(
                "https://archive.org/metadata/" + ArchiveClips.encode(clip.credit.id)), clip.credit.id)
            else -> null
        }
        return clip.copy(files = listOfNotNull(selected))
    }
}
