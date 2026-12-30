package io.github.riquelmechile.clipoteca

import android.content.Context
import android.text.Html
import io.github.riquelmechile.clipoteca.core.ExperimentalClips as E
import io.github.riquelmechile.clipoteca.core.Hls
import io.github.riquelmechile.clipoteca.core.StockClip
import io.github.riquelmechile.clipoteca.core.StockFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.net.CookieManager
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal const val EXPERIMENTAL = "Experimental: puede dejar de funcionar sin aviso"

internal class ExperimentalSource(context: Context, private val spec: SourceSpec) :
    StockSource(context, "", spec.label) {
    override val requiresKey = false
    override fun cacheOrientation(orientation: String) = ""
    private var token = ""
    private var expiry = 0L
    private var mixin = ""
    private var keysUntil = 0L
    private val cookies = CookieManager()
    private val biliHeaders = mapOf(
        "User-Agent" to E.BROWSER_UA, "Referer" to "https://www.bilibili.com/",
        "Origin" to "https://www.bilibili.com", "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
    )
    private val vkHeaders = mapOf("Origin" to "https://vkvideo.ru", "Referer" to "https://vkvideo.ru/")
    private fun url(base: String, params: Map<String, String>): String =
        base + "?" + params.entries.joinToString("&") { E.encode(it.key) + "=" + E.encode(it.value) }
    private fun unescape(value: String): String = Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString()
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
    private suspend fun get(base: String, params: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): JsonElement = json(bankRequest(if (params.isEmpty()) base else url(base, params), headers))

    private suspend fun document(
        original: String, roots: List<String>, headers: Map<String, String> = emptyMap(),
        dzen: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        var address = original
        repeat(4) {
            require(Hls.allowed(address, roots))
            val uri = URI(address)
            val connection = URL(address).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", STOCK_USER_AGENT)
                headers.forEach(connection::setRequestProperty)
                if (dzen) cookies.get(uri, emptyMap()).forEach { (key, values) ->
                    connection.setRequestProperty(key, values.joinToString("; "))
                }
                val status = connection.responseCode
                if (dzen) cookies.put(uri, connection.headerFields.filterKeys { it != null })
                if (status in listOf(301, 302, 303, 307, 308)) {
                    val target = URI(address).resolve(requireNotNull(connection.getHeaderField("Location"))).toString()
                    val sso = URI(target).host.orEmpty().startsWith("sso.")
                    address = if (dzen && (sso || !Hls.allowed(target, roots))) original else target
                } else {
                    require(status == 200)
                    val output = ByteArrayOutputStream()
                    connection.inputStream.use { copyBounded(it, output, if (dzen) 8L shl 20 else 4L shl 20) }
                    val text = output.toString("UTF-8")
                    if (!dzen || "videoMetaResponse" in text || "oneVideoStreams" in text ||
                        ("sso.dzen.ru" !in text && "sso.passport.yandex.ru" !in text)) return@withContext text
                    address = original
                }
            } finally {
                connection.disconnect()
            }
        }
        throw StockError("No se pudo obtener la página")
    }

    private suspend fun vkToken(): String {
        val now = System.currentTimeMillis() / 1000
        if (token.isNotBlank() && now < expiry - 60) return token
        val payload = E.obj(json(bankRequest("https://login.vk.com/?act=get_anonym_token",
            vkHeaders + ("Content-Type" to "application/x-www-form-urlencoded"), "client_id=6287487")))
        require(payload["error"] == null)
        val nested = E.obj(payload["data"])
        token = E.first(payload, "token", "access_token").ifBlank { E.first(nested, "token", "access_token") }
        expiry = E.first(payload, "expired_at", "expires_at").ifBlank {
            E.first(nested, "expired_at", "expires")
        }.toLongOrNull() ?: (now + 3600)
        require(token.isNotBlank())
        return token
    }

    private suspend fun vk(method: String, params: Map<String, String>): JsonElement {
        val data = E.obj(get("https://api.vkvideo.ru/method/$method",
            params + mapOf("access_token" to vkToken(), "v" to "5.282"), vkHeaders))
        require(data["error"] == null)
        return requireNotNull(data["response"])
    }

    private suspend fun signed(endpoint: String, params: Map<String, String>): JsonElement {
        repeat(2) {
            val now = System.currentTimeMillis() / 1000
            if (mixin.isEmpty() || now >= keysUntil) {
                val nav = E.obj(get("https://api.bilibili.com/x/web-interface/nav", headers = biliHeaders))
                val images = E.obj(E.obj(nav["data"])["wbi_img"])
                fun stem(name: String) = URI(E.str(images[name])).path.substringAfterLast('/').substringBefore('.')
                mixin = E.mixin(stem("img_url"), stem("sub_url"))
                keysUntil = now + 86400
            }
            val request = "https://api.bilibili.com$endpoint?" + E.sign(params, mixin, now)
            val response = E.obj(json(bankRequest(request, biliHeaders)))
            val code = E.str(response["code"])
            if (code in listOf("-352", "-403") && it == 0) mixin = ""
            else {
                require(code == "0" || code.isEmpty())
                return requireNotNull(response["data"])
            }
        }
        throw StockError("Firma WBI rechazada")
    }

    override suspend fun fetch(query: String, orientation: String, language: String): List<StockClip> {
        val data = when (spec) {
            SourceSpec.RUTUBE -> get("https://rutube.ru/api/search/video/", mapOf(
                "query" to query, "page" to "1", "limit" to "30", "client" to "wdp",
            )).also { require(!E.truth(E.obj(it)["detail"])) }
            SourceSpec.OK -> JsonArray(E.attributes(document("https://ok.ru/video/search/" + E.encode(query),
                E.ok), "data-props", ::unescape))
            SourceSpec.VK -> vk("catalog.getVideoSearchWeb2", mapOf(
                "q" to query, "count" to "30", "content_type" to "video",
            ))
            SourceSpec.DZEN -> get("https://dzen.ru/api/web/v1/zen-search",
                mapOf("query" to query, "type_filter" to "video", "page" to "0"))
            SourceSpec.BILIBILI -> signed("/x/web-interface/wbi/search/type",
                mapOf("search_type" to "video", "keyword" to query, "page" to "1"))
            else -> error("Fuente inválida")
        }
        return E.search(name, data)
    }

    override suspend fun hydrate(clip: StockClip): StockClip {
        val id = clip.credit.id
        val page = clip.credit.page
        val file: StockFile? = when (spec) {
            SourceSpec.RUTUBE -> E.rutubeFile(get("https://rutube.ru/api/play/options/$id/",
                mapOf("format" to "json", "no_404" to "true", "mq" to "all"), mapOf("Referer" to page)), page)
            SourceSpec.OK -> {
                val embed = "https://ok.ru/videoembed/$id"
                val doc = document(embed, E.ok, mapOf("Referer" to "https://ok.ru/"))
                val payloads = E.attributes(doc, "data-options", ::unescape)
                val expanded = payloads.toMutableList()
                for (row in payloads.asSequence().flatMap(E::walk)) {
                    val metadata = E.first(row, "metadata", "flashvars.metadata")
                    if (metadata.isNotBlank()) runCatching { json(unescape(metadata)) }.getOrNull()?.let(expanded::add)
                    val remote = E.str(row["metadataUrl"])
                    if (Hls.allowed(remote, listOf("ok.ru"))) expanded += get(remote)
                }
                E.socialFile(expanded, E.ok, embed, false)
            }
            SourceSpec.VK -> {
                val payload = vk("video.getByIds", mapOf("videos" to id, "video_fields" to "files"))
                val row = E.walk(payload).firstOrNull {
                    E.first(it, "owner_id", "ownerId") + "_" + E.str(it["id"]) == id
                }
                E.socialFile(listOf(E.obj(row?.get("files"))), E.vk, page, false)
            }
            SourceSpec.DZEN -> {
                val doc = document(page, E.dzen, mapOf("Referer" to "https://dzen.ru/", "User-Agent" to E.BROWSER_UA,
                    "Accept" to "text/html,application/xhtml+xml,*/*", "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8"),
                    dzen = true)
                E.socialFile(E.embedded(doc, "videoMetaResponse") + E.embedded(doc, "oneVideoStreams"),
                    E.dzen, page, true)
            }
            SourceSpec.BILIBILI -> {
                val pages = E.obj(get("https://api.bilibili.com/x/player/pagelist", mapOf("bvid" to id), biliHeaders))
                val cid = E.str(E.obj(E.arr(pages["data"]).firstOrNull())["cid"])
                require((cid.toLongOrNull() ?: 0) > 0)
                val params = mapOf("bvid" to id, "cid" to cid, "qn" to "64")
                E.biliFile(signed("/x/player/wbi/playurl", params + mapOf(
                    "fnval" to "1", "platform" to "html5", "high_quality" to "1")), false)
                    ?: E.biliFile(signed("/x/player/wbi/playurl", params + mapOf(
                        "fnval" to "16", "platform" to "pc")), true)
            }
            else -> null
        }
        return clip.copy(files = listOfNotNull(file))
    }
}
