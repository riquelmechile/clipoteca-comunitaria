package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class ClipQualityTest {
    private fun frame(f: (Int, Int) -> Int) = GrayFrame(32, 32, IntArray(1024) { f(it % 32, it / 32) })
    private val normal = frame { x, y -> 80 + (x * 7 + y * 11) % 120 }
    private val other = frame { x, y -> 80 + (x * 19 + y * 5) % 120 }
    private val dark = frame { _, _ -> 0 }

    @Test fun blackThreshold() {
        assertTrue(ClipQuality.black(dark))
        assertFalse(ClipQuality.black(frame { x, y -> if (y * 32 + x < 31) 255 else 0 }))
        assertFalse(ClipQuality.black(normal))
    }

    @Test fun difference() {
        assertEquals(0.0, ClipQuality.difference(normal, normal))
        val noise = frame { x, y -> normal.pixels[y * 32 + x] + if (x % 2 == 0) 1 else 0 }
        assertTrue(ClipQuality.difference(normal, noise) < .003)
        assertTrue(ClipQuality.difference(normal, other) > .003)
    }

    @Test fun hash() {
        val brighter = frame { x, y -> normal.pixels[y * 32 + x] + 5 }
        val hash = ClipQuality.phash(normal)
        assertTrue(ClipQuality.hamming(hash, ClipQuality.phash(brighter)) <= 6)
        assertTrue(ClipQuality.hamming(hash, ClipQuality.phash(other)) > 6)
        assertEquals(64, ClipQuality.hamming(0L, -1L))
        assertEquals(2, ClipQuality.hamming(3L, 0L))
    }

    @Test fun series() {
        fun samples(vararg frames: GrayFrame) = frames.mapIndexed { i, f -> FrameSample(i * .5, f) }
        assertTrue(ClipQuality.series(samples(normal, dark, dark, other)).black)
        assertTrue(ClipQuality.series(samples(normal, normal, normal, normal, normal)).frozen)
        val moving = ClipQuality.series(samples(normal, other, normal, other, normal))
        assertFalse(moving.bad)
        assertFalse(ClipQuality.series(samples(dark)).bad)
        assertTrue(ClipQuality.series(samples(dark), photo = true).black)
        assertFalse(ClipQuality.series(emptyList()).reviewed)
    }

    @Test fun keyFramesOnly() {
        fun samples(vararg frames: GrayFrame) = frames.mapIndexed { i, f -> FrameSample(i * .5, f) }
        val repeated = ClipQuality.series(samples(normal, normal, normal, normal, normal), exact = false)
        assertFalse(repeated.frozen)
        assertTrue(repeated.reviewed)
        assertFalse(ClipQuality.series(samples(normal, dark, dark, other), exact = false).black)
        assertTrue(ClipQuality.series(samples(dark, dark, dark), exact = false).black)
    }

    @Test fun fingerprintFrame() {
        fun samples(vararg frames: GrayFrame) = frames.mapIndexed { i, f -> FrameSample(i * .5, f) }
        assertEquals(ClipQuality.phash(other), ClipQuality.series(samples(normal, normal, normal), center = other).hash)
        assertEquals(ClipQuality.phash(other), ClipQuality.series(samples(normal, other, normal)).hash)
    }
}
