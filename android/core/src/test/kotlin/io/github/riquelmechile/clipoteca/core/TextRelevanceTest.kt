package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class TextRelevanceTest {
    @Test fun scoreUsesDistinctFoldedWordsAndAvoidPhrases() {
        val result = TextRelevance.evaluate(
            listOf("ÁRBOL árbol sol", "PORT"), listOf("noche fría", "whistle"),
            "Árbol árbol sol PORT", "", "Noche FRÍA y whistle",
        )
        assertEquals(listOf("arbol", "port"), result.matched)
        assertEquals(-11.0, result.score)
        assertEquals(listOf("noche fría", "whistle"), result.avoided)
        assertEquals(0.0, TextRelevance.evaluate(listOf("sol"), emptyList(), "sol", "", "").score)
    }

    @Test fun sufficientUsesOnlyTitleAndOrigin() {
        assertTrue(TextRelevance.sufficientQueryMatch(listOf("world"), "World"))
        assertTrue(TextRelevance.sufficientQueryMatch(listOf("world nations"), "", "nations"))
        assertFalse(TextRelevance.sufficientQueryMatch(listOf("world nations borders"), "World"))
        assertTrue(TextRelevance.sufficientQueryMatch(listOf("world nations borders"), "World", "Borders"))
        val description = TextRelevance.evaluate(listOf("world nations borders"), emptyList(), "", "", "world nations")
        assertFalse(description.sufficient)
        assertTrue(TextRelevance.sufficientQueryMatch(listOf("港口"), "上海港口视频"))
        assertEquals("world map", TextRelevance.relatedMatch(listOf("world map"), "World map of nations"))
        assertNull(TextRelevance.relatedMatch(listOf("world map"), "World mapping"))
    }

    @Test fun ranksRealCandidatesStablyAndDefersAvoided() {
        val queries = listOf("maps", "nations")
        val titles = listOf("2024 Occitan Whistle map", "World map of nations and borders")
        fun ranked(avoid: List<String>) = titles.sortedWith { left, right ->
            TextRelevance.order.compare(
                TextRelevance.evaluate(queries, avoid, left, "", ""),
                TextRelevance.evaluate(queries, avoid, right, "", ""),
            )
        }
        assertEquals(titles.reversed(), ranked(emptyList()))
        assertEquals(titles.reversed(), ranked(listOf("whistle")))
        assertEquals(titles, ranked(listOf("borders")))
    }

    @Test fun tagOnlySourcesAreJudgedByTheirText() {
        val tags = "sea, ocean, waves"
        assertEquals(tags, TextRelevance.head("", " ", tags))
        assertEquals("Harbour", TextRelevance.head("Harbour", "", tags))
        assertEquals("", TextRelevance.head("", "Category:Coast", tags))
        assertTrue(TextRelevance.evaluate(listOf("ocean"), emptyList(),
            TextRelevance.head("", "", tags), "", tags).sufficient)
        assertFalse(TextRelevance.evaluate(listOf("ocean"), emptyList(), "", "", tags).sufficient)
    }

    @Test fun relatedFiltersDatesDuplicatesAndShortTerms() {
        assertEquals(listOf("World atlas", "borders", "geography"), TextRelevance.filterRelated(
            listOf("maps", "2024 map", "sun", "World atlas", "world atlas", "borders",
                "scientific instrument", "geography"),
            listOf("MAPS"),
        ))
    }
}
