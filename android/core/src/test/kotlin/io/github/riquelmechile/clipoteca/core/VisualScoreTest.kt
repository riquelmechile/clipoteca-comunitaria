package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class VisualScoreTest {
    @Test fun fitting() {
        assertEquals("window", VisualScore.fitMode(8.0, 4.0))
        assertEquals("whole", VisualScore.fitMode(2.0, 4.0))
        assertNull(VisualScore.fitMode(1.0, 4.0))
        assertNull(VisualScore.fitMode(1.0, 0.0))
    }

    @Test fun softmax() {
        val p = VisualScore.probabilities(doubleArrayOf(.3, .2), arrayOf(doubleArrayOf(.2), doubleArrayOf(.2)))
        assertTrue(p[0] > .999)
        assertEquals(.5, p[1], 1e-10)
        assertEquals(1.0, VisualScore.probabilities(doubleArrayOf(.2), arrayOf(doubleArrayOf()))[0])
    }

    @Test fun windowsAndRejections() {
        val frames = (0..7).map { i ->
            VisualScore.Frame(i.toDouble(), if (i >= 4) .4 else .1, .9, 150.0, 100.0, 3.0)
        }
        val wins = VisualScore.windows(frames, 8.0, 3.5)
        val (best, reason) = VisualScore.chooseWindow(wins)
        assertEquals("ok", reason)
        // The lowest quarter is removed; the tied earliest eligible window starts at 3 s.
        assertEquals(3.0, best?.start)
        assertEquals("low_sim", VisualScore.chooseWindow(wins.map { it.copy(sim = .1) }).second)
        assertEquals("low_prob", VisualScore.chooseWindow(wins.map { it.copy(prob = .1) }).second)
        assertEquals("no_window", VisualScore.chooseWindow(emptyList()).second)
        assertEquals(.4, VisualScore.trimmedMean(listOf(.0, .4, .4, .4)), 1e-10)
    }
}
