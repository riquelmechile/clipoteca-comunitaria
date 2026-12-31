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

    @Test fun fileThatStatesNoLengthIsNotAskedForItsLastFrames() {
        assertEquals(18_318L, RenderReuse.usableMs(18_318, statesLength = true))
        assertEquals(4_900L, RenderReuse.usableMs(5_000, statesLength = false))
        assertEquals(150L, RenderReuse.usableMs(150, statesLength = false))
        // A clip shorter than its scene is used up to 100 ms before its end; a longer one is not touched.
        assertEquals(4_900L, RenderReuse.segmentMs(RenderReuse.usableMs(5_000, false), 7_000))
        assertEquals(7_000L, RenderReuse.segmentMs(RenderReuse.usableMs(18_318, false), 7_000))
    }

    @Test fun lengthIsReadFromTheFailureOfAFileThatEndsEarly() {
        // The three failures of a real render, as Media3 words them (microseconds).
        val first = "Unexpected duration change: old=5000000, new=4976666"
        assertEquals(4_976L, RenderReuse.lengthAfterDurationChange(first, 5_000))
        assertEquals(6_343L, RenderReuse.lengthAfterDurationChange("Unexpected duration change: old=6367000, new=6343333", 6_367))
        assertEquals(7_317L, RenderReuse.lengthAfterDurationChange("Unexpected duration change: old=7341000, new=7317300", 7_341))
        assertNull(RenderReuse.lengthAfterDurationChange("Asset loader error", 5_000))
        assertNull(RenderReuse.lengthAfterDurationChange(null, 5_000))
        // Nothing shorter to ask for, or too little left.
        assertNull(RenderReuse.lengthAfterDurationChange(first, 4_976))
        assertNull(RenderReuse.lengthAfterDurationChange("Unexpected duration change: old=5000000, new=90000", 5_000))
    }
}
