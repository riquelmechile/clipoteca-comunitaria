package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class FinalQualityTest {
    private val scene = Scene(id = "s", type = "intro", title = "Título", say = "Texto")
    private val cut = Cut(scene, 0.0, 3.0, .3, listOf(Word("Texto", .3, 1.0)))
    private val credit = ClipCredit("test", "one")
    private val result = SceneResult("s", "Título", 0, 3000, true,
        listOf(SceneClip(credit, 0, 3000)), inspections = listOf(ClipInspection(5, 12L, key = credit.key)))
    private val probe = VideoProbe(1, 1, 3.0, 1080, 1920)

    private fun gates(
        p: VideoProbe = probe, c: List<Cut> = listOf(cut), s: List<SceneResult> = listOf(result),
        lufs: Double? = -14.0, peak: Double? = -1.5, silence: Boolean = false,
    ) = FinalQuality.evaluate(p, c, s, lufs, peak, silence)

    @Test fun valid() {
        assertEquals(9, gates().size)
        assertTrue(gates().all { it.passed })
        assertTrue(gates(lufs = null, peak = null, silence = true).all { it.passed })
    }

    @Test fun failures() {
        assertFalse(gates(p = probe.copy(audioTracks = 0))[0].passed)
        assertFalse(gates(p = probe.copy(duration = 3.5))[1].passed)
        assertFalse(gates(p = probe.copy(width = 640))[2].passed)
        assertFalse(gates(lufs = -16.0)[3].passed)
        assertFalse(gates(peak = -.5)[3].passed)
        assertFalse(gates(lufs = null, peak = null)[4].passed)
        assertFalse(gates(s = emptyList())[5].passed)
        val unreviewed = gates(s = listOf(result.copy(inspections = listOf(ClipInspection()))))[6]
        assertTrue(unreviewed.passed)
        assertTrue("1 con algún clip sin revisar" in unreviewed.detail)
        assertFalse(gates(s = listOf(result.copy(inspections = listOf(
            result.inspections.first().copy(repeated = true)))))[6].passed)
        assertFalse(gates(s = listOf(result.copy(inspections = listOf(
            result.inspections.first().copy(frozen = true)))))[7].passed)
        assertFalse(gates(c = listOf(cut.copy(words = listOf(Word("Texto", .3, 4.0)))))[8].passed)
    }
}
