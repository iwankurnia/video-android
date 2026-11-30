package com.iwankurnia.video.feature.streams

import com.iwankurnia.video.core.model.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class StreamsRulesTest {
    private val jakarta = TimeZone.getTimeZone("Asia/Jakarta")
    private val hour = 3600_000L
    /** 30 Nov 2026, 18:30 in Jakarta. */
    private val now = 1796038200000L

    private fun list(
        kind: ListKind = ListKind.LIST,
        refreshDaily: Boolean = true,
        refreshedAt: Long = now,
        guideUrl: String = "",
        listGuide: String = "",
        guideAt: Long = 0,
        error: String = "",
        count: Int = 48,
    ) = StreamList(1, "Home IPTV", kind, "http://x/tv.m3u", guideUrl, listGuide, refreshDaily, 0, refreshedAt, guideAt, error, count)

    private fun channel(
        key: String = "kota24.id", name: String = "Kota News 24", url: String = "http://x/live/kota24.m3u8",
        group: String = "News", number: Int? = null, pos: Int = 0, headers: Map<String, String> = emptyMap(),
        tvgId: String = "kota24.id", tvgName: String = "", guideId: String = "", durationSec: Int = -1,
    ) = Channel(3, pos, key, name, url, "", group, number, tvgId, tvgName, guideId, headers, durationSec)

    // Refresh rules

    @Test fun `a list is read again after a day when the switch is on`() {
        assertFalse(RefreshRules.listDue(list(refreshedAt = now - 23 * hour), now))
        assertTrue(RefreshRules.listDue(list(refreshedAt = now - 24 * hour), now))
        assertTrue(RefreshRules.listDue(list(refreshedAt = 0), now))
    }

    @Test fun `the switch off, or links, never refresh on open`() {
        assertFalse(RefreshRules.listDue(list(refreshDaily = false, refreshedAt = now - 72 * hour), now))
        assertFalse(RefreshRules.listDue(list(kind = ListKind.LINKS, refreshedAt = 0), now))
    }

    @Test fun `files follow the same daily rule`() {
        assertTrue(RefreshRules.listDue(list(kind = ListKind.FILE, refreshedAt = now - 25 * hour), now))
    }

    @Test fun `a clock set back refreshes`() {
        assertTrue(RefreshRules.listDue(list(refreshedAt = now + hour), now))
    }

    @Test fun `the guide is read every 12 hours when there is one`() {
        assertFalse(RefreshRules.guideDue(list(), now))
        assertTrue(RefreshRules.guideDue(list(guideUrl = "http://x/epg.xml"), now))
        assertFalse(RefreshRules.guideDue(list(guideUrl = "http://x/epg.xml", guideAt = now - 11 * hour), now))
        assertTrue(RefreshRules.guideDue(list(listGuide = "http://x/epg.xml.gz", guideAt = now - 12 * hour), now))
        // Even with the list's own refresh off: the guide only holds a day.
        assertTrue(RefreshRules.guideDue(list(refreshDaily = false, guideUrl = "http://x/e.xml", guideAt = now - 13 * hour), now))
    }

    @Test fun `the user's guide link wins over the list's`() {
        assertEquals("http://mine/e.xml", list(guideUrl = "http://mine/e.xml", listGuide = "http://a/e.xml,http://b/e.xml").effectiveGuide)
        assertEquals("http://a/e.xml", list(listGuide = " http://a/e.xml , http://b/e.xml").effectiveGuide)
        assertEquals("", list().effectiveGuide)
    }

    @Test fun `notes under Your lists`() {
        val today6 = now - (12 * hour + 30 * 60_000) // 06:00 Jakarta
        assertEquals("48 channels · refreshed today, 06:00", RefreshRules.note(list(refreshedAt = today6), now, jakarta))
        assertEquals("12 channels · refreshed yesterday", RefreshRules.note(list(refreshedAt = now - 24 * hour, count = 12), now, jakarta))
        assertEquals("5 channels · links, no refresh", RefreshRules.note(list(kind = ListKind.LINKS, count = 5), now, jakarta))
        assertEquals("1 channel · refreshed just now", RefreshRules.note(list(refreshedAt = now - 5_000, count = 1), now, jakarta))
        assertEquals("48 channels · refreshed 3 days ago", RefreshRules.note(list(refreshedAt = now - 72 * hour), now, jakarta))
        assertEquals("48 channels · refreshed 12 Nov", RefreshRules.note(list(refreshedAt = now - 18 * 24 * hour), now, jakarta))
        assertEquals("48 channels · couldn't refresh: the server answered 404", RefreshRules.note(list(error = "the server answered 404"), now, jakarta))
    }

    @Test fun `today follows the phone's zone, not UTC`() {
        // 00:30 Jakarta on 1 Dec is still 30 Nov in UTC; 23:00 Jakarta on 30 Nov was "yesterday".
        val justAfterMidnight = now + 6 * hour
        assertEquals("refreshed yesterday", RefreshRules.refreshed(now + 4 * hour + 30 * 60_000, justAfterMidnight + 23 * hour, jakarta))
        assertEquals("refreshed today, 00:00", RefreshRules.refreshed(now + 5 * hour + 30 * 60_000, justAfterMidnight, jakarta))
    }

    // PlayItem mapping

    @Test fun `a channel plays as a live stream item`() {
        val ch = channel(headers = mapOf("User-Agent" to "SmartTV"))
        val item = ChannelItems.toPlayItem(ch, "Home IPTV", "Evening news")
        assertEquals("ch:3/kota24.id", item.key)
        assertEquals("http://x/live/kota24.m3u8", item.uri)
        assertEquals("Kota News 24", item.title)
        assertEquals("Home IPTV · Now: Evening news", item.subtitle)
        assertEquals(SourceKind.STREAM, item.source)
        assertTrue(item.isLive)
        assertEquals(mapOf("User-Agent" to "SmartTV"), item.headers)
        assertEquals("application/x-mpegURL", item.mime)
        assertEquals("Home IPTV · News", item.folderLabel)
    }

    @Test fun `without a guide the subtitle is the list name`() {
        val item = ChannelItems.toPlayItem(channel(group = ""), "Home IPTV", null)
        assertEquals("Home IPTV", item.subtitle)
        assertEquals("Home IPTV", item.folderLabel)
        assertEquals("Home IPTV", ChannelItems.toPlayItem(channel(), "Home IPTV", " ").subtitle)
    }

    @Test fun `the whole list maps in order with each list's name`() {
        val chans = listOf(channel(key = "a", pos = 0), channel(key = "b", pos = 1).copy(listId = 9))
        val items = ChannelItems.toPlayItems(chans, mapOf(3L to "Home IPTV", 9L to "My links")) { if (it.key == "a") "News" else null }
        assertEquals(listOf("ch:3/a", "ch:9/b"), items.map { it.key })
        assertEquals(listOf("Home IPTV · Now: News", "My links"), items.map { it.subtitle })
    }

    @Test fun `keys round trip`() {
        assertEquals(3L to "kancil kids#2", ChannelItems.parseKey(ChannelItems.key(3, "kancil kids#2")))
        assertEquals(3L to "a/b", ChannelItems.parseKey("ch:3/a/b"))
        assertNull(ChannelItems.parseKey("ms:12"))
        assertNull(ChannelItems.parseKey("ch:x/a"))
    }

    @Test fun `mime hints`() {
        assertEquals("application/x-mpegURL", ChannelItems.mimeFor("http://x/a.M3U8?token=1"))
        assertEquals("application/dash+xml", ChannelItems.mimeFor("https://x/manifest.mpd"))
        assertNull(ChannelItems.mimeFor("rtsp://cam/stream.m3u8"))
        assertNull(ChannelItems.mimeFor("http://x/live/1234"))
        assertNull(ChannelItems.mimeFor("http://x/a.ts"))
    }

    @Test fun `the number shown is tvg-chno, else the place in the list`() {
        assertEquals(12, channel(number = 12, pos = 4).shownNumber)
        assertEquals(5, channel(pos = 4).shownNumber)
    }

    // Guide matching

    @Test fun `channels find their guide by id, then by name`() {
        val present = setOf("kota24.id", "parliament", "laut")
        val names = mapOf("parliament live" to "parliament", "laut biru" to "laut", "gone" to "absent")
        assertEquals("kota24.id", GuideMatch.match(channel(tvgId = "Kota24.ID"), present, names))
        assertEquals("parliament", GuideMatch.match(channel(tvgId = "", name = "Parliament Live"), present, names))
        assertEquals("laut", GuideMatch.match(channel(tvgId = "missing", tvgName = "Laut Biru", name = "LBT"), present, names))
        assertEquals("", GuideMatch.match(channel(tvgId = "", name = "Gone"), present, names))
        assertEquals("", GuideMatch.match(channel(tvgId = "", name = "Nobody"), present, names))
    }

    // Add sheet checks

    @Test fun `list links must be http`() {
        assertEquals("Add the link to the list.", AddRules.problem(ListKind.LIST, " ", "", false))
        assertEquals("A list link starts with http:// or https://.", AddRules.problem(ListKind.LIST, "192.168.1.20/tv.m3u", "", false))
        assertEquals("A list link starts with http:// or https://.", AddRules.problem(ListKind.LIST, "rtsp://x/tv.m3u", "", false))
        assertEquals("That link has no server in it.", AddRules.problem(ListKind.LIST, "http:///tv.m3u", "", false))
        assertNull(AddRules.problem(ListKind.LIST, "http://192.168.1.20:8080/tv.m3u", "", false))
    }

    @Test fun `stream links may be http or rtsp`() {
        assertNull(AddRules.problem(ListKind.LINKS, "rtsp://192.168.1.44/stream1", "", false))
        assertNull(AddRules.problem(ListKind.LINKS, "https://x/live.mpd", "", false))
        assertEquals("Video plays http, https and rtsp links.", AddRules.problem(ListKind.LINKS, "udp://@239.0.0.1:1234", "", false))
        assertEquals("Add the stream link.", AddRules.problem(ListKind.LINKS, "", "", false))
    }

    @Test fun `files need a file, guides need http`() {
        assertEquals("Choose the M3U file.", AddRules.problem(ListKind.FILE, "", "", false))
        assertNull(AddRules.problem(ListKind.FILE, "", "", true))
        assertEquals("The TV guide link starts with http:// or https://.", AddRules.problem(ListKind.FILE, "", "epg.xml", true))
        assertNull(AddRules.problem(ListKind.LIST, "http://x/a.m3u", "https://x/epg.xml.gz", false))
    }

    @Test fun `default names`() {
        assertEquals("tv", AddRules.defaultName(ListKind.LIST, "http://192.168.1.20:8080/tv.m3u", null))
        assertEquals("192.168.1.20", AddRules.defaultName(ListKind.LIST, "http://192.168.1.20:8080/playlist.m3u", null))
        assertEquals("iptv.example", AddRules.defaultName(ListKind.LIST, "http://iptv.example/get.php?user=a", null))
        assertEquals("free-news", AddRules.defaultName(ListKind.FILE, "", "free-news.m3u8"))
        assertEquals("My list", AddRules.defaultName(ListKind.FILE, "", null))
        assertEquals("stream1", AddRules.defaultName(ListKind.LINKS, "rtsp://192.168.1.44/stream1", null))
        assertEquals("Couldn't read that list: the server answered 404", AddRules.readError("the server answered 404"))
    }

    // Logo fallback

    @Test fun `initials like the board`() {
        assertEquals("K24", LogoFallback.initials("Kota News 24"))
        assertEquals("LBT", LogoFallback.initials("Laut Biru TV"))
        assertEquals("AS1", LogoFallback.initials("Arena Sport 1"))
        assertEquals("KK", LogoFallback.initials("Kancil Kids"))
        assertEquals("PL", LogoFallback.initials("Parliament Live"))
        assertEquals("GAR", LogoFallback.initials("Garden"))
        assertEquals("TV", LogoFallback.initials("  "))
        assertEquals("BOH", LogoFallback.initials("BBC One HD Extra"))
        assertEquals("NHK", LogoFallback.initials("nhk"))
    }

    @Test fun `the colour pair is the same for the same name`() {
        assertEquals(LogoFallback.pair("Kota News 24"), LogoFallback.pair(" kota news 24 "))
        assertTrue(LogoFallback.pair("x") in LogoFallback.PAIRS)
    }

    // Live or not

    @Test fun listEntriesAreLiveUnlessTheyHaveALength() {
        assertTrue(channel().isLive)
        assertTrue(channel(durationSec = 0).isLive)
        val film = ChannelItems.toPlayItem(channel(url = "http://x/films/night.mp4", durationSec = 5400), "Films", null)
        assertFalse(film.isLive)
        assertEquals(5_400_000L, film.durationMs)
        val tv = ChannelItems.toPlayItem(channel(), "Home IPTV", null)
        assertTrue(tv.isLive)
        assertEquals(0L, tv.durationMs)
    }

    @Test fun oneLinkIsDecidedByTheLink() {
        fun link(url: String) = channel(key = ChannelItems.LINK_KEY_PREFIX + "1", url = url)
        assertTrue(link("http://x/live/kota24.m3u8").isLive)
        assertTrue(link("https://x/manifest.mpd?token=1").isLive)
        assertTrue(link("rtsp://camera.local/stream1").isLive)
        assertTrue(link("udp://239.0.0.1:1234").isLive)
        assertTrue(link("http://x/stream").isLive)
        assertFalse(link("http://nas.local/films/night.mp4").isLive)
        assertFalse(link("https://x/clip.MKV?dl=1").isLive)
        assertFalse(ChannelItems.toPlayItem(link("http://x/a.webm"), "My links", null).isLive)
    }
}
