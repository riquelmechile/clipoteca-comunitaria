package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class ClipTokenizerTest {
    private val tokenizer = ClipTokenizer("""
        {"model":{"vocab":{"<|startoftext|>":49406,"<|endoftext|>":49407,
        "a</w>":1,"1</w>":2,"2</w>":3,"'":4,"s</w>":5,"Ã":6,"©</w>":7,
        "a":8,"b":9,"c</w>":10,"bc</w>":11,"ab":12,"abc</w>":13},
        "merges":["b c</w>","a b","a bc</w>"]}}
    """.trimIndent())

    @Test fun piecesAndNormalization() {
        assertContentEquals(longArrayOf(49406, 1, 2, 3, 4, 5, 6, 7, 49407),
            tokenizer.encode(" A \t12'S E\u0301 "))
    }

    @Test fun priorityAndUnknown() {
        assertContentEquals(longArrayOf(49406, 13, 49407), tokenizer.encode("abc"))
        assertContentEquals(longArrayOf(49406, 49407, 49407), tokenizer.encode("z"))
    }

    @Test fun truncatesLikeStudio() {
        val ids = tokenizer.encode("a ".repeat(100))
        assertEquals(77, ids.size)
        assertEquals(49406L, ids.first())
        assertEquals(1L, ids.last())
    }
}
