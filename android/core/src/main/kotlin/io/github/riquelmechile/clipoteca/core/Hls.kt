package io.github.riquelmechile.clipoteca.core

import java.net.URI

object Hls {
    const val MAX_PLAYLIST_BYTES = 4 * 1024 * 1024
    data class Variant(val height: Int, val bandwidth: Long, val uri: String)
    data class Segment(val seconds: Double, val uri: String)

    fun allowed(address: String, roots: List<String>): Boolean {
        val uri = runCatching { URI(address) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443) &&
            roots.any { root ->
                if (root.startsWith("=")) host == root.drop(1)
                else host == root || host.endsWith("." + root)
            }
    }

    fun resolve(base: String, value: String, roots: List<String>): String =
        URI(base).resolve(value).toString().also {
            require(allowed(it, roots)) { "Host HLS no permitido" }
        }

    private fun rows(text: String): List<String> {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_PLAYLIST_BYTES)
        val lines = text.lines()
        require(lines.size <= 20_000)
        val rows = lines.map(String::trim).filter(String::isNotEmpty)
        require(rows.firstOrNull() == "#EXTM3U")
        require(rows.none { row ->
            listOf("#EXT-X-KEY", "#EXT-X-MAP", "#EXT-X-BYTERANGE").any(row::startsWith)
        })
        return rows
    }

    fun master(text: String): List<Variant> {
        val rows = rows(text)
        return rows.mapIndexedNotNull { index, row ->
            if (!row.startsWith("#EXT-X-STREAM-INF:")) return@mapIndexedNotNull null
            val uri = rows.getOrNull(index + 1)
            require(uri != null && !uri.startsWith("#"))
            val height = Regex("RESOLUTION=([0-9]+)x([0-9]+)").find(row)
                ?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val bandwidth = Regex("(?:[:,])BANDWIDTH=([0-9]+)").find(row)
                ?.groupValues?.get(1)?.toLongOrNull() ?: 0
            Variant(height, bandwidth, uri)
        }.also { require(it.size <= 32) }
    }

    fun choose(variants: List<Variant>): Variant {
        require(variants.isNotEmpty())
        return variants.filter { it.height >= 720 }
            .minWithOrNull(compareBy<Variant> { it.height }.thenBy { it.bandwidth }.thenBy { it.uri })
            ?: variants.maxWith(compareBy<Variant> { it.height }.thenBy { -it.bandwidth }.thenBy { it.uri })
    }

    fun media(text: String): List<Segment> {
        val rows = rows(text)
        require(rows.none { it.startsWith("#EXT-X-STREAM-INF:") })
        return rows.mapIndexedNotNull { index, row ->
            if (!row.startsWith("#EXTINF:")) return@mapIndexedNotNull null
            val seconds = row.substringAfter(':').substringBefore(',').toDouble()
            val uri = rows.getOrNull(index + 1)
            require(seconds.isFinite() && seconds > 0 && uri != null && !uri.startsWith("#"))
            Segment(seconds, uri)
        }.also { require(it.isNotEmpty()) }
    }

    fun window(segments: List<Segment>, seconds: Double): List<Segment> {
        require(seconds.isFinite() && seconds > 0)
        val selected = mutableListOf<Segment>()
        var total = 0.0
        for (segment in segments) {
            if (total >= minOf(40.0, seconds + 2) || total + segment.seconds > 40) break
            selected += segment
            total += segment.seconds
        }
        require(selected.isNotEmpty())
        return selected
    }
}
