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
        assertEquals(1, commons.files.size)
        val heavy = ArchiveClips.commons(json("""
            {"query":{"pages":{"2":{"ns":6,"pageid":2,"videoinfo":[{"mime":"video/webm","width":3840,
            "height":2160,"size":199172017,"duration":30,"url":"https://example.org/a.webm","derivatives":[
            {"src":"https://example.org/t/a.webm.mpd","transcodekey":"3x1080p.vp9.mpd","width":1920,
            "height":1080,"bandwidth":-1},
            {"src":"https://example.org/t/a.webm.480p.vp9.webm","transcodekey":"480p.vp9.webm","width":854,
            "height":480,"bandwidth":914840},
            {"src":"https://example.org/t/a.webm.360p.mpeg4.mov","transcodekey":"360p.mpeg4.mov","width":640,
            "height":360,"bandwidth":1004384},
            {"src":"https://example.org/t/a.webm.1080p.vp9.webm","transcodekey":"1080p.vp9.webm","width":1920,
            "height":1080,"bandwidth":3520736}]}]},
            "3":{"ns":6,"pageid":3,"videoinfo":[{"mime":"video/webm","width":1280,"height":720,"size":5000000,
            "duration":12,"url":"https://example.org/b.webm","derivatives":[
            {"src":"https://example.org/t/b.webm.480p.vp9.webm","transcodekey":"480p.vp9.webm","width":854,
            "height":480,"bandwidth":914840}]}]}}}}
        """))
        val chosen = StockClips.choose(heavy.single { it.credit.id == "2" }.files, "landscape")!!
        assertTrue(chosen.url.endsWith(".1080p.vp9.webm"))
        assertEquals(13_202_760L, chosen.bytes)
        assertEquals(3, heavy.single { it.credit.id == "2" }.files.size)
        assertEquals(1, heavy.single { it.credit.id == "3" }.files.size)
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

    @Test fun internetArchiveOffersOnlyFilesThatCanArrive() {
        val both = json("""{"metadata":{"identifier":"film"},"files":[
            {"name":"film.mp4","format":"h.264","size":"63900000","source":"derivative"},
            {"name":"film_512kb.mp4","format":"512Kb MPEG4","size":"9000000","source":"derivative"}]}""")
        assertEquals("https://archive.org/download/film/film_512kb.mp4", ArchiveClips.archiveFile(both, "film")?.url)
        val heavy = json("""{"metadata":{"identifier":"film"},"files":[
            {"name":"film.mp4","format":"h.264","size":"63900000","source":"derivative"}]}""")
        assertNull(ArchiveClips.archiveFile(heavy, "film"))
        val light = json("""{"metadata":{"identifier":"clip"},"files":[
            {"name":"clip.mp4","format":"h.264","size":"7000000","source":"derivative"},
            {"name":"clip_512kb.mp4","format":"512Kb MPEG4","size":"3000000","source":"derivative"}]}""")
        assertEquals("https://archive.org/download/clip/clip.mp4", ArchiveClips.archiveFile(light, "clip")?.url)
    }

    @Test fun slowDownloadsAreGivenUp() {
        // 64 MB at half a megabyte per second does not fit in 40 s.
        assertTrue(DownloadPace.hopeless(64_000_000, 2_000_000, 4_000, 40_000))
        // 8 MB at one megabyte per second does.
        assertFalse(DownloadPace.hopeless(8_000_000, 4_000_000, 4_000, 40_000))
        // Speed is not judged before the probe time.
        assertFalse(DownloadPace.hopeless(64_000_000, 100_000, 3_999, 40_000))
        // With the size unknown only the budget counts.
        assertFalse(DownloadPace.hopeless(0, 1, 30_000, 40_000))
        assertTrue(DownloadPace.hopeless(0, 1, 40_000, 40_000))
        assertTrue(DownloadPace.hopeless(8_000_000, 7_999_999, 40_000, 40_000))
    }
}
