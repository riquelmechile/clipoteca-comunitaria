package io.github.riquelmechile.clipoteca.core

import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class ClipCredit(
    val source: String,
    val id: String,
    val author: String = "",
    val page: String = "",
    val origin: String = "",
    val license: String = "",
    val generatedPrompt: String? = null,
    val generatedSeed: Long? = null,
) {
    val key: String get() = source + ":" + id
}

@Serializable
data class StockFile(
    val url: String,
    val width: Int,
    val height: Int,
    val bytes: Long = 0,
    val headers: Map<String, String> = emptyMap(),
    val hosts: List<String> = emptyList(),
    val hls: Boolean = false,
) {
    val pixels: Long get() = width.toLong() * height
}

@Serializable
data class StockClip(
    val credit: ClipCredit,
    val seconds: Double,
    val files: List<StockFile>,
    val locator: String = "",
    val bytes: Long = 0,
    val text: String = "",
    val title: String = "",
    val originText: String = "",
    val description: String = "",
)

/** Decides when a clip download is not worth waiting for. */
object DownloadPace {
    /** Time a download gets before its speed is judged. */
    const val PROBE_MS = 4_000L

    /** How far past the scene deadline a download that is about to finish may run. */
    const val GRACE_MS = 20_000L

    /**
     * Whether a download cannot arrive in time: the budget is spent, or after [PROBE_MS] its speed
     * says the [bytes] of the file will not fit in [budgetMs]. With [bytes] unknown (0 or less)
     * only the budget counts.
     */
    fun hopeless(bytes: Long, done: Long, elapsedMs: Long, budgetMs: Long): Boolean =
        elapsedMs >= budgetMs ||
            (bytes > 0 && elapsedMs >= PROBE_MS && bytes.toDouble() * elapsedMs > done.toDouble() * budgetMs)
}

object StockClips {
    const val MAX_BYTES = 300L * 1024 * 1024

    fun orientation(format: VideoFormat): String = when (format) {
        VideoFormat.VERTICAL -> "portrait"
        VideoFormat.HORIZONTAL -> "landscape"
        VideoFormat.SQUARE -> "square"
    }

    fun safeUrl(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null
    }

    fun directUrl(value: String): Boolean = safeUrl(value) &&
        URI(value).path.orEmpty().lowercase().let { path ->
            listOf(".mp4", ".m4v", ".webm").any { path.endsWith(it) }
        }

    fun choose(files: List<StockFile>, orientation: String): StockFile? {
        val valid = files.filter {
            (if (it.hosts.isEmpty()) directUrl(it.url) else Hls.allowed(it.url, it.hosts)) && it.width >= 0 && it.height >= 0 && it.bytes in 0..MAX_BYTES
        }
        fun matches(file: StockFile): Boolean = file.width > 0 && file.height > 0 && when (orientation) {
            "portrait" -> file.height > file.width
            "square" -> file.width == file.height
            else -> file.width > file.height
        }
        val pool = valid.filter(::matches).ifEmpty {
            valid.filter { it.width > 0 && it.height > 0 && it.width > it.height }
        }.ifEmpty { valid.filter { it.width == 0 || it.height == 0 } }
        pool.firstOrNull { it.hls }?.let { return it }
        val hd = pool.filter { minOf(it.width, it.height) >= 1080 }
        // A Full HD file is preferred to 4K even when a 4K byte estimate is missing.
        return hd.minWithOrNull(compareBy<StockFile> { it.pixels }.thenBy {
            if (it.bytes > 0) it.bytes else Long.MAX_VALUE
        }) ?: pool.maxWithOrNull(compareBy<StockFile> { it.pixels }.thenBy { -it.bytes })
    }

    fun candidates(clips: List<StockClip>, minimumMs: Long, orientation: String): List<Pair<StockClip, StockFile>> =
        clips.filter { it.seconds.isFinite() && (it.seconds == 0.0 || it.seconds * 1000 >= minimumMs) }
            .mapNotNull { clip -> choose(clip.files, orientation)?.let { clip to it } }

    private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.array(name: String): JsonArray = this[name] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.str(name: String): String = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.int(name: String): Int = (this[name] as? JsonPrimitive)?.intOrNull ?: 0
    private fun JsonObject.long(name: String): Long = (this[name] as? JsonPrimitive)?.longOrNull ?: 0
    private fun JsonObject.seconds(): Double = (this["duration"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
    private fun page(value: String) = value.takeIf(::safeUrl).orEmpty()

    fun pexels(root: JsonElement): List<StockClip> = root.obj().array("videos").mapNotNull { item ->
        val clip = item.obj()
        val id = clip.str("id")
        val user = clip["user"].obj()
        val files = clip.array("video_files").mapNotNull { element ->
            val file = element.obj()
            if (file.str("file_type") != "video/mp4") null
            else StockFile(file.str("link"), file.int("width"), file.int("height"))
                .takeIf { safeUrl(it.url) && it.width > 0 && it.height > 0 }
        }
        val seconds = clip.seconds()
        if (id.isBlank() || !seconds.isFinite() || seconds <= 0 || files.isEmpty()) null
        else StockClip(ClipCredit("Pexels", id, user.str("name"), page(clip.str("url"))), seconds, files,
            text = (clipText(clip) + " " + page(clip.str("url")).trimEnd('/').substringAfterLast('/')
                .replace('-', ' ')).take(500),
            title = clipTitle(clip), originText = page(clip.str("url")).trimEnd('/').substringAfterLast('/')
                .replace('-', ' '), description = clipDescription(clip))
    }

    fun pixabay(root: JsonElement): List<StockClip> = root.obj().array("hits").mapNotNull { item ->
        val clip = item.obj()
        val id = clip.str("id")
        val versions = clip["videos"].obj()
        val files = listOf("large", "medium", "small", "tiny").mapNotNull { key ->
            val file = versions[key].obj()
            StockFile(file.str("url"), file.int("width"), file.int("height"), file.long("size"))
                .takeIf { safeUrl(it.url) && it.width > 0 && it.height > 0 && it.bytes in 1..MAX_BYTES }
        }
        val seconds = clip.seconds()
        if (id.isBlank() || !seconds.isFinite() || seconds <= 0 || files.isEmpty()) null
        else StockClip(ClipCredit("Pixabay", id, clip.str("user"), page(clip.str("pageURL"))), seconds, files,
            text = clipText(clip), title = clipTitle(clip), description = clipDescription(clip))
    }
}

fun creditText(credits: List<ClipCredit>): String = buildString {
    if (credits.any { it.source == "Pexels" }) appendLine("Videos de Pexels: https://www.pexels.com/")
    credits.distinctBy { it.key }.forEach { credit ->
        append(credit.source)
        append(" · ")
        append(credit.id)
        if (credit.author.isNotBlank()) append(" · " + credit.author)
        if (credit.origin.isNotBlank()) append(" · Origen: " + credit.origin)
        if (credit.license.isNotBlank()) append(" · Licencia: " + credit.license)
        if (credit.page.isNotBlank()) append(" · " + credit.page)
        appendLine()
    }
}.trim()

