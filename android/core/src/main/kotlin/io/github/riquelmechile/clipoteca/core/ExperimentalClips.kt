package io.github.riquelmechile.clipoteca.core

import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.serialization.json.*

object ExperimentalClips {
    const val BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    val rutube = listOf("rutube.ru", "rtbcdn.ru")
    val ok = listOf("ok.ru", "okcdn.ru", "mycdn.me")
    val vk = listOf("vkvideo.ru", "vk.com", "vkuser.net", "userapi.com", "vk-cdn.net", "okcdn.ru", "mycdn.me")
    val dzen = listOf("dzen.ru", "strm.yandex.ru", "strm.yandex.net", "frontend.vh.yandex.ru", "okcdn.ru", "mycdn.me")
    private val order = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49, 33, 9,
        42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1,
        60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
    )
    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
        .replace("+", "%20").replace("%7E", "~").replace("*", "%2A")

    fun mixin(img: String, sub: String): String {
        require(img.length == 32 && sub.length == 32)
        val raw = img + sub
        return order.take(32).map { raw[it] }.joinToString("")
    }

    fun sign(params: Map<String, String>, key: String, timestamp: Long): String {
        val query = (params + ("wts" to timestamp.toString())).toSortedMap().entries.joinToString("&") {
            encode(it.key) + "=" + encode(it.value.filterNot { ch -> ch in "!'()*" })
        }
        val md5 = MessageDigest.getInstance("MD5").digest((query + key).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$query&w_rid=$md5"
    }

    fun obj(value: JsonElement?): JsonObject = value as? JsonObject ?: JsonObject(emptyMap())
    fun arr(value: JsonElement?): List<JsonElement> = value as? JsonArray ?: emptyList()
    fun str(value: JsonElement?): String = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun first(row: JsonObject, vararg keys: String): String =
        keys.firstNotNullOfOrNull { str(row[it]).takeIf(String::isNotBlank) }.orEmpty()
    fun truth(value: JsonElement?): Boolean = str(value) !in listOf("", "0", "false", "null")
    fun walk(root: JsonElement): Sequence<JsonObject> = sequence {
        when (root) {
            is JsonObject -> {
                yield(root)
                for (child in root.values) yieldAll(walk(child))
            }
            is JsonArray -> for (child in root) yieldAll(walk(child))
            else -> Unit
        }
    }
    fun clip(source: String, id: String, page: String, row: JsonObject): StockClip {
        val seconds = first(row, "duration", "durationSeconds").toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0 } ?: 0.0
        return StockClip(ClipCredit(source, id, page = page), seconds, emptyList(), text = clipText(row),
            title = clipTitle(row), description = clipDescription(row))
    }
    fun search(source: String, payload: JsonElement): List<StockClip> = walk(payload).mapNotNull { row ->
        val id: String
        val page: String
        when (source) {
            "RuTube" -> {
                id = str(row["id"])
                if (!id.matches(Regex("[a-fA-F0-9]{32}")) ||
                    listOf("is_deleted", "is_hidden", "is_paid", "is_locked").any { truth(row[it]) }) {
                    return@mapNotNull null
                }
                page = "https://rutube.ru/video/$id/"
            }
            "OK.ru" -> {
                id = first(row, "id", "videoId", "movieId")
                if (!id.matches(Regex("[0-9]{4,24}"))) return@mapNotNull null
                page = "https://ok.ru/video/$id"
            }
            "VK Video" -> {
                val owner = first(row, "owner_id", "ownerId")
                id = owner + "_" + str(row["id"])
                if (!id.matches(Regex("-?[0-9]+_[0-9]+")) || truth(row["content_restricted"]) ||
                    str(obj(row["restriction"])["can_play"]) == "0") return@mapNotNull null
                page = "https://vkvideo.ru/video$id"
            }
            "Dzen" -> {
                id = first(row, "id", "videoId", "publicationId")
                if (!id.matches(Regex("[A-Za-z0-9_-]{6,160}"))) return@mapNotNull null
                page = "https://dzen.ru/video/watch/$id"
            }
            "Bilibili" -> {
                id = str(row["bvid"])
                if (!id.matches(Regex("BV[A-Za-z0-9]{10}")) || truth(row["is_pay"]) ||
                    truth(row["is_charge_video"])) return@mapNotNull null
                page = "https://www.bilibili.com/video/$id"
            }
            else -> return@mapNotNull null
        }
        if (source != "RuTube" && first(row, "title", "name").isBlank()) return@mapNotNull null
        clip(source, id, page, row)
    }.distinctBy { it.credit.key }.take(50).toList()

    fun media(url: String, roots: List<String>, referer: String, hls: Boolean, browser: Boolean = false): StockFile? {
        if (!Hls.allowed(url, roots)) return null
        val headers = buildMap {
            if (referer.isNotBlank()) put("Referer", referer)
            if (browser) put("User-Agent", BROWSER_UA)
        }
        return StockFile(url, 0, 0, headers = headers, hosts = roots, hls = hls)
    }

    fun rutubeFile(root: JsonElement, referer: String): StockFile? {
        val row = obj(root)
        require(!truth(row["detail"]))
        val balancer = row["video_balancer"]
        val links = if (balancer is JsonPrimitive) listOf(str(balancer))
        else listOf("hls", "default", "m3u8", "master", "mp4", "file", "download").map { str(obj(balancer)[it]) }
        return links.mapNotNull { url ->
            val path = runCatching { URI(url).path.lowercase() }.getOrDefault("")
            if (path.endsWith(".m3u8") || path.endsWith(".mp4")) {
                media(url, rutube, referer, path.endsWith(".m3u8"))
            } else null
        }.sortedByDescending { it.hls }.firstOrNull()
    }

    fun socialFile(payloads: List<JsonElement>, roots: List<String>, referer: String, browser: Boolean): StockFile? {
        val links = mutableListOf<StockFile>()
        for (row in payloads.asSequence().flatMap(::walk)) {
            for ((key, raw) in row) {
                val name = key.lowercase()
                if (name !in setOf("url", "hls", "mp4", "streamurl", "downloadurl", "movieurl", "hlsmanifesturl") &&
                    !name.matches(Regex("mp4_?[0-9]+"))) continue
                val url = str(raw).replace("\\/", "/")
                val lower = url.lowercase()
                if (".m3u8" in lower || ".mp4" in lower || (roots == vk && name == "hls")) {
                    media(url, roots, referer, ".m3u8" in lower || name == "hls", browser)?.let(links::add)
                }
            }
            if (roots == ok) for (video in arr(row["videos"])) {
                media(str(obj(video)["url"]), roots, referer, false)?.let(links::add)
            }
        }
        return links.sortedByDescending { it.hls }.firstOrNull()
    }

    fun biliFile(data: JsonElement, dash: Boolean): StockFile? {
        val row = obj(data)
        val entries = if (dash) arr(obj(row["dash"])["video"]).sortedByDescending {
            str(obj(it)["bandwidth"]).toLongOrNull() ?: 0
        } else arr(row["durl"])
        for (raw in entries) {
            val entry = obj(raw)
            val primary = if (dash) first(entry, "baseUrl", "base_url") else str(entry["url"])
            val urls = listOf(primary) + arr(entry["backupUrl"] ?: entry["backup_url"]).map(::str)
            for (url in urls) {
                val uri = runCatching { URI(url) }.getOrNull() ?: continue
                val host = uri.host?.lowercase() ?: continue
                if (!listOf(".bilivideo.com", ".bilivideo.cn", ".hdslb.com").any(host::endsWith) &&
                    !host.matches(Regex("upos-[a-z0-9-]{1,40}\\.akamaized\\.net"))) continue
                if (!dash && !uri.path.lowercase().let { it.endsWith(".mp4") || it.endsWith(".m4v") }) continue
                media(url, listOf("=$host"), "https://www.bilibili.com/", false)?.let { return it }
            }
        }
        return null
    }

    fun attributes(document: String, attribute: String, unescape: (String) -> String): List<JsonElement> =
        Regex(Regex.escape(attribute) + "\\s*=\\s*(['\"])(.*?)\\1", setOf(RegexOption.DOT_MATCHES_ALL,
            RegexOption.IGNORE_CASE)).findAll(document).mapNotNull {
            val raw = it.groupValues[2]
            runCatching { Json.parseToJsonElement(raw) }.getOrNull()
                ?: runCatching { Json.parseToJsonElement(unescape(raw)) }.getOrNull()
        }.toList()

    fun embedded(document: String, marker: String): List<JsonElement> =
        Regex(Regex.escape(marker)).findAll(document).mapNotNull { match ->
            val start = match.range.last + 1
            val tail = document.substring(start).trimStart(' ', '\t', '\r', '\n', '"', '\'', ':', '=')
            if (tail.firstOrNull() !in listOf('{', '[')) return@mapNotNull null
            var depth = 0
            var quoted = false
            var escaped = false
            for ((index, ch) in tail.withIndex()) {
                if (quoted) {
                    if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') quoted = false
                } else when (ch) {
                    '"' -> quoted = true
                    '{', '[' -> depth++
                    '}', ']' -> if (--depth == 0) {
                        return@mapNotNull runCatching { Json.parseToJsonElement(tail.substring(0, index + 1)) }
                            .getOrNull()
                    }
                }
            }
            null
        }.toList()
}
