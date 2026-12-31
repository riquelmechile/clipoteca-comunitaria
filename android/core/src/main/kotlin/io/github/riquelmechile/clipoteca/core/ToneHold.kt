package io.github.riquelmechile.clipoteca.core

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Keeps a generated clip as bright as its first frame.
 *
 * The on-device video model darkens every two-second part a little, crushing the shadows while the
 * highlights stay, and a clip made of several parts starts each one from the last, already darker,
 * frame. Measured on a clip of three parts: mean luma fell from 82 to 33 and the pixels that are
 * nearly black went from 9 % to 59 %. A power curve undoes that kind of darkening without lifting
 * black to grey. The exponent follows the frames smoothly within a part and starts anew with each
 * part, whose first frame is the corrected frame handed over from the part before.
 */
class ToneHold(private val follow: Double = 0.2) {
    private var target = Double.NaN
    private var exponent = 1.0
    private var fresh = true

    /** The next frame opens a part. */
    fun startPart() {
        fresh = true
    }

    /**
     * The exponent for the frame with this luma [histogram] of 256 levels: each channel value v is to
     * become 255 · (v / 255) ^ exponent. The first frame ever seen sets the brightness to keep and is
     * left as it is.
     */
    fun next(histogram: IntArray): Double {
        require(histogram.size == 256)
        if (histogram.all { it == 0 }) return exponent
        if (target.isNaN()) {
            target = mean(histogram, 1.0)
            fresh = false
            return 1.0
        }
        val wanted = solve(histogram, target)
        exponent = if (fresh) wanted else exponent + follow * (wanted - exponent)
        fresh = false
        return exponent
    }

    companion object {
        /** A frame is never brightened or darkened beyond these exponents. */
        const val BRIGHTEST = 0.5
        const val DARKEST = 1.6

        /** Mean level of [histogram] once every level has gone through [exponent]. */
        fun mean(histogram: IntArray, exponent: Double): Double {
            var count = 0L
            var sum = 0.0
            for (level in 0..255) {
                val pixels = histogram[level]
                if (pixels == 0) continue
                count += pixels
                sum += pixels * 255.0 * (level / 255.0).pow(exponent)
            }
            return if (count == 0L) 0.0 else sum / count
        }

        /** The exponent between [BRIGHTEST] and [DARKEST] that brings the mean of [histogram] to [target]. */
        fun solve(histogram: IntArray, target: Double): Double {
            var bright = BRIGHTEST
            var dark = DARKEST
            if (mean(histogram, bright) <= target) return bright
            if (mean(histogram, dark) >= target) return dark
            repeat(24) {
                val middle = (bright + dark) / 2
                if (mean(histogram, middle) > target) bright = middle else dark = middle
            }
            return (bright + dark) / 2
        }

        /** The 256 output levels for [exponent]. */
        fun table(exponent: Double): IntArray =
            IntArray(256) { (255.0 * (it / 255.0).pow(exponent)).roundToInt().coerceIn(0, 255) }
    }
}
