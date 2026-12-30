package io.github.riquelmechile.clipoteca.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFails

class UpdateFeedTest {
    private val base = "https://github.com/riquelmechile/clipoteca-comunitaria/releases/download/android/"
    private val hash = "a".repeat(64)

    private fun feed(
        code: String = "12",
        url: String = base + "Clipoteca-0.1.12.apk",
        size: String = "32207831",
        digest: String = hash
    ) = """{"versionCode":$code,"versionName":"0.1.12","notes":"Cambios","apkUrl":"$url",
        |"size":$size,"sha256":"$digest"}""".trimMargin()

    @Test
    fun valid() {
        val parsed = UpdateFeed.parse(feed(), base)
        assertEquals(12, parsed.versionCode)
        assertEquals("0.1.12", parsed.versionName)
        assertEquals("Cambios", parsed.notes)
        assertEquals(32207831L, parsed.size)
        assertEquals(hash, parsed.sha256)
        assertTrue(parsed.isNewerThan(11))
        assertFalse(parsed.isNewerThan(12))
        assertFalse(parsed.isNewerThan(13))
        assertEquals("", UpdateFeed.parse(feed().replace("\"notes\":\"Cambios\",", ""), base).notes)
    }

    @Test
    fun invalid() {
        listOf(
            feed(code = "0"),
            feed(code = "-1"),
            feed(code = "1.5"),
            feed(code = "\"12\""),
            feed(url = "https://example.org/app.apk"),
            feed(url = base + "../app.apk"),
            feed(url = base + "%2e%2e/app.apk"),
            feed(url = base + "app.apk?other=.apk"),
            feed(url = base + "app.apk#other.apk"),
            feed(size = "0"),
            feed(size = "209715201"),
            feed(digest = "abc"),
            feed(digest = "A".repeat(64)),
            feed().replace("0.1.12", "x".repeat(41)),
            feed().replace("Cambios", "x".repeat(2001)),
            "{",
            feed() + " ".repeat(UpdateFeed.MAX_FEED_BYTES),
            feed() + "é".repeat(UpdateFeed.MAX_FEED_BYTES / 2)
        ).forEach { text ->
            assertFails { UpdateFeed.parse(text, base) }
        }
    }
}
