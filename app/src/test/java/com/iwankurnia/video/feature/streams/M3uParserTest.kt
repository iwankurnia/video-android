package com.iwankurnia.video.feature.streams

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uParserTest {
    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/streams/$name")!!.use { it.readBytes().decodeToString() }

    private val base = "http://192.168.1.20:8080/lists/tv.m3u"
    private val iptv by lazy { M3uParser.parse(fixture("iptv.m3u"), base) }

    @Test fun `reads the header with BOM and CRLF`() {
        assertTrue(iptv.extended)
        assertFalse(iptv.isHlsStream)
        assertEquals(listOf("http://192.168.1.20:8080/epg.xml.gz", "http://backup/epg.xml"), iptv.guideUrls)
    }

    @Test fun `skips bad lines and unplayable schemes`() {
        assertEquals(
            listOf("Kota News 24", "Laut Biru TV", "Arena Sport 1", "Hutan Docs", "Kancil Kids", "Kancil Kids", "Irama"),
            iptv.entries.map { it.name },
        )
        assertTrue(iptv.entries.none { it.url.startsWith("ftp") || it.url.contains("not a link") })
    }

    @Test fun `reads EXTINF attributes`() {
        val k = iptv.entries[0]
        assertEquals("kota24.id", k.tvgId)
        assertEquals("Kota News 24", k.tvgName)
        assertEquals("News", k.group)
        assertEquals(12, k.number)
        assertEquals(-1, k.durationSec)
        assertEquals("http://192.168.1.20:8080/live/kota24.m3u8", k.url)
    }

    @Test fun `resolves relative links and logos against the list`() {
        assertEquals("http://192.168.1.20:8080/lists/logos/k24.png", iptv.entries[0].logo)
        assertEquals("http://192.168.1.20:8080/lists/live/lautbiru.m3u8", iptv.entries[1].url)
        assertEquals("http://cdn.example/lbt.png", iptv.entries[1].logo)
    }

    @Test fun `a comma inside a quoted group is not the name split`() {
        assertEquals("Documentary, nature", iptv.entries[1].group)
        assertEquals("Laut Biru TV", iptv.entries[1].name)
    }

    @Test fun `EXTVLCOPT headers`() {
        assertEquals(mapOf("User-Agent" to "Mozilla/5.0 (SmartTV)", "Referer" to "http://portal.example/"), iptv.entries[1].headers)
    }

    @Test fun `KODIPROP stream headers are url-decoded`() {
        assertEquals(mapOf("User-Agent" to "Kodi/20", "Referer" to "http://sport.example/"), iptv.entries[2].headers)
    }

    @Test fun `EXTHTTP json and pipe headers combine`() {
        val h = iptv.entries[3]
        assertEquals("http://hutan.example/stream.ts", h.url)
        assertEquals(mapOf("User-Agent" to "HutanApp/1", "Origin" to "https://hutan.example", "Referer" to "https://hutan.example/"), h.headers)
    }

    @Test fun `headers do not leak to the next channel`() {
        assertTrue(iptv.entries[4].headers.isEmpty())
        assertTrue(iptv.entries[0].headers.isEmpty())
    }

    @Test fun `EXTGRP gives a group to following channels without group-title`() {
        assertEquals("Kids", iptv.entries[4].group)
        assertEquals("Kids", iptv.entries[5].group)
        assertEquals("Music", iptv.entries[6].group)
    }

    @Test fun `an empty name falls back to tvg-name`() {
        assertEquals("Irama", iptv.entries[6].name)
        assertEquals("udp://@239.0.0.1:1234", iptv.entries[6].url)
    }

    @Test fun `a broken EXTINF does not name the next channel`() {
        assertTrue(iptv.entries.none { it.name == "Broken entry" })
    }

    @Test fun `plain lists of links get names from the link`() {
        val p = M3uParser.parse(fixture("plain.m3u"))
        assertFalse(p.extended)
        assertEquals(listOf("garden", "stream1"), p.entries.map { it.name })
        assertEquals("rtsp://192.168.1.44/stream1", p.entries[1].url)
    }

    @Test fun `an HLS media playlist is a stream, not a list`() {
        val p = M3uParser.parse(fixture("hls.m3u8"), "http://cam.local/live.m3u8")
        assertTrue(p.isHlsStream)
        assertTrue(p.entries.isEmpty())
    }

    @Test fun `an HLS master playlist is a stream too`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000,RESOLUTION=1280x720\nlow/index.m3u8\n"
        assertTrue(M3uParser.parse(master, "http://cam.local/live.m3u8").isHlsStream)
    }

    @Test fun `relative links without a base are skipped`() {
        val p = M3uParser.parse("#EXTM3U\n#EXTINF:-1,A\nlive/a.m3u8\n#EXTINF:-1,B\nhttp://x/b.m3u8\n")
        assertEquals(listOf("B"), p.entries.map { it.name })
    }

    @Test fun `lone CR line ends`() {
        val p = M3uParser.parse("#EXTM3U\r#EXTINF:-1,A\rhttp://x/a\r#EXTINF:-1,B\rhttp://x/b\r")
        assertEquals(listOf("A", "B"), p.entries.map { it.name })
    }

    @Test fun `duration and single-quoted attributes`() {
        val p = M3uParser.parse("#EXTM3U\n#EXTINF:123.5 tvg-id='x' group-title='G',Clip\nhttp://x/clip.mp4\n")
        assertEquals(123, p.entries[0].durationSec)
        assertEquals("x", p.entries[0].tvgId)
        assertEquals("G", p.entries[0].group)
    }

    @Test fun `empty and junk text give nothing`() {
        assertTrue(M3uParser.parse("").entries.isEmpty())
        assertTrue(M3uParser.parse("<html><body>Not found</body></html>", base).entries.isEmpty())
    }

    @Test fun `resolve rules`() {
        assertEquals("https://a.example/x.m3u8", M3uParser.resolve("https://a.example/x.m3u8", null))
        assertNull(M3uParser.resolve("ftp://a.example/x", null))
        assertNull(M3uParser.resolve("two words", base))
        assertEquals("http://192.168.1.20:8080/x.ts", M3uParser.resolve("/x.ts", base))
        assertEquals("http://192.168.1.20:8080/up.ts", M3uParser.resolve("../up.ts", base))
    }

    @Test fun `channel keys are stable and unique`() {
        val keys = M3uParser.channelKeys(iptv.entries)
        assertEquals("kota24.id", keys[0])
        assertEquals("lautbiru.id", keys[1])
        assertEquals("arena sport 1", keys[2])
        assertEquals("kancil kids", keys[4])
        assertEquals("kancil kids#2", keys[5])
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun `name from url`() {
        assertEquals("news-24", M3uParser.nameFromUrl("http://x/live/news-24.m3u8?token=1"))
        assertEquals("cam.local", M3uParser.nameFromUrl("http://cam.local/"))
        assertEquals("my list", M3uParser.nameFromUrl("http://x/my%20list.m3u"))
    }
}
