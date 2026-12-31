package io.github.riquelmechile.clipoteca.core

import java.text.Normalizer
import kotlin.math.*

data class CompositionLayout(
    val width: Double, val height: Double, val left: Double, val blockWidth: Double,
    val top: Double, val centered: Boolean, val title: Double, val intro: Double, val sub: Double,
    val capLeft: Double, val capWidth: Double, val capTop: Double, val capFont: Double,
    val safeLeft: Double, val safeTop: Double, val safeRight: Double, val safeBottom: Double,
    val scale: Double = 1.0,
) {
    val titleZoneHeight get() = capTop - top - 96 * scale

    fun scaled(w: Int, h: Int): CompositionLayout {
        val s = min(w / width, h / height)
        return copy(width = width * s, height = height * s, left = left * s, blockWidth = blockWidth * s,
            top = top * s, title = title * s, intro = intro * s, sub = sub * s,
            capLeft = capLeft * s, capWidth = capWidth * s, capTop = capTop * s, capFont = capFont * s,
            safeLeft = safeLeft * s, safeTop = safeTop * s, safeRight = safeRight * s,
            safeBottom = safeBottom * s, scale = scale * s)
    }
}

data class TitleSizes(val title: Double, val sub: Double)
data class CaptionChunk(val words: List<Word>, val start: Double, val end: Double, val font: Double)

object SceneComposition {
    fun layout(aspect: String): CompositionLayout = when (aspect) {
        "9:16" -> CompositionLayout(1080.0, 1920.0, 110.0, 860.0, 300.0, true,
            104.0, 130.0, 50.0, 120.0, 840.0, 1500.0, 60.0, 108.0, 192.0, 972.0, 1728.0)
        "16:9" -> CompositionLayout(1920.0, 1080.0, 120.0, 760.0, 230.0, false,
            92.0, 110.0, 44.0, 260.0, 1400.0, 890.0, 54.0, 96.0, 54.0, 1824.0, 1026.0)
        "1:1" -> CompositionLayout(1080.0, 1080.0, 90.0, 900.0, 80.0, true,
            70.0, 84.0, 36.0, 90.0, 900.0, 900.0, 46.0, 54.0, 54.0, 1026.0, 1026.0)
        else -> error("Formato inválido")
    }

    private val whitespace = Regex("\\s+")
    fun words(text: String): List<String> = text.trim().split(whitespace).filter { it.isNotEmpty() }
    private val advances = mapOf(
        'a' to 0.75, 'b' to 0.79, 'c' to 0.66, 'd' to 0.79, 'e' to 0.75, 'f' to 0.48,
        'g' to 0.79, 'h' to 0.79, 'i' to 0.38, 'j' to 0.38, 'k' to 0.74, 'l' to 0.38,
        'm' to 1.15, 'n' to 0.79, 'o' to 0.76, 'p' to 0.79, 'q' to 0.79, 'r' to 0.55,
        's' to 0.66, 't' to 0.53, 'u' to 0.79, 'v' to 0.72, 'w' to 1.02, 'x' to 0.71,
        'y' to 0.72, 'z' to 0.65, 'A' to 0.86, 'B' to 0.84, 'C' to 0.81, 'D' to 0.92,
        'E' to 0.76, 'F' to 0.76, 'G' to 0.91, 'H' to 0.93, 'I' to 0.41, 'J' to 0.41,
        'K' to 0.86, 'L' to 0.71, 'M' to 1.10, 'N' to 0.93, 'O' to 0.94, 'P' to 0.81,
        'Q' to 0.94, 'R' to 0.85, 'S' to 0.80, 'T' to 0.76, 'U' to 0.90, 'V' to 0.86,
        'W' to 1.22, 'X' to 0.85, 'Y' to 0.80, 'Z' to 0.80, '0' to 0.77, '1' to 0.77,
        '2' to 0.77, '3' to 0.77, '4' to 0.77, '5' to 0.77, '6' to 0.77, '7' to 0.77,
        '8' to 0.77, '9' to 0.77,
    )

