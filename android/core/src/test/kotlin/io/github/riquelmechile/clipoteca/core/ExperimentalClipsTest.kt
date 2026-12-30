package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.json.Json
import kotlin.test.*

class ExperimentalClipsTest {
    @Test fun wbi() {
        val mixin = ExperimentalClips.mixin("7cd084941338484aae1ad9425b84077c", "4932caff0ff746eab6f01bf08b70ac45")
        assertEquals("ea1db124af3c7062474693fa704f4ff8", mixin)
        val result = ExperimentalClips.sign(
            mapOf("keyword" to "hello world!()*", "search_type" to "video", "page" to "1"), mixin, 1729000000,
        )
        assertEquals("keyword=hello%20world&page=1&search_type=video&wts=1729000000" +
            "&w_rid=eafefcf8d49f8ec4446788b9df30b5ef", result)
    }

    @Test fun searches() {
        val samples = mapOf(
            "RuTube" to """{"id":"0123456789abcdef0123456789abcdef","title":"Mar"}""",
            "OK.ru" to """{"videoId":"12345","title":"Mar"}""",
            "VK Video" to """{"owner_id":-1,"id":2,"title":"Mar"}""",
            "Dzen" to """{"publicationId":"abcdef","title":"Mar"}""",
            "Bilibili" to """{"bvid":"BV1xx411c7mD","title":"Mar"}""",
        )
        samples.forEach { (source, raw) ->
            assertEquals(source, ExperimentalClips.search(source, Json.parseToJsonElement(raw)).single().credit.source)
        }
        val result = ExperimentalClips.rutubeFile(Json.parseToJsonElement(
            """{"video_balancer":{"mp4":"https://rutube.ru/a.mp4","hls":"https://rtbcdn.ru/a.m3u8"}}"""
        ), "https://rutube.ru/")
        assertTrue(requireNotNull(result).hls)
    }
}
