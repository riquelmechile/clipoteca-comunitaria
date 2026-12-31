package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class MusicPlanTest {
    @Test fun steadyBedIgnoresCuts() {
        val plan = MusicComposer.compose("lofi", 120, 14, listOf(
            ScoreScene(5, "intro", listOf(VoiceWindow(0.3, 1.5))),
            ScoreScene(7, "outro", listOf(VoiceWindow(2.8, 4.0))),
        ))
        // Twelve beats: two full bars, then the last chord with its 1.6 s (four beats at 120).
        assertEquals(listOf(4, 4, 4), plan.bars.map { it.beats })
        assertEquals(listOf(0, 96000, 192000), plan.bars.map { it.start })
        assertEquals(5, plan.bars[1].degree)
        assertEquals(1, plan.bars.last().degree)
        assertTrue(plan.events.none { it.layer == Layer.ACCENT || it.layer == Layer.FILL || it.layer == Layer.RISE })
        assertTrue(plan.events.filter { it.layer == Layer.MELODY }
            .none { it.start < 72000 && it.start + it.duration > 14400 })
        // Moving the cut changes nothing as long as the voice is the same.
        val moved = MusicComposer.compose("lofi", 120, 14, listOf(
            ScoreScene(8, "intro", listOf(VoiceWindow(0.3, 1.5))),
            ScoreScene(4, "outro", listOf(VoiceWindow(2.8, 4.0))),
        ))
        assertEquals(plan.events, moved.events)
    }

    @Test fun motifOnlyWhereNobodySpeaks() {
        val plan = MusicComposer.compose("lofi", 120, 14, listOf(
            ScoreScene(8, "intro", listOf(VoiceWindow(0.3, 1.5))),
            ScoreScene(12, "outro"),
        ))
        val melody = plan.events.filter { it.layer == Layer.MELODY }
        assertTrue(melody.isNotEmpty())
        assertTrue(melody.all { it.start >= 96000 })
    }

    @Test fun voiceGainLimits() {
        val gain = VoiceGain()
        repeat(200) { gain.add(0.05f) }
        assertEquals(3.2, gain.gain(), 0.0001)
        gain.add(1f)
        assertTrue(gain.gain() <= 0.95)
        assertEquals(1.0, VoiceGain().gain())
    }
}

