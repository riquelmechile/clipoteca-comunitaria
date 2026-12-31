package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class SceneCompositionTest {
    @Test fun curvesAndTiming() {
        for (curve in listOf<(Double) -> Double>(
            { SceneComposition.backOut(it, 2.2) }, SceneComposition::power2Out,
            SceneComposition::power3Out, SceneComposition::power2In,
        )) {
            assertEquals(0.0, curve(0.0), 1e-9)
            assertEquals(1.0, curve(1.0), 1e-9)
        }
        assertTrue(SceneComposition.backOut(.5, 2.2) > 1)
        for (beat in listOf(.5, 1.0)) {
            assertEquals(.05 + beat, SceneComposition.wordStart(2, beat), 1e-9)
            assertEquals(0.0, SceneComposition.wordProgress(0.0, 2, beat), 1e-9)
            assertEquals(1.0, SceneComposition.wordProgress(.41 + beat, 2, beat), 1e-9)
        }
        assertEquals(1.0, SceneComposition.subStart(.5, 10.0), 1e-9)
        assertEquals(.3, SceneComposition.subStart(.5, 1.0), 1e-9)
        assertEquals(1.0, SceneComposition.exitProgress(1.99, 2.0, false), 1e-9)
        assertEquals(0.0, SceneComposition.exitProgress(1.99, 2.0, true), 1e-9)
        assertEquals(1.06, SceneComposition.clipScale(0.0), 1e-9)
        assertEquals(1.0, SceneComposition.clipScale(.45), 1e-9)
    }

    @Test fun layoutAndTextBudgets() {
        val scene = Scene("s", "intro", "Extraordinarias montañas y paisajes del sur de Chile", "voz",
            sub = "Una historia de tradiciones, cultura, naturaleza y paisajes maravillosos")
        val words = listOf("ascensores", "y", "miradores", "desafortunadamente", "internacionalización")
            .mapIndexed { i, word -> Word(word, i.toDouble(), i + .8) }
        for (aspect in listOf("9:16", "16:9", "1:1")) {
            val l = SceneComposition.layout(aspect)
            val sizes = SceneComposition.titleSizes(scene, l)
            val used = SceneComposition.wrappedLines(scene.title, sizes.title, l.blockWidth) * sizes.title * 1.1 +
                SceneComposition.wrappedLines(scene.sub, sizes.sub, l.blockWidth) * sizes.sub * 1.2 + sizes.sub * .6
            assertTrue(used <= l.titleZoneHeight)
            val half = l.scaled(l.width.toInt() / 2, l.height.toInt() / 2)
            assertEquals(l.capTop / 2, half.capTop)
            assertEquals(l.titleZoneHeight / 2, half.titleZoneHeight)
            assertEquals(sizes.title / 2, SceneComposition.titleSizes(scene, half).title)
            val chunks = SceneComposition.captionChunks(words, 6.0, l)
            assertEquals(words, chunks.flatMap { it.words })
            for (chunk in chunks) {
                assertTrue(SceneComposition.captionUnits(chunk.words.map { it.text }) * chunk.font <= l.capWidth - 6)
            }
            if (aspect == "9:16") assertNotEquals(words.take(3), chunks.first().words)
        }
    }
}
