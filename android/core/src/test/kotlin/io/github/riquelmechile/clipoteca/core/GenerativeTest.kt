package io.github.riquelmechile.clipoteca.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GenerativeTest {
    private val scene = """{"title":"Puerto antiguo","say":"El puerto reúne barcos y personas que recorren sus calles junto al mar cada día","es":["puerto"],"en":["harbor"]}"""

    @Test fun parsesCleanAndWrapped() {
        assertEquals(1, GenerativeScript.parse("[" + scene + "]").size)
        assertEquals(1, GenerativeScript.parse("Respuesta: [" + scene + "] fin").size)
        val fence = 96.toChar().toString().repeat(3)
        assertEquals(1, GenerativeScript.parse(fence + "json\n[" + scene + "]\n" + fence).size)
        assertEquals(1, GenerativeScript.parse("[" + scene + ",{}]").size)
        assertTrue(GenerativeScript.parse("[]").isEmpty())
        assertTrue(GenerativeScript.parse("basura").isEmpty())
    }

    @Test fun wordsUseRealCharacterTimes() {
        val words = CharacterAlignment.words(
            listOf("H", "i", " ", "t", "ú"),
            listOf(0.0, 0.1, 0.2, 0.7, 0.8),
            listOf(0.1, 0.2, 0.3, 0.8, 1.0),
        )
        assertEquals(listOf(Word("Hi", 0.0, 0.2), Word("tú", 0.7, 1.0)), words)
        assertEquals(43, GenerativeScript.count(300))
    }
}

