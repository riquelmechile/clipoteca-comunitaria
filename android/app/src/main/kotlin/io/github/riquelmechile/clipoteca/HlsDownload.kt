package io.github.riquelmechile.clipoteca

import android.os.SystemClock
import io.github.riquelmechile.clipoteca.core.DownloadPace
import io.github.riquelmechile.clipoteca.core.Hls
import io.github.riquelmechile.clipoteca.core.StockClips
import io.github.riquelmechile.clipoteca.core.StockFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.util.Timer
import kotlin.concurrent.schedule
import javax.net.ssl.HttpsURLConnection

internal suspend fun scopedRequest(
    address: String, file: StockFile, deadline: Long, consume: suspend (InputStream) -> Unit,
) {
    require(Hls.allowed(address, file.hosts))
    val remaining = deadline - SystemClock.elapsedRealtime()
    require(remaining > 0)
    val connection = URL(address).openConnection() as HttpsURLConnection
    val timer = Timer(true)
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = minOf(10_000L, remaining).toInt()
        connection.readTimeout = minOf(20_000L, remaining).toInt()
        connection.setRequestProperty("User-Agent", STOCK_USER_AGENT)
        file.headers.forEach { (key, value) ->
            require(key in setOf("Referer", "User-Agent"))
            connection.setRequestProperty(key, value)
        }
        timer.schedule(remaining) { connection.disconnect() }
        require(connection.responseCode == 200)
        connection.inputStream.use { consume(it) }
        require(SystemClock.elapsedRealtime() < deadline)
    } finally {
        timer.cancel()
        connection.disconnect()
    }
}

internal suspend fun scopedDownload(file: StockFile, local: File, deadline: Long) {
    val began = SystemClock.elapsedRealtime()
    val budget = deadline + DownloadPace.GRACE_MS - began
    scopedRequest(file.url, file, deadline) { input ->
        local.outputStream().use { output ->
            copyBounded(input, output, StockClips.MAX_BYTES) { done ->
                require(!DownloadPace.hopeless(file.bytes, done, SystemClock.elapsedRealtime() - began, budget)) {
                    "Descarga demasiado lenta"
                }
            }
        }
    }
}

internal suspend fun downloadHls(file: StockFile, local: File, seconds: Double, deadline: Long): Double {
    var total = 0L
    suspend fun playlist(address: String): String {
        val output = ByteArrayOutputStream()
        scopedRequest(address, file, deadline) {
            copyBounded(it, output, Hls.MAX_PLAYLIST_BYTES.toLong())
        }
        total += output.size()
        return output.toString("UTF-8")
    }
    var address = file.url
    var text = playlist(address)
    val variants = Hls.master(text)
    if (variants.isNotEmpty()) {
        variants.forEach { Hls.resolve(address, it.uri, file.hosts) }
        address = Hls.resolve(address, Hls.choose(variants).uri, file.hosts)
        text = playlist(address)
    }
    val segments = Hls.window(Hls.media(text), seconds)
    val urls = segments.map { Hls.resolve(address, it.uri, file.hosts) }
    local.outputStream().buffered().use { output ->
        for (url in urls) {
            var count = 0L
            scopedRequest(url, file, deadline) {
                copyBounded(it, output, StockClips.MAX_BYTES - total) { count = it }
            }
            require(count > 0)
            total += count
        }
    }
    return segments.sumOf { it.seconds }
}
