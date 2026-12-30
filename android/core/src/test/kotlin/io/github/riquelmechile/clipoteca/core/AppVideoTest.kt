package io.github.riquelmechile.clipoteca.core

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