    fun captionUnits(words: List<String>): Double {
        val widths = words.map { word ->
            Normalizer.normalize(word, Normalizer.Form.NFD).sumOf { c ->
                if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) 0.0 else advances[c] ?: 1.2
            }
        }
        return widths.sum() + 0.4 * words.size + 0.74 + 0.08 * (widths.maxOrNull() ?: 0.0)
    }

    fun fit(text: String, base: Double, width: Double, k: Double = 0.6): Double =
        floor(min(base, width / ((words(text).maxOfOrNull { it.length } ?: 1) * k))).coerceAtLeast(1.0)

    fun wrappedLines(text: String, size: Double, width: Double): Int {
        val tokens = words(text)
        if (tokens.isEmpty()) return 0
        var lines = 1
        var used = 0.0
        for (word in tokens) {
            val advance = captionUnits(listOf(word)) * size
            if (used > 0 && used + advance > width) {
                lines++
                used = 0.0
            }
            used += advance
        }
        return lines
    }

    fun titleSizes(scene: Scene, layout: CompositionLayout): TitleSizes {
        // Calculate at reference resolution, then scale so half-size canvases stay proportional.
        val s = layout.scale
        val width = layout.blockWidth / s
        var title = fit(scene.title, (if (scene.type == "intro") layout.intro else layout.title) / s, width)
        var sub = fit(scene.sub, layout.sub / s, width, 0.55)
        while (wrappedLines(scene.title, title, width) * title * 1.1 +
            wrappedLines(scene.sub, sub, width) * sub * 1.2 + sub * 0.6 > layout.titleZoneHeight / s ||
            words(scene.title).any { captionUnits(listOf(it)) * title > width } ||
            words(scene.sub).any { captionUnits(listOf(it)) * sub > width }) {
            if (title >= sub) title-- else sub--
            if (title < 1 || sub < 1) break
        }
        return TitleSizes(title.coerceAtLeast(1.0) * s, sub.coerceAtLeast(1.0) * s)
    }

    fun captionChunks(words: List<Word>, length: Double, layout: CompositionLayout): List<CaptionChunk> {
        val s = layout.scale
        val width = layout.capWidth / s
        val font = layout.capFont / s
        val groups = mutableListOf<List<Word>>()
        var current = mutableListOf<Word>()
        for (word in words.filter { it.text.isNotBlank() }) {
            if (current.isNotEmpty() && captionUnits(current.map { it.text } + word.text) > (width - 6) / font) {
                groups += current
                current = mutableListOf()
            }
            current += word
            if (current.size >= 4 || word.text.last() in ".,:;!?") {
                groups += current
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) groups += current
        return groups.mapIndexedNotNull { i, group ->
            val start = group.first().start
            val next = groups.getOrNull(i + 1)?.first()?.start ?: (group.last().end + 0.4)
            val end = minOf(next, group.last().end + 0.6, length)
            val duration = round(max(min(0.3, next - start - 0.002), end - start) * 1000) / 1000
            val size = max(30.0, min(font, floor((width - 6) / captionUnits(group.map { it.text })))) * s
            if (duration <= 0 || start >= length) null
            else CaptionChunk(group, start, min(length, start + duration), size)
        }
    }

    fun backOut(p: Double, s: Double): Double {
        val x = p.coerceIn(0.0, 1.0) - 1
        return 1 + (s + 1) * x * x * x + s * x * x
    }
    fun power2Out(p: Double): Double = 1 - (1 - p.coerceIn(0.0, 1.0)).pow(2)
    fun power3Out(p: Double): Double = 1 - (1 - p.coerceIn(0.0, 1.0)).pow(3)
    fun power2In(p: Double): Double = p.coerceIn(0.0, 1.0).pow(2)
    fun wordStart(index: Int, beat: Double) = 0.05 + index * beat / 2
    fun wordProgress(t: Double, index: Int, beat: Double) = backOut((t - wordStart(index, beat)) / 0.35, 2.2)
    fun subStart(beat: Double, length: Double) = min(2 * beat, length * 0.3)
    fun subProgress(t: Double, beat: Double, length: Double) = power2Out((t - subStart(beat, length)) / 0.35)
    fun exitProgress(t: Double, length: Double, last: Boolean) =
        if (last) 0.0 else power2In((t - (length - 0.22)) / 0.2)
    fun clipScale(t: Double) = 1.06 - 0.06 * power3Out(t / 0.45)
    fun pillProgress(t: Double, start: Double) = backOut((t - start) / 0.12, 2.0)
}
