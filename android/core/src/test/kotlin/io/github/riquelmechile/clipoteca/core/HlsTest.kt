package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class HlsTest {
    @Test fun masterAndMedia() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900,RESOLUTION=1920x1080\na\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=500,RESOLUTION=1280x720\nb"
        assertEquals("b", Hls.choose(Hls.master(master)).uri)
        val media = Hls.media("#EXTM3U\n#EXTINF:4.0,\nx.ts\n#EXTINF:5,\ny.ts")
        assertEquals(9.0, Hls.window(media, 5.0).sumOf { it.seconds })
        assertEquals("https://cdn.rutube.ru/a/x.ts",
            Hls.resolve("https://cdn.rutube.ru/a/list.m3u8", "x.ts", listOf("rutube.ru")))
        assertFails { Hls.resolve("https://rutube.ru/a", "https://rutube.ru.evil.test/a", listOf("rutube.ru")) }
        assertFails { Hls.media(master) }
    }

    @Test fun rejectsUnsupported() {
        for (tag in listOf("#EXT-X-KEY:METHOD=AES-128", "#EXT-X-MAP:URI=x", "#EXT-X-BYTERANGE:5")) {
            assertFails { Hls.media("#EXTM3U\n$tag\n#EXTINF:5,\nx.ts") }
        }
        assertFails { Hls.media("#EXTM3U\n#EXTINF:NaN,\nx.ts") }
    }
}
