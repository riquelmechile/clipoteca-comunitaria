package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class MusicPlanTest {
    @Test fun sceneHarmonyAndVoice() {
        val plan = MusicComposer.compose("lofi", 120, 14, listOf(
            ScoreScene(5, "intro", listOf(VoiceWindow(0.3, 1.5))),
            ScoreScene(7, "outro", listOf(VoiceWindow(2.8, 4.0))),
        ))
        assertEquals(5, plan.bars.first { it.scene == 0 && it.beats == 1 }.degree)
        assertEquals(120000, plan.bars.first { it.scene == 1 }.start)
        assertEquals(1, plan.bars.last().degree)
        assertTrue(plan.events.any { it.layer == Layer.FILL })
        assertTrue(plan.events.filter { it.layer == Layer.MELODY || it.layer == Layer.FILL }
            .none { it.start < 72000 && it.start + it.duration > 14400 })
    }

    @Test fun voiceGainLimits() {
        val gain = VoiceGain()
        repeat(200) { gain.add(0.05f) }
        assertEquals(2.0, gain.gain(), 0.0001)
        gain.add(1f)
        assertTrue(gain.gain() <= 0.95)
        assertEquals(1.0, VoiceGain().gain())
    }
}

