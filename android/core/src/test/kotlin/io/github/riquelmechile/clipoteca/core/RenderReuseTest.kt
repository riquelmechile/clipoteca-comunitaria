package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class RenderReuseTest {
    @Test fun excludesBySourceAndId() {
        val a = ClipCredit("NASA", "7")
        val b = ClipCredit("Coverr", "7")
        val discarded = RenderReuse.discard(setOf("old"), listOf(SceneClip(a, 0, 200)))
        assertEquals(setOf("old", "NASA:7"), discarded)
        assertFalse(RenderReuse.allowed(a, discarded))
        assertTrue(RenderReuse.allowed(b, discarded))
    }

    @Test fun fingerprintAndDuration() {
        assertEquals(RenderReuse.fingerprint("a", "b"), RenderReuse.fingerprint("a", "b"))
        assertNotEquals(RenderReuse.fingerprint("ab", "c"), RenderReuse.fingerprint("a", "bc"))
        assertEquals(900L, RenderReuse.segmentMs(950, 1000))
        assertEquals(50L, RenderReuse.segmentMs(80, 50))
        assertEquals(20_000L, RenderReuse.archiveStart(100_000, 10_000))
        assertEquals(0L, RenderReuse.archiveStart(100_000, 40_000))
    }

    @Test fun fileWithoutSeekIndexStartsNearItsBeginning() {
        assertEquals(0L, RenderReuse.unseekableStart(0))
        assertEquals(12_000L, RenderReuse.unseekableStart(12_000))
        assertEquals(RenderReuse.UNSEEKABLE_PREROLL_MS, RenderReuse.unseekableStart(163_000))
        assertEquals(0L, RenderReuse.unseekableStart(-5))
    }
}
