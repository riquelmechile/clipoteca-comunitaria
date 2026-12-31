package io.github.riquelmechile.clipoteca.core

import java.net.URI
import java.net.URLEncoder
import kotlinx.serialization.json.*

object ArchiveClips {
    fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    fun JsonElement?.arr(): List<JsonElement> = (this as? JsonArray).orEmpty()
    fun JsonObject.s(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.n(key: String): Long = s(key).toLongOrNull() ?: 0
    private const val COMMONS_HEAVY_BYTES = 32L * 1024 * 1024

    /**
     * Internet Archive serves at about half a megabyte per second and most of its items are whole
     * films. A file above this size cannot arrive within the time a scene has, so it is not offered.
     */
    const val ARCHIVE_HEAVY_BYTES = 16L * 1024 * 1024
    private fun JsonObject.d(key: String): Double = s(key).toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0 } ?: 0.0
    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun host(url: String): String = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
    private fun first(value: JsonElement?): String = when (value) {
        is JsonPrimitive -> value.contentOrNull.orEmpty().trim()
        is JsonArray -> value.firstNotNullOfOrNull { first(it).takeIf(String::isNotBlank) }.orEmpty()
        is JsonObject -> listOf("content", "value", "label", "title").firstNotNullOfOrNull {
            first(value[it]).takeIf(String::isNotBlank)
        }.orEmpty()
        else -> ""
    }

    private fun flag(value: JsonElement?): Boolean = first(value).lowercase() in setOf("1", "true", "yes")
    private fun restricted(value: JsonElement?): Boolean = when (value) {
        is JsonObject -> flag(value["download_restricted"]) || flag(value["downloadRestricted"]) ||
            value.values.any(::restricted)
        is JsonArray -> value.any(::restricted)
        else -> false
    }

    private fun file(url: String, width: Int = 0, height: Int = 0, bytes: Long = 0): StockFile? =
        StockFile(url, width, height, bytes).takeIf {
            StockClips.directUrl(url) && bytes in 0..StockClips.MAX_BYTES && width >= 0 && height >= 0
        }

    private fun clip(
        source: String, id: String, page: String, files: List<StockFile> = emptyList(),
        seconds: Double = 0.0, author: String = "", license: String = "", locator: String = "", bytes: Long = 0,
        text: String = "", title: String = "", originText: String = "", description: String = "",
    ): StockClip? = if (id.isBlank() || (files.isEmpty() && locator.isBlank()) ||
        bytes !in 0..StockClips.MAX_BYTES) null else StockClip(
        ClipCredit(source, id, author, page.takeIf(StockClips::safeUrl).orEmpty(), license = license),
        seconds, files, locator, bytes, text, title, originText, description
    )

    fun commons(root: JsonElement): List<StockClip> = root.obj()["query"].obj()["pages"].obj().values.mapNotNull {
        val page = it.obj()
        if (page.n("ns") != 6L) return@mapNotNull null
        val info = (page["videoinfo"] ?: page["imageinfo"]).arr().firstOrNull().obj()
        if (info.s("mime") !in setOf("video/mp4", "video/webm", "video/x-m4v")) return@mapNotNull null
        val width = info.n("width").toInt()
        val height = info.n("height").toInt()
        val original = file(info.s("url"), width, height, info.n("size"))
        // A 4K or very heavy original is rarely worth its download: Commons also serves VP9 transcodes.
        val heavy = original == null || original.bytes > COMMONS_HEAVY_BYTES || minOf(width, height) > 1080
        val seconds = info.d("duration").takeIf { it.isFinite() && it > 0 } ?: 0.0
        val lighter = if (!heavy) emptyList() else info["derivatives"].arr().mapNotNull { item ->
            val row = item.obj()
            val rate = row.n("bandwidth")
            if (!row.s("transcodekey").endsWith("p.vp9.webm") || rate <= 0) null
            else file(row.s("src"), row.n("width").toInt(), row.n("height").toInt(), (rate * seconds / 8).toLong())
        }
        val media = listOfNotNull(original) + lighter
        if (media.isEmpty()) return@mapNotNull null
        val meta = info["extmetadata"].obj()
        clip(
            "Wikimedia Commons", page.s("pageid").ifBlank { page.s("title") }, page.s("fullurl"),
            media, author = meta["Artist"].obj().s("value").replace(Regex("<[^>]*>"), ""),
            license = meta["LicenseShortName"].obj().s("value"),
            text = clipText(page["title"], meta["ImageDescription"], meta["Categories"]),
            title = clipText(page["title"]), originText = clipText(meta["Categories"]),
            description = clipText(meta["ImageDescription"]),
        )
    }

