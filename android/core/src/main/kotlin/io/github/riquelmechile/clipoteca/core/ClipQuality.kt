package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.Serializable
import kotlin.math.*

data class GrayFrame(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height)
        require(pixels.all { it in 0..255 })
    }
}

data class FrameSample(val seconds: Double, val frame: GrayFrame)

@Serializable
data class ClipInspection(
    val samples: Int = 0,
    val hash: Long? = null,
    val black: Boolean = false,
    val frozen: Boolean = false,
    val repeated: Boolean = false,
    val key: String = "",
) {
    val reviewed get() = samples > 0
    val bad get() = black || frozen || repeated
}

object ClipQuality {
    fun black(frame: GrayFrame): Boolean =
        frame.pixels.count { it < .08 * 255 }.toDouble() / frame.pixels.size >= .98

    fun difference(a: GrayFrame, b: GrayFrame): Double {
        require(a.width == b.width && a.height == b.height)
        return a.pixels.indices.sumOf { abs(a.pixels[it] - b.pixels[it]).toLong() } /
            (255.0 * a.pixels.size)
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    // Exact fractional pixel-area averaging, including for dimensions smaller than 32.
    private fun resize(frame: GrayFrame): DoubleArray {
        val sx = frame.width / 32.0
        val sy = frame.height / 32.0
        return DoubleArray(1024) { index ->
            val x0 = index % 32 * sx
            val y0 = index / 32 * sy
            val x1 = min(frame.width.toDouble(), x0 + sx)
            val y1 = min(frame.height.toDouble(), y0 + sy)
            var sum = 0.0
            for (y in floor(y0).toInt() until ceil(y1).toInt()) {
                for (x in floor(x0).toInt() until ceil(x1).toInt()) {
                    val weight = (min(x1, x + 1.0) - max(x0, x.toDouble())) *
                        (min(y1, y + 1.0) - max(y0, y.toDouble()))
                    sum += frame.pixels[y * frame.width + x] * weight
                }
            }
            sum / ((x1 - x0) * (y1 - y0))
        }
    }

    private val cosine = Array(8) { k -> DoubleArray(32) { n -> cos(PI * (n + .5) * k / 32) } }

    fun phash(frame: GrayFrame): Long {
        val small = resize(frame)
        val mean = small.average()
        val horizontal = Array(32) { y ->
            DoubleArray(8) { u ->
                (0 until 32).sumOf { x -> (small[y * 32 + x] - mean) * cosine[u][x] }
            }
        }
        val low = DoubleArray(64) { index ->
            val u = index % 8
            val v = index / 8
            val value = if (index == 0) mean * 1024 else
                (0 until 32).sumOf { y -> horizontal[y][u] * cosine[v][y] }
            if (abs(value) < 1e-7) 0.0 else value
        }
        val sorted = low.sorted()
        val median = (sorted[31] + sorted[32]) / 2
        return low.fold(0L) { hash, value -> (hash shl 1) or if (value > median) 1L else 0L }
    }

    /**
     * [center] is the frame the fingerprint comes from when the caller sampled it apart.
     * [exact] is false when the frames are only key frames: equal frames then prove nothing.
     */
    fun series(
        samples: List<FrameSample>, photo: Boolean = false, center: GrayFrame? = null, exact: Boolean = true,
    ): ClipInspection {
        if (samples.isEmpty()) return ClipInspection()
        require(samples.all { it.seconds.isFinite() && it.seconds >= 0 })
        require(samples.zipWithNext().all { (a, b) -> b.seconds > a.seconds })
        if (photo) return ClipInspection(1, phash(samples.first().frame), black(samples.first().frame))
        var blackRun = false
        var frozen = false
        var freezeStart = samples.first().seconds
        for ((a, b) in samples.zipWithNext()) {
            if (black(a.frame) && black(b.frame)) blackRun = true
            if (a.frame.width == b.frame.width && a.frame.height == b.frame.height &&
                difference(a.frame, b.frame) < .003) {
                if (b.seconds - freezeStart >= 1.5) frozen = true
            } else {
                freezeStart = b.seconds
            }
        }
        val middle = (samples.first().seconds + samples.last().seconds) / 2
        val chosen = center ?: (samples.minByOrNull { abs(it.seconds - middle) } ?: samples.first()).frame
        if (!exact) return ClipInspection(samples.size, phash(chosen), samples.all { black(it.frame) }, false)
        return ClipInspection(samples.size, phash(chosen), blackRun, frozen)
    }

    fun repeats(hash: Long?, others: Iterable<ClipInspection>): Boolean =
        hash != null && others.any { it.hash?.let { other -> hamming(hash, other) <= 6 } == true }
}
