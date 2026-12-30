package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.json.Json
import kotlin.test.*

class ArchiveClipsTest {
    private fun json(value: String) = Json.parseToJsonElement(value)

    @Test fun directSources() {
        val commons = ArchiveClips.commons(json("""
            {"query":{"pages":{"1":{"ns":6,"pageid":1,"imageinfo":[{"mime":"video/webm",
            "url":"https://example.org/a.webm","extmetadata":{"Artist":{"value":"<b>A</b>"},
            "LicenseShortName":{"value":"CC BY"}}}]}}}}
        """)).single()
        assertEquals("A", commons.credit.author)
        assertEquals("CC BY", commons.credit.license)
        assertNotNull(StockClips.choose(commons.files, "portrait"))
        assertEquals(1, ArchiveClips.coverr(json("""
            {"hits":[{"id":"1","urls":{"mp4_download":"https://example.org/a.mp4"}},
            {"id":"2","urls":{"mp4_download":"https://example.org/a.mov"}},{}]}
        """)).size)
        assertEquals(1, ArchiveClips.congress(json("""
            {"results":[{"id":"https://example.org/1/","resources":[{"video":"https://example.org/a.mp4"}]},
            {"id":"2","download_restricted":true,"resources":[{"video":"https://example.org/b.mp4"}]},{}]}
        """)).size)
        assertEquals(1, ArchiveClips.europeana(json("""
            {"items":[{"id":"/1","type":"VIDEO","edmIsShownBy":["https://example.org/a.m4v"]},
            {"id":"/2","type":"VIDEO","edmIsShownBy":["https://example.org/a.ogv"]},{}]}
        """)).size)
        assertEquals(1, ArchiveClips.nara(json("""
            {"body":{"hits":{"hits":[{"_source":{"record":{"naId":1,
            "resource":{"downloadUrl":"https://example.org/a.mp4"}}}},{}]}}}
        """)).size)
        for (parser in listOf(ArchiveClips::commons, ArchiveClips::coverr, ArchiveClips::congress,
            ArchiveClips::europeana, ArchiveClips::nara)) {
            assertTrue(parser(json("{}")).isEmpty())
            assertTrue(parser(json("[]")).isEmpty())
        }
    }

    @Test fun deferredSources() {
        assertEquals("id", ArchiveClips.nasa(json("""
            {"collection":{"items":[{"data":[{"nasa_id":"id","media_type":"video"}]},{}]}}
        """)).single().locator)
        assertEquals("https://images-assets.nasa.gov/a~medium.mp4", ArchiveClips.nasaFile(json("""
            {"collection":{"items":[{"href":"https://example.org/a~large.mp4"},
            {"href":"http://images-assets.nasa.gov/a~medium.mp4"},{"href":"https://example.org/a.mov"}]}}
        """))?.url)
        assertEquals(1, ArchiveClips.peer(json("""
            {"data":[{"uuid":"12345678-1234-1234-1234-123456789abc","url":"https://tilvids.com/w/a"},
            {"uuid":"12345678-1234-1234-1234-123456789abc","url":"https://example.org/w/a"},{}]}
        """)).size)
        assertEquals("https://example.org/a.mp4", ArchiveClips.peerFile(json("""
            {"files":[{"fileUrl":"https://example.org/a.mp4","size":123,"resolution":{"id":720}},
            {"fileUrl":"https://example.org/b.webm","size":123,"hasVideo":false}]}
        """))?.url)
        val id = "1234567890123456789012345678901234567890"
        assertEquals(listOf(id), ArchiveClips.odyseeIds(json("""[{"claimId":"$id"},{}]""")))
        assertEquals("CC", ArchiveClips.odysee(json("""
            {"items":[{"claim_id":"$id","permanent_url":"lbry://test","value":{"license":"CC"}},{}]}
        """)).single().credit.license)
        assertNull(ArchiveClips.odyseeFile(json("""{"streaming_url":"https://example.org/a.mp4"}"""), 0))
        assertNotNull(ArchiveClips.odyseeFile(json("""{"streaming_url":"https://player.odycdn.com/a.mp4"}"""), 0))
        assertEquals(1, ArchiveClips.archive(json("""
            {"response":{"docs":[{"identifier":"x","mediatype":"movies"},{}]}}
        """)).size)
        assertEquals("https://archive.org/download/x/derived.mp4", ArchiveClips.archiveFile(json("""
            {"metadata":{"identifier":"x"},"files":[{"name":"original.mp4","size":"1000"},
            {"name":"derived.mp4","size":"500","original":"original.mp4","format":"h.264"},
            {"name":"invalid.ogv","size":"3","original":"original.mp4"}]}
        """), "x")?.url)
        for (parser in listOf(ArchiveClips::nasa, ArchiveClips::peer, ArchiveClips::odysee, ArchiveClips::archive)) {
            assertTrue(parser(json("{}")).isEmpty())
        }
        assertNull(ArchiveClips.nasaFile(json("{}")))
        assertNull(ArchiveClips.peerFile(json("{}")))
        assertNull(ArchiveClips.archiveFile(json("{}"), "x"))
    }
}
