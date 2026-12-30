package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StockClipsTest {
    @Test fun parsesPexelsAndPrefersFullHd() {
        val root = Json.parseToJsonElement("""
            {"videos":[{"id":123,"duration":8,"url":"https://www.pexels.com/video/example/",
              "user":{"name":"Autor"},"video_files":[
                {"file_type":"video/mp4","width":3840,"height":2160,"link":"https://example.org/4k.mp4"},
                {"file_type":"video/mp4","width":1920,"height":1080,"link":"https://example.org/hd.mp4"},
                {"file_type":"video/mp4","width":1280,"height":720,"link":"https://example.org/sd.mp4"}
              ]},{}]}
        """.trimIndent())
        val clips = StockClips.pexels(root)
        assertEquals(1, clips.size)
        assertEquals("Autor", clips.single().credit.author)
        assertEquals("https://example.org/hd.mp4", StockClips.choose(clips.single().files, "landscape")?.url)
        assertTrue(StockClips.candidates(clips, 9000, "landscape").isEmpty())
        assertEquals(1, StockClips.candidates(clips, 8000, "portrait").size)
        assertTrue(StockClips.pexels(Json.parseToJsonElement("""{"videos":[]}""")).isEmpty())
    }

    @Test fun parsesPixabayEmptyLargeAndMissingFields() {
        val root = Json.parseToJsonElement("""
            {"hits":[{"id":8,"duration":12,"user":"Persona","pageURL":"https://pixabay.com/videos/example/",
              "videos":{"large":{"url":"","width":0,"height":0,"size":0},
              "medium":{"url":"https://example.org/hd.mp4","width":1920,"height":1080,"size":12345},
              "small":{"url":"https://example.org/sd.mp4","width":1280,"height":720,"size":6789}}},
              {"id":9,"duration":4},{"id":10,"videos":{}}]}
        """.trimIndent())
        val clip = StockClips.pixabay(root).single()
        assertEquals("Pixabay", clip.credit.source)
        assertEquals("Persona", clip.credit.author)
        assertEquals(2, clip.files.size)
        assertEquals("https://example.org/hd.mp4", StockClips.choose(clip.files, "square")?.url)
        assertTrue(StockClips.pixabay(Json.parseToJsonElement("{}")).isEmpty())
        assertNull(StockClips.choose(listOf(StockFile("http://example.org/v.mp4", 1920, 1080)), "landscape"))
    }

    @Test fun orientationAndCredits() {
        assertEquals("portrait", StockClips.orientation(VideoFormat.VERTICAL))
        val credit = ClipCredit("Pexels", "7", "Autor", "https://www.pexels.com/video/example/")
        val text = creditText(listOf(credit, credit))
        assertTrue(text.startsWith("Videos de Pexels"))
        assertEquals(2, text.lines().size)
    }
}

