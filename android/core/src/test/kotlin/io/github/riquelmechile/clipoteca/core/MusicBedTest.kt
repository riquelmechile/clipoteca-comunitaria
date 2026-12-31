package io.github.riquelmechile.clipoteca.core

import java.io.DataOutputStream
import java.io.File
import kotlin.math.*
import kotlin.test.*

class MusicBedTest {
    private val rate = MusicBed.RATE

    private fun render(mood: String, seconds: Double, scenes: List<Double>, block: Int = 4096): FloatArray {
        val bed = MusicBed(mood, 120, seconds, scenes)
        val result = FloatArray(bed.sampleCount)
        val buffer = FloatArray(block)
        for (start in result.indices step block) {
            val count = min(block, result.size - start)
            bed.fill(start, buffer, count)
            buffer.copyInto(result, start, 0, count)
        }
        return result
    }

    private fun energy(samples: FloatArray, from: Double, to: Double): Double {
        val first = (from * rate).roundToInt()
        val end = (to * rate).roundToInt()
        return (first until end).sumOf { samples[it].toDouble().pow(2) } / (end - first)
    }

    @Test fun deterministicLengthAndStyles() {
        val seconds = 4.12345
        val scenes = listOf(0.0, 1.0, 3.0)
        val upbeat = render("upbeat", seconds, scenes)
        assertEquals((seconds * rate).roundToInt(), upbeat.size)
        assertTrue(upbeat.all { it.isFinite() && it in -1f..1f })
        assertContentEquals(upbeat, render("upbeat", seconds, scenes, 997))
        val chill = render("chill", seconds, scenes)
        val epic = render("epic", seconds, scenes)
        assertFalse(upbeat.contentEquals(chill))
        assertFalse(upbeat.contentEquals(epic))
        assertFalse(chill.contentEquals(epic))
    }

    @Test fun repeatedPhraseAndContinuousSeam() {
        val bed = render("upbeat", 29.0, listOf(0.0, 0.5, 28.0))
        val period = 8 * rate
        for (i in 0 until rate) assertEquals(bed[period + i], bed[2 * period + i])
        assertTrue(abs(bed[2 * period] - bed[2 * period - 1]) < 0.12)
    }

    @Test fun accentsAreAtActualCuts() {
        val original = render("epic", 13.0, listOf(0.0, 1.0, 5.3, 8.7, 12.0))
        val shifted = render("epic", 13.0, listOf(0.0, 1.0, 6.3, 9.7, 12.0))
        val difference = FloatArray(original.size) { original[it] - shifted[it] }
        for (cut in listOf(5.3, 8.7)) {
            assertTrue(energy(difference, cut - 0.15, cut) > 1e-6)
            assertTrue(energy(difference, cut, cut + 0.15) > 1e-6)
        }
        assertEquals(0.0, energy(difference, 3.0, 4.0))
    }

    @Test fun introHasNoKick() {
        val intro = render("upbeat", 10.0, listOf(0.0, 4.0, 9.0))
        val active = render("upbeat", 10.0, listOf(0.0, 0.5, 9.0))
        assertTrue(energy(active, 1.51, 1.65) > energy(intro, 1.51, 1.65) * 2)
    }

    @Test fun sidechainAttenuatesAndRecovers() {
        val mixer = MusicMixer(0.55)
        repeat(rate) { assertEquals(1.0, mixer.gain(0f)) }
        repeat(rate) { mixer.gain(0.4f) }
        assertTrue(20 * log10(mixer.gain(0.4f)) <= -6.0)
        repeat(rate * 4) { mixer.gain(0f) }
        assertEquals(1.0, mixer.gain(0f), 0.01)
        assertEquals(0.55f, MusicMixer(0.55).mix(0f, 1f), 1e-6f)
    }

    @Test fun completeMixFileNormalizes() {
        val music = render("chill", 3.0, listOf(0.0, 1.0, 2.0))
        val mixer = MusicMixer(0.55)
        val raw = File.createTempFile("music-mix", ".pcm")
        val normalized = File.createTempFile("music-normalized", ".pcm")
        try {
            DataOutputStream(raw.outputStream().buffered()).use { out ->
                music.forEachIndexed { i, sample ->
                    val voice = (0.28 * sin(2 * PI * 440 * i / rate)).toFloat()
                    out.writeFloat(mixer.mix(voice, sample))
                }
            }
            val measured = Loudness.normalizeFile(raw, normalized, rate,
                MusicMixer.TARGET_LUFS, MusicMixer.CEILING_DBTP)
            assertEquals(-14.0, measured.lufs, 1.0)
            assertTrue(20 * log10(measured.peak) <= -1.5 + 1e-8)
            assertEquals(raw.length(), normalized.length())
        } finally {
            raw.delete()
            normalized.delete()
        }
    }
}