    fun coverr(root: JsonElement): List<StockClip> =
        (root.obj()["hits"] ?: root.obj()["videos"]).arr().mapNotNull {
            val row = it.obj()
            val media = file(row["urls"].obj().s("mp4_download")) ?: return@mapNotNull null
            if (!URI(media.url).path.lowercase().endsWith(".mp4")) return@mapNotNull null
            clip("Coverr", row.s("id"), row.s("url").ifBlank { row.s("coverr_url") }, listOf(media),
                row.d("duration"), text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
        }

    fun nasa(root: JsonElement): List<StockClip> = root.obj()["collection"].obj()["items"].arr().mapNotNull {
        val row = it.obj()["data"].arr().firstOrNull().obj()
        val id = row.s("nasa_id")
        if (row.s("media_type") != "video") return@mapNotNull null
        clip("NASA", id, "https://images.nasa.gov/details/" + encode(id), locator = id, text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
    }

    fun nasaFile(root: JsonElement): StockFile? {
        val priority = listOf("~medium", "~large", "~small", "~mobile", "~orig")
        return root.obj()["collection"].obj()["items"].arr().mapNotNull {
            val raw = it.obj().s("href")
            val url = if (raw.startsWith("http://") && host(raw) == "images-assets.nasa.gov") {
                "https://" + raw.removePrefix("http://")
            } else raw
            file(url)?.takeIf { URI(url).path.lowercase().endsWith(".mp4") }
        }.minWithOrNull(compareBy<StockFile> {
            priority.indexOfFirst { name -> URI(it.url).path.lowercase().contains(name) }
                .let { rank -> if (rank < 0) priority.size else rank }
        }.thenBy { it.url })
    }

    private fun values(value: JsonElement?): Sequence<String> = when (value) {
        is JsonPrimitive -> sequenceOf(first(value))
        is JsonArray -> value.asSequence().flatMap(::values)
        is JsonObject -> listOf("url", "href", "download", "src").asSequence().flatMap { values(value[it]) }
        else -> emptySequence()
    }

    fun congress(root: JsonElement): List<StockClip> = root.obj()["results"].arr().mapNotNull {
        val row = it.obj()
        val resource = row["resources"].arr().firstOrNull().obj()
        if (flag(row["download_restricted"]) || flag(resource["download_restricted"])) return@mapNotNull null
        val media = sequenceOf("video", "video_stream").flatMap { field -> values(resource[field]) }
            .mapNotNull { url -> file(url) }.firstOrNull() ?: return@mapNotNull null
        val page = row.s("id").ifBlank { row.s("url") }
        clip("Library of Congress", page.trimEnd('/').substringAfterLast('/'), page, listOf(media), text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
    }

    fun europeana(root: JsonElement): List<StockClip> = root.obj()["items"].arr().mapNotNull {
        val row = it.obj()
        if (!row.s("type").equals("video", true) || restricted(row)) return@mapNotNull null
        val media = file(first(row["edmIsShownBy"])) ?: return@mapNotNull null
        val id = row.s("id")
        clip("Europeana", id, first(row["edmIsShownAt"]).ifBlank { "https://www.europeana.eu/item$id" },
            listOf(media), text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
    }

    private fun nested(value: JsonElement?): Sequence<StockFile> = when (value) {
        is JsonObject -> sequence {
            for (key in listOf("downloadUrl", "fileUrl", "contentUrl", "url", "href")) {
                file(value.s(key), bytes = value.n("size").takeIf { it != 0L } ?: value.n("sizeBytes"))
                    ?.let { yield(it) }
            }
            for (child in value.values) if (child is JsonObject || child is JsonArray) yieldAll(nested(child))
        }
        is JsonArray -> value.asSequence().flatMap(::nested)
        else -> emptySequence()
    }

    fun nara(root: JsonElement): List<StockClip> {
        val body = (root.obj()["body"] ?: root).obj()
        val hits = body["hits"]
        return ((hits as? JsonObject)?.get("hits") ?: hits).arr().mapNotNull {
            val hit = it.obj()
            val source = (hit["_source"] ?: hit).obj()
            val row = (source["record"] ?: source).obj()
            if (restricted(row)) return@mapNotNull null
            val id = row.s("naId").ifBlank { row.s("id") }.ifBlank { hit.s("_id") }
            val media = nested(row).firstOrNull() ?: return@mapNotNull null
            clip("NARA", id, row.s("url").ifBlank { "https://catalog.archives.gov/id/$id" },
                listOf(media), text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
        }
    }

    private val instances = setOf("pt.na4.eu", "tilvids.com", "diode.zone", "framatube.org")
    private val uuid = Regex("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}")

    fun peer(root: JsonElement): List<StockClip> = root.obj()["data"].arr().mapNotNull {
        val row = it.obj()
        val id = row.s("uuid")
        val url = row.s("url")
        val instance = host(url)
        if (!uuid.matches(id) || !StockClips.safeUrl(url) || instance !in instances ||
            URI(url).port != -1) return@mapNotNull null
        clip("PeerTube", id, "https://$instance/videos/watch/$id", seconds = row.d("duration"), locator = instance,
            text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
    }

    fun peerFile(root: JsonElement): StockFile? {
        val details = root.obj()
        val rows = details["files"].arr() +
            details["streamingPlaylists"].arr().flatMap { it.obj()["files"].arr() }
        return rows.mapNotNull {
            val row = it.obj()
            if (row.s("hasVideo") == "false") return@mapNotNull null
            val size = row.n("size")
            val url = row.s("fileUrl")
            val height = row["resolution"].obj().n("id").toInt().takeIf { it > 0 } ?: row.n("height").toInt()
            val media = file(url, height = height, bytes = size) ?: return@mapNotNull null
            if (size <= 0 || !URI(url).path.lowercase().let { it.endsWith(".mp4") || it.endsWith(".webm") }) {
                return@mapNotNull null
            }
            media
        }.minWithOrNull(compareBy<StockFile> { if (it.height <= 1080) -it.height else it.height }
            .thenBy { !URI(it.url).path.lowercase().endsWith(".mp4") }.thenBy { it.bytes }.thenBy { it.url })
    }

    private val claim = Regex("[0-9a-fA-F]{40}")

    fun odyseeIds(root: JsonElement): List<String> =
        (if (root is JsonArray) root else root.obj()["results"]).arr().mapNotNull {
            it.obj().s("claimId").takeIf(claim::matches)
        }

    fun odysee(root: JsonElement): List<StockClip> = root.obj()["items"].arr().mapNotNull {
        val row = it.obj()
        val id = row.s("claim_id")
        val uri = row.s("permanent_url")
        if (!claim.matches(id) || !uri.startsWith("lbry://")) return@mapNotNull null
        val value = row["value"].obj()
        val name = row.s("name").ifBlank { id }
        clip("Odysee", id, "https://odysee.com/" + encode(name) + ":" + id.take(12),
            seconds = value["video"].obj().d("duration"), license = value.s("license"),
            locator = uri, bytes = value["source"].obj().n("size"), text = clipText(value),
            title = clipTitle(value), description = clipDescription(value))
    }

    fun odyseeFile(root: JsonElement, bytes: Long): StockFile? {
        val url = root.obj().s("streaming_url")
        return file(url, bytes = bytes)?.takeIf {
            host(url) == "player.odycdn.com" &&
                URI(url).path.lowercase().let { path -> path.endsWith(".mp4") || path.endsWith(".webm") }
        }
    }

    fun archive(root: JsonElement): List<StockClip> = root.obj()["response"].obj()["docs"].arr().mapNotNull {
        val row = it.obj()
        val id = row.s("identifier")
        if (row.s("mediatype") != "movies") return@mapNotNull null
        clip("Internet Archive", id, "https://archive.org/details/" + encode(id), locator = id, text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
    }

    fun archiveFile(root: JsonElement, id: String): StockFile? {
        if (root.obj()["metadata"].obj().s("identifier") != id) return null
        data class Choice(val file: StockFile, val derived: Boolean, val kind: Int, val name: String)
        return root.obj()["files"].arr().mapNotNull {
            val row = it.obj()
            val name = row.s("name")
            if (name.split('/').any { part -> part in setOf("", ".", "..") } ||
                name.any { ch -> ch in "\\\u0000?#" }) return@mapNotNull null
            val size = row.n("size")
            if (size <= 0 || size > ARCHIVE_HEAVY_BYTES) return@mapNotNull null
            val url = "https://archive.org/download/" + encode(id) + "/" +
                name.split('/').joinToString("/") { part -> encode(part) }
            val media = file(url, bytes = size) ?: return@mapNotNull null
            val format = row.s("format").lowercase()
            val kind = when {
                "512kb mpeg4" in format || "512kb" in name.lowercase() -> 2
                "h.264" in format || "h264" in format -> 0
                "mpeg4" in format || name.lowercase().endsWith(".mp4") ||
                    name.lowercase().endsWith(".m4v") -> 1
                else -> 3
            }
            Choice(media, row.s("original").isNotBlank() || row.s("source").equals("derivative", true), kind, name)
        }.minWithOrNull(compareBy<Choice> { !it.derived }.thenBy { it.kind }
            .thenBy { it.file.bytes }.thenBy { it.name })?.file
    }
}
