package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class ForcedTimingTest {
    @Test fun silenceAndOrder() {
        val intervals = listOf(
            AlignmentWord("", 0.0, .1), AlignmentWord("hola", .1, .3),
            AlignmentWord("", .3, .4), AlignmentWord("mundo", .4, .8),
            AlignmentWord("", .8, 1.0),
        )
        val sent = listOf("hola", "mundo")
        assertEquals(listOf(Word("hola", .1, .3), Word("mundo", .4, .8)),
            ForcedTiming.align(sent, intervals, 1.0))
        assertNull(ForcedTiming.align(listOf("hola"), intervals, 1.0))
        assertNull(ForcedTiming.align(sent, intervals.reversed(), 1.0))
        assertNull(ForcedTiming.align(sent, intervals, .7))
        assertNull(ForcedTiming.align(sent, intervals, Double.NaN))
    }

    @Test fun zeroDurationAndEmpty() {
        val real = assertNotNull(ForcedTiming.align(listOf("a"), listOf(AlignmentWord("a", .1, .1)), .3))
        assertEquals(.14, real.single().end, 1e-9)
        val tight = assertNotNull(ForcedTiming.align(listOf("a"), listOf(AlignmentWord("a", .1, .1)), .12))
        assertEquals(.12, tight.single().end, 1e-9)
        assertNull(ForcedTiming.align(emptyList(), emptyList(), 1.0))
        assertNull(ForcedTiming.align(listOf("a"), listOf(AlignmentWord("a", -.1, .2)), 1.0))
    }

    @Test fun shortWordsAndFrameRounding() {
        // A 30 ms word right before the next one keeps its own end instead of voiding the line.
        val close = assertNotNull(ForcedTiming.align(listOf("y", "ya"),
            listOf(AlignmentWord("y", .10, .13), AlignmentWord("ya", .13, .40)), .5))
        assertEquals(listOf(Word("y", .10, .13), Word("ya", .13, .40)), close)
        // The last boundary may fall a frame past the audio: it is cut there.
        val late = assertNotNull(ForcedTiming.align(listOf("fin"), listOf(AlignmentWord("fin", .2, .508)), .5))
        assertEquals(.5, late.single().end, 1e-9)
        assertNull(ForcedTiming.align(listOf("fin"), listOf(AlignmentWord("fin", .2, .6)), .5))
        assertNull(ForcedTiming.align(listOf("a", "b"),
            listOf(AlignmentWord("a", .1, .3), AlignmentWord("b", .2, .4)), .5))
    }

    @Test fun normalizeAndKeepOwnership() {
        val spoken = TextNorm.normalize("¡HOLA! \$1.500 / ÁRBOL")
        assertEquals(listOf("hola", "mil", "quinientos", "pesos", "árbol"), ForcedTiming.words(spoken.text))
        val mapped = assertNotNull(ForcedTiming.mapping(spoken))
        assertEquals(listOf(1, 3, 0, 1), mapped.counts)
        assertEquals("hola mil quinientos pesos árbol", mapped.text)
        assertEquals(listOf("4x4", "café"), ForcedTiming.words("4X4 -- CAFÉ,"))
        assertTrue(ForcedTiming.words("...").isEmpty())
        assertEquals(emptyList(), ForcedTiming.mapping(TextNorm.normalize(""))?.counts)
    }
}
