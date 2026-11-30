package com.iwankurnia.video.feature.extras

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The fixtures are real Podnapisi answers to /subtitles/search/advanced (Accept: application/json),
 * recorded in February 2025 by the subliminal project's test cassettes
 * (tests/cassettes/podnapisi/test_query_movie.yaml and test_query_episode.yaml). podnapisi.net did
 * not resolve on 2026-11-30, so no fresh capture was possible.
 */
class PodnapisiTest {
    private fun fixture(name: String): String =
        javaClass.getResource("/podnapisi/$name")!!.readText()

    @Test fun `movie search is read, most downloaded first`() {
        val r = Podnapisi.parse(fixture("search_movie.json"))
        assertEquals(12, r.size)
        assertEquals("Tsko", r.first().id)
        assertEquals(61_761L, r.first().downloads)
        assertTrue(r.zipWithNext().all { (a, b) -> a.downloads >= b.downloads })
        assertEquals("Man.Of.Steel.2013.720p.BRRip.x264.AAC-ViSiON", r.first().name)
        assertEquals("en", r.first().language)
        assertEquals("23.976", r.first().fps)
        assertEquals("Man of Steel", r.first().title)
        assertEquals(2013, r.first().year)
        assertNull(r.first().season)
    }

    @Test fun `flags, parts and release names`() {
        val r = Podnapisi.parse(fixture("search_movie.json")).associateBy { it.id }
        val hi = r.getValue("WMgp")
        assertTrue(hi.hearingImpaired)
        assertEquals(2, hi.parts)
        // A trailing colon in a custom release name is dropped.
        assertEquals("Man.Of.Steel.2013.EXTRAS.BONUS.DISC.720p.BluRay.DTS.x264-PublicHD", hi.name)
        assertEquals("Hard of hearing · In 2 parts · 30,073 downloads", hi.detail)
        assertEquals("61,761 downloads", r.getValue("Tsko").detail)
        // An empty fps is no fps.
        assertNull(r.getValue("MOko").fps)
        assertEquals(3, r.getValue("MOko").parts)
    }

    @Test fun `episode search knows the season and episode`() {
        val r = Podnapisi.parse(fixture("search_episode.json"))
        assertEquals(5, r.size)
        assertEquals("EdQo", r.first().id)
        assertEquals(7, r.first().season)
        assertEquals(5, r.first().episode)
        assertEquals("The.Big.Bang.Theory.S07E05.HDTV.x264-LOL", r.first().name)
    }

    @Test fun `a result without a release name is named after the film or episode`() {
        val body = """{"page":1,"all_pages":1,"data":[
            {"id":"a1","language":"id","releases":[],"custom_releases":[],"flags":[],"stats":{"downloads":1},
             "movie":{"title":"Big Buck Bunny","year":2008,"type":"movie","episode_info":null}},
            {"id":"a2","language":"en","releases":[],"custom_releases":[" "],"flags":[],"stats":{"downloads":"12"},
             "movie":{"title":"Lantern Season","year":2024,"type":"tv-series","episode_info":{"season":1,"episode":4}}},
            {"id":"a1","language":"id","releases":["dup"],"stats":{"downloads":5}}
        ]}"""
        val r = Podnapisi.parse(body).associateBy { it.id }
        assertEquals(2, r.size)
        assertEquals("Big Buck Bunny (2008)", r.getValue("a1").name)
        assertEquals("1 download", r.getValue("a1").detail)
        assertEquals("Lantern Season S01E04", r.getValue("a2").name)
        assertEquals(12L, r.getValue("a2").downloads)
    }

    @Test fun `broken or empty answers give no results`() {
        assertTrue(Podnapisi.parse("").isEmpty())
        assertTrue(Podnapisi.parse("<html>Service unavailable</html>").isEmpty())
        assertTrue(Podnapisi.parse("""{"data":[]}""").isEmpty())
        assertTrue(Podnapisi.parse("""{"status":"error"}""").isEmpty())
        assertTrue(Podnapisi.parse("""{"data":[{"language":"en"}]}""").isEmpty())
    }

    @Test fun `urls send only the words and the language`() {
        assertEquals(
            "https://www.podnapisi.net/subtitles/search/advanced?keywords=Big+Buck+Bunny+%26+friends&language=en",
            Podnapisi.searchUrl("  Big Buck Bunny & friends ", "EN"),
        )
        assertEquals("https://www.podnapisi.net/subtitles/Tsko/download?container=zip", Podnapisi.downloadUrl("Tsko"))
    }

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, text) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun `the subtitle is taken out of the zip`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"
        val (ext, data) = Podnapisi.unzip(zip("readme.nfo" to "x", "Film.2013.SRT" to srt))!!
        assertEquals("srt", ext)
        assertArrayEquals(srt.toByteArray(), data)
        // srt wins over the others; paths inside the zip never matter.
        assertEquals("srt", Podnapisi.unzip(zip("../../evil/a.ass" to "[Script Info]", "sub/b.srt" to srt))!!.first)
        assertEquals("vtt", Podnapisi.unzip(zip("a.vtt" to "WEBVTT\n"))!!.first)
        assertNull(Podnapisi.unzip(zip("a.txt" to "no")))
    }

    @Test fun `a bare subtitle without a zip is kept, anything else is not`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()
        assertEquals("srt", Podnapisi.unzip(srt)!!.first)
        assertNull(Podnapisi.unzip("<html>not found</html>".toByteArray()))
        assertNull(Podnapisi.unzip(ByteArray(0)))
    }

    @Test fun `language names and safe file names`() {
        assertEquals("English", Podnapisi.languageName("en"))
        assertEquals("Bahasa Indonesia", Podnapisi.languageName("id"))
        assertEquals("Malay", Podnapisi.languageName("ms"))
        assertEquals("Dutch", Podnapisi.languageName("nl"))
        assertEquals("nas_home_Films_A_b.mkv", Podnapisi.sanitise("nas:home/Films/A b.mkv"))
        assertEquals("video", Podnapisi.sanitise("///"))
        val long = Podnapisi.sanitise("dlna:" + "x".repeat(300))
        assertTrue(long.length <= 100)
        assertFalse('/' in long)
    }
}
