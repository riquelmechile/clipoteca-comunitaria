package io.github.riquelmechile.clipoteca.core

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ToneHoldTest {
    /** A spread of levels, and the same picture darkened by [exponent]. */
    private fun picture(exponent: Double = 1.0) = IntArray(256).also { histogram ->
        for (level in 8..240 step 2) {
            histogram[(255.0 * (level / 255.0).pow(exponent)).roundToInt()] += 1 + level % 5
        }
    }

    @Test fun firstFrameSetsTheBrightnessAndStaysAsItIs() {
        val hold = ToneHold()
        assertEquals(1.0, hold.next(picture()))
        assertTrue(abs(hold.next(picture()) - 1.0) < 0.02)
    }

    @Test fun darkenedFrameIsBroughtBackGradually() {
        val hold = ToneHold()
        hold.next(picture())
        // Darkened by 1.25, the picture needs 1 / 1.25 = 0.8 to come back.
        assertTrue(abs(ToneHold.solve(picture(1.25), ToneHold.mean(picture(), 1.0)) - 0.8) < 0.03)
        val first = hold.next(picture(1.25))
        assertTrue(first > 0.93 && first < 0.99, "one fifth of the way: $first")
        var last = first
        repeat(30) { last = hold.next(picture(1.25)) }
        assertTrue(abs(last - 0.8) < 0.03, "settles: $last")
    }

    @Test fun aNewPartStartsFromWhatItsFirstFrameNeeds() {
        val hold = ToneHold()
        hold.next(picture())
        repeat(30) { hold.next(picture(1.25)) }
        hold.startPart()
        // The part opens with a frame that was already corrected: nothing to undo, and no jump.
        assertTrue(abs(hold.next(picture()) - 1.0) < 0.02)
        hold.startPart()
        assertTrue(abs(hold.next(picture(1.25)) - 0.8) < 0.03)
    }

    @Test fun correctionHasLimitsAndTheTableIsACurve() {
        val black = IntArray(256).also { it[1] = 100; it[2] = 50 }
        assertEquals(ToneHold.BRIGHTEST, ToneHold.solve(black, 120.0))
        val white = IntArray(256).also { it[250] = 100 }
        assertEquals(ToneHold.DARKEST, ToneHold.solve(white, 20.0))
        assertEquals((0..255).toList(), ToneHold.table(1.0).toList())
        val lifted = ToneHold.table(0.5)
        assertEquals(0, lifted[0])
        assertEquals(255, lifted[255])
        assertTrue(abs(lifted[64] - 128) <= 1)
        assertEquals(1.0, ToneHold().apply { next(picture()) }.next(IntArray(256)))
    }
}
