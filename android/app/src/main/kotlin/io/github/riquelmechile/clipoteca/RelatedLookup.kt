package io.github.riquelmechile.clipoteca

import android.content.Context
import android.os.SystemClock
import io.github.riquelmechile.clipoteca.core.TextRelevance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object RelatedLookup {
    private const val API = "https://www.wikidata.org/w/api.php"
    private const val TTL = 24 * 60 * 60 * 1000L
    private val userAgent = "ClipotecaAndroid/" + BuildConfig.VERSION_NAME +
        " (+https://github.com/riquelmechile/clipoteca-comunitaria)"

    private fun JsonElement?.obj() = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonElement?.arr() = (this as? JsonArray).orEmpty()
    private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private suspend fun request(params: Map<String, String>, deadline: Long): JsonObject {
        fun timeLeft() = (deadline - SystemClock.elapsedRealtime()).coerceAtMost(4500).toInt().also {
            require(it > 0)
        }
        val query = params.entries.joinToString("&") { (key, value) -> key + "=" + encoded(value) }
        val connection = URL("$API?$query").openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeLeft()
            connection.readTimeout = timeLeft()
            connection.setRequestProperty("User-Agent", userAgent)
            require(connection.responseCode == 200)
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    connection.readTimeout = timeLeft()
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 1024 * 1024)
                    output.write(buffer, 0, count)
                }
            }
            return Json.parseToJsonElement(output.toString("UTF-8")).jsonObject
        } finally {
            connection.disconnect()
        }
    }

    suspend fun find(context: Context, seed: String, sceneDeadline: Long): Map<String, List<String>> {
        if (seed.isBlank() || SystemClock.elapsedRealtime() >= sceneDeadline) return emptyMap()
        val cache = File(context.cacheDir, "stock-search-v1")
        val file = File(cache, hash("related-v1\n" + TextRelevance.fold(seed)) + ".json")
        val now = System.currentTimeMillis()
        if (file.isFile && now - file.lastModified() in 0 until TTL && file.length() <= 65536L) {
            runCatching { Json.decodeFromString<Map<String, List<String>>>(file.readText()) }.getOrNull()?.let {
                return it
            }
        }
        val deadline = minOf(sceneDeadline, SystemClock.elapsedRealtime() + 4500)
        return try {
            val hits = request(mapOf(
                "action" to "wbsearchentities", "search" to seed, "language" to "en", "uselang" to "en",
                "type" to "item", "limit" to "12", "format" to "json",
            ), deadline)["search"].arr()
            val hit = hits.map { it.obj() }.firstOrNull {
                !TextRelevance.badDescription(it.str("description")) &&
                    TextRelevance.sufficientQueryMatch(listOf(seed), it.str("label"), it["match"].obj().str("text"))
            }
            val id = hit?.str("id").orEmpty()
            val result = if (!id.matches(Regex("Q[0-9]+"))) emptyMap() else {
                val entity = request(mapOf(
                    "action" to "wbgetentities", "ids" to id, "props" to "labels|aliases|descriptions",
                    "languages" to "es|en", "format" to "json",
                ), deadline)["entities"].obj()[id].obj()
                listOf("en", "es").associateWith { lang ->
                    val description = entity["descriptions"].obj()[lang].obj().str("value")
                    if (TextRelevance.badDescription(description)) emptyList()
                    else listOf(entity["labels"].obj()[lang].obj().str("value")) +
                        entity["aliases"].obj()[lang].arr().map { it.obj().str("value") }
                }
            }
            cache.mkdirs()
            val part = File.createTempFile("related-", ".part", cache)
            try {
                part.writeText(Json.encodeToString(result))
                part.renameTo(file)
            } finally {
                part.delete()
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
