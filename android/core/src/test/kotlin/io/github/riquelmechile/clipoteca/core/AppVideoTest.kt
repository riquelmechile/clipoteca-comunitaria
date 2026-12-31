package io.github.riquelmechile.clipoteca.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.*
import kotlin.test.*

class AppVideoTest {
    private fun script(n: Int) = Script("Video", "16:9", List(n) { i ->
        Scene("s$i", "fact", "Título", "Narración", query = Query(listOf("mar"), listOf("sea")), prompt = "Mar")
    })

    @Test fun limits() {
        assertFailsWith<IllegalArgumentException> { script(1).validate() }
        script(1).validateApp()
        script(AppVideo.MAX_SCENES).validateApp()
        assertFailsWith<IllegalArgumentException> { script(AppVideo.MAX_SCENES + 1).validateApp() }
        val s = script(20).copy(scenes = AppVideo.position(script(20).scenes))
        assertEquals("intro", s.scenes.first().type)
        assertEquals("outro", s.scenes.last().type)
        assertEquals("intro", AppVideo.position(script(1).scenes).single().type)
        assertTrue(Timeline.buildApp(s, List(20) { 5.0 }).sumOf { it.length } > 60)
        assertFailsWith<IllegalArgumentException> { Timeline.build(s, List(20) { 5.0 }) }
        assertFailsWith<IllegalArgumentException> { Timeline.buildApp(s, List(20) { AppVideo.MAX_SECONDS }) }
    }

    @Test fun storageBudget() {
        val format = VideoFormat.VERTICAL
        val bytes = AppVideo.requiredBytes(600.0, format, false)
        assertEquals(600L * 5_348_000 + 640L * 1024 * 1024, bytes)
        assertEquals(600.0, AppVideo.availableSeconds(bytes, format, false), 0.001)
        assertEquals(0.0, AppVideo.availableSeconds(0, format, false))
        assertEquals(AppVideo.MAX_SECONDS, AppVideo.availableSeconds(Long.MAX_VALUE, format, false))
    }

    @Test fun formats() {
        val dimensions = listOf(1080 to 1920, 1920 to 1080, 1080 to 1080)
        VideoFormat.entries.forEachIndexed { i, format ->
            assertEquals(dimensions[i], format.width to format.height)
            assertEquals(ceil(format.width * 1.42).toInt(), format.photoWidth)
            assertEquals(ceil(format.height * 1.42).toInt(), format.photoHeight)
        }
    }

    @Test fun limiterGlidesAndReachesTarget() {
        val rate = 48000
        val source = File.createTempFile("clicks", ".pcm")
        val dest = File.createTempFile("limited", ".pcm")
        try {
            // A quiet tone with a loud click every quarter second: only a limiter gets it to the target.
            val input = FloatArray(rate * 6) { i ->
                val k = i % (rate / 4)
                val click = if (k < 240) {
                    0.8 * sin(2 * PI * 1500 * k / rate) * (0.5 - 0.5 * cos(2 * PI * k / 239))
                } else 0.0
                (0.12 * sin(2 * PI * 220 * i / rate) + click).toFloat()
            }
            DataOutputStream(source.outputStream().buffered()).use { out -> input.forEach(out::writeFloat) }
            val result = Loudness.normalizeFile(source, dest, rate, -14.0, -1.5)
            assertEquals(-14.0, result.lufs, 0.4)
            assertTrue(20 * log10(result.peak) <= -1.5 + 1e-6)
            assertTrue(result.scale >= 0.98)
            val output = DataInputStream(dest.inputStream().buffered()).use { stream ->
                FloatArray(input.size) { stream.readFloat() }
            }
            // The gain never jumps from one sample to the next: a jump is heard as a click.
            var worst = 0.0
            for (i in 1 until input.size) {
                if (abs(input[i]) > 0.01 && abs(input[i - 1]) > 0.01) {
                    val before = (output[i - 1] / input[i - 1]).toDouble()
                    worst = max(worst, abs(output[i] / input[i] / before - 1))
                }
            }
            assertTrue(worst < 0.02, "gain step $worst")
        } finally {
            source.delete()
            dest.delete()
        }
    }

    @Test fun burstLimiter() {
        val rate = 48000
        val source = File.createTempFile("burst", ".pcm")
        val dest = File.createTempFile("limited", ".pcm")
        try {
            DataOutputStream(source.outputStream().buffered()).use { out ->
                repeat(rate * 3) { i ->
                    val amplitude = if (i % (rate / 2) < rate / 200) 0.95 else 0.08
                    out.writeFloat((amplitude * sin(2 * PI * 997 * i / rate)).toFloat())
                }
            }
            val result = Loudness.normalizeFile(source, dest, rate)
            assertEquals(-14.0, result.lufs, 0.5)
            assertTrue(result.peak <= 10.0.pow(-1.0 / 20) + 1e-7)
            assertEquals(source.length(), dest.length())
        } finally {
            source.delete()
            dest.delete()
        }
    }
}
