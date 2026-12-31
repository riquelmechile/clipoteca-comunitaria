package io.github.riquelmechile.clipoteca.core

import kotlin.math.*
import kotlin.test.*

class MusicSynthTest {
    private fun samples(genre: String, seed: Int, block: Int): FloatArray {
        val plan = MusicComposer.compose(genre, 120, seed, listOf(
            ScoreScene(20, "intro"), ScoreScene(20, "outro"),
        ))
        val source = MusicSynth(plan)
        val result = FloatArray(source.sampleCount)
        val buffer = FloatArray(block)
        var start = 0
        while (start < result.size) {
            val count = min(block, result.size - start)
            source.fill(start, buffer, count)
            buffer.copyInto(result, start, 0, count)
            start += count
        }
        return result
    }

    @Test fun deterministicBlocksAndEnding() {
        val first = samples("lofi", 1, 997)
        assertEquals(960000, first.size)
        assertContentEquals(first, samples("lofi", 1, 4096))
        assertFalse(first.contentEquals(samples("lofi", 2, 4096)))
        assertTrue(first.takeLast(960).all { abs(it) < 0.001 })
        assertTrue(first.sliceArray(first.size - 72000 until first.size - 24000).any { abs(it) > 0.001 })
    }

    @Test fun longPlanIsBounded() {
        val plan = MusicComposer.compose("epic", 120, 19, List(150) { ScoreScene(24, "fact") })
        assertEquals(86_400_000, plan.sampleCount)
        assertTrue(plan.events.size < 300_000)
    }

    @Test fun finiteAndBounded() {
        for (genre in listOf("lofi", "ambient", "epic", "upbeat")) {
            val samples = samples(genre, 17, 4096)
            assertTrue(samples.all { it.isFinite() && abs(it) < 0.95 })
            val rms = sqrt(samples.sumOf { it.toDouble() * it } / samples.size)
            assertTrue(20 * log10(rms) in -24.0..-14.0, "$genre: $rms")
        }
    }
}

