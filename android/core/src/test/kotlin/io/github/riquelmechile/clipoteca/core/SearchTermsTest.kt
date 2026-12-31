package io.github.riquelmechile.clipoteca.core

import kotlin.test.*
import kotlinx.serialization.json.Json

class SearchTermsTest {
    @Test fun dictionaryAndLanguages() {
        val rain = SearchTerms.expand(mapOf("es" to listOf("lluvia")))
        assertEquals("rain", rain["en"]?.first())
        assertEquals("下雨", rain["zh"]?.first())
        assertEquals("дождь", rain["ru"]?.first())
        assertTrue(SearchTerms.expand(mapOf("es" to listOf("xyzzy")))["en"].orEmpty().isEmpty())
        assertEquals("zh", SearchTerms.detectLanguage("港口"))
        assertEquals("ru", SearchTerms.detectLanguage("порт"))
        assertEquals("en", SearchTerms.detectLanguage("rain"))
    }

    @Test fun textGate() {
        assertTrue(SearchTerms.matches(mapOf("es" to listOf("árbol")), "ÁRBOLES verdes"))
        assertTrue(SearchTerms.matches(mapOf("en" to listOf("ships")), "ship at sea"))
        assertFalse(SearchTerms.matches(mapOf("en" to listOf("at")), "at home"))
        assertTrue(SearchTerms.matches(mapOf("zh" to listOf("港口")), "上海港口视频"))
        assertTrue(SearchTerms.matches(mapOf("ru" to listOf("порт")), "Большой ПОРТ"))
        assertFalse(SearchTerms.matches(mapOf("en" to listOf("geopolitics")), "small plane flying"))
    }

    @Test fun rounds() {
        val plan = SearchTerms.plan(listOf("Pixabay", "Bilibili", "RuTube"),
            mapOf("en" to listOf("port"), "zh" to listOf("港口"), "ru" to listOf("порт")))
        assertEquals(listOf("en", "zh", "ru"), plan.take(3).map { it.language })
        assertEquals(3, plan.take(3).map { it.source }.distinct().size)
        assertEquals(9, plan.size)
        assertTrue(plan.none { it.language == "es" })
    }

    @Test fun legacyResult() {
        val old = """{"id":"a","title":"A","startMs":0,"durationMs":100,"replaceable":true,"clips":[]}"""
        val result = Json.decodeFromString<SceneResult>(old)
        assertFalse(result.approximate)
        assertEquals("", result.foundBy)
    }

    @Test fun cloudOptionalLanguages() {
        val base = """{"title":"Puerto antiguo","say":"El puerto reúne barcos y personas que recorren sus calles junto al mar cada día","es":["puerto"],"en":["harbor"]"""
        val old = GenerativeScript.parseWithTerms("[" + base + "}]").single().second
        assertEquals(listOf("港口"), old["zh"])
        val fresh = GenerativeScript.parseWithTerms("[" + base + ""","zh":["海洋"],"ru":["океан"]}]""")
            .single().second
        assertEquals(listOf("海洋"), fresh["zh"])
        assertEquals(listOf("океан"), fresh["ru"])
    }

    @Test fun scenesDoNotAllLeadWithTheSameTerm() {
        val spread = SearchTerms.spread(listOf(
            mapOf("es" to listOf("mapas", "naciones"), "en" to listOf("maps", "nations")),
            mapOf("es" to listOf("mapas", "petróleo"), "en" to listOf("maps", "oil")),
            mapOf("es" to listOf("mapas antiguos", "población"), "en" to listOf("old maps", "population")),
            mapOf("es" to listOf("mapas", "banderas"), "en" to listOf("Map", "flags")),
            mapOf("es" to listOf("líderes", "mapas"), "en" to listOf("leaders", "maps", "conflict")),
            mapOf("es" to listOf("mapas"), "en" to listOf("maps")),
            mapOf("en" to emptyList()),
        ))
        assertEquals(listOf("maps", "nations"), spread[0]["en"])
        assertEquals(listOf("oil", "maps"), spread[1]["en"])
        assertEquals(listOf("petróleo", "mapas"), spread[1]["es"])
        assertEquals(listOf("old maps", "population"), spread[2]["en"])
        assertEquals(listOf("flags", "Map"), spread[3]["en"])
        assertEquals(listOf("banderas", "mapas"), spread[3]["es"])
        assertEquals(listOf("leaders", "conflict", "maps"), spread[4]["en"])
        assertEquals(listOf("maps"), spread[5]["en"])
        assertEquals(emptyList(), spread[6]["en"])
    }
}
