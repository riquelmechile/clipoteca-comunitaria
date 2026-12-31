package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
data class VisualEvidence(
    val sim: Double, val prob: Double, val frames: Int, val startMs: Long? = null,
) {
    val related get() = sim >= VisualScore.MIN_SIM && prob >= VisualScore.MIN_PROB
}

object VisualScore {
    const val MIN_SIM = .22
    const val MIN_PROB = .5
    // Mean absolute luminance change on the 0–255 scale, not a calibrated shot detector.
    const val CUT_DIFF = 35.0
    val negatives = listOf(
        "a photo of a person talking", "a photo of a woman", "a photo of a man", "a photo of food",
        "a photo of a room interior", "a screenshot with text", "a photo of a street with cars",
        "a photo of a cat", "a video game screenshot", "a cartoon",
    )

    data class Frame(
        val time: Double, val sim: Double, val prob: Double,
        val sharp: Double, val bright: Double, val diff: Double,
    )
    data class Window(
        val start: Double, val sim: Double, val prob: Double, val sharp: Double, val bright: Double,
        val static: Boolean, val cuts: Int, val score: Double, val frames: Int,
    )

    fun fitMode(duration: Double, length: Double): String? = when {
        !duration.isFinite() || !length.isFinite() || length <= 0 -> null
        duration >= length -> "window"
        duration >= .42 * length -> "whole"
        else -> null
    }

    fun probabilities(similarities: DoubleArray, distractors: Array<DoubleArray>): DoubleArray {
        require(similarities.size == distractors.size)
        return DoubleArray(similarities.size) { i ->
            val logits = doubleArrayOf(similarities[i], *distractors[i]).map { it * 100 }
            val max = logits.maxOrNull() ?: 0.0
            exp(logits.first() - max) / logits.sumOf { exp(it - max) }
        }
    }

    fun trimmedMean(values: List<Double>): Double {
        require(values.isNotEmpty())
        return values.sorted().drop(values.size / 4).average()
    }

    fun summarize(frames: List<Frame>, startMs: Long? = null): VisualEvidence = VisualEvidence(
        trimmedMean(frames.map { it.sim }), trimmedMean(frames.map { it.prob }), frames.size, startMs,
    )

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        if (sorted.isEmpty()) return 0.0
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }

    fun windows(frames: List<Frame>, duration: Double, length: Double, start: Double? = null): List<Window> {
        val mode = fitMode(duration, length) ?: return emptyList()
        val span = if (mode == "whole") duration else length
        val maxStart = (duration - span - .05).coerceAtLeast(0.0)
        val starts = when {
            mode == "whole" -> listOf(0.0)
            start != null -> listOf(start)
            else -> (0..floor(maxStart / .5 + 1e-6).toInt()).map { it * .5 }
        }
        val ordered = frames.sortedBy { it.time }
        return starts.mapNotNull { s ->
            val selected = ordered.filter { it.time >= s && it.time < s + span }
            if (selected.size < if (frames.size < 4) 1 else 2) return@mapNotNull null
            val cuts = ordered.count { it.diff > CUT_DIFF && it.time > s + .15 && it.time < s + span - .15 }
            val sim = trimmedMean(selected.map { it.sim })
            val prob = trimmedMean(selected.map { it.prob })
            val sharp = ((log10(median(selected.map { it.sharp }) + 1) - 1.3) / 1.2).coerceIn(0.0, 1.0)
            val bright = selected.map { it.bright }.average()
            val dark = max(0.0, (45 - bright) / 45 * 2) + max(0.0, (bright - 235) / 20)
            val still = selected.size > 1 && median(selected.drop(1).map { it.diff }) < .6
            // Sparse mobile samples cannot estimate jerk reliably: shake penalty is zero.
            val score = 10 * (sim - .2) + 2 * prob + .8 * sharp - dark - (if (still) .6 else 0.0) - .6 * cuts
            Window(s, sim, prob, sharp, bright, still, cuts, score, selected.size)
        }.sortedWith(compareByDescending<Window> { it.score }.thenBy { it.start })
    }

    fun chooseWindow(wins: List<Window>, minSim: Double = MIN_SIM, minProb: Double = MIN_PROB):
        Pair<Window?, String> {
        if (wins.isEmpty()) return null to "no_window"
        val viable = wins.filter { it.sim >= minSim }
        if (viable.isEmpty()) return null to "low_sim"
        val best = viable.sortedWith(compareByDescending<Window> { it.score }.thenBy { it.start })
            .firstOrNull { it.prob >= minProb }
        return if (best == null) null to "low_prob" else best to "ok"
    }
}
