package com.iwankurnia.video.feature.extras

import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.ResumePoint
import com.iwankurnia.video.core.model.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetModelTest {
    private fun point(
        key: String, pos: Long, dur: Long, at: Long,
        watched: Boolean = false, live: Boolean = false, title: String = key,
        source: SourceKind = SourceKind.PHONE, subtitle: String = "", folder: String = "", uri: String = "content://media/$key",
    ) = ResumePoint(
        key, PlayItem(key, uri, title, subtitle = subtitle, source = source, durationMs = dur, isLive = live, folderLabel = folder),
        pos, dur, at, watched,
    )

    @Test fun `newest three started videos, newest first`() {
        val e = WidgetModel.entries(
            listOf(
                point("a", 60_000, 600_000, 1),
                point("b", 60_000, 600_000, 4),
                point("c", 60_000, 600_000, 3),
                point("d", 60_000, 600_000, 2),
            ),
        )
        assertEquals(listOf("b", "c", "d"), e.map { it.item.key })
    }

    @Test fun `finished, live, unplayable and unstarted ones stay off`() {
        val e = WidgetModel.entries(
            listOf(
                point("watched", 0, 600_000, 9, watched = true),
                point("live", 60_000, 0, 8, live = true),
                point("mark", 60_000, 600_000, 7, uri = ""),
                point("unstarted", 0, 600_000, 6),
                point("ok", 60_000, 600_000, 5),
            ),
        )
        assertEquals(listOf("ok"), e.map { it.item.key })
    }

    @Test fun `words and progress like the canvas`() {
        val e = WidgetModel.entries(listOf(point("h", 2_716_000, 4_360_000, 1, title = "Harbour Lights, Live at the Pier"))).single()
        assertEquals("Harbour Lights, Live at the Pier", e.title)
        assertEquals("28 min left", e.left)
        assertEquals(62, e.percent)
        assertNull(e.badge)
    }

    @Test fun `a nameless video is called by its file`() {
        val e = WidgetModel.entries(listOf(point("x", 1000, 0, 1, title = "", uri = "file:///sdcard/Movies/clip.mp4"))).single()
        assertEquals("clip.mp4", e.title)
        assertEquals(0, e.percent)
        assertEquals("Carry on", e.left)
    }

    @Test fun `NAS videos say where they come from`() {
        val e = WidgetModel.entries(
            listOf(
                point("n1", 1000, 2000_000, 3, source = SourceKind.NAS, subtitle = "Streaming from Home NAS · 1080p"),
                point("n2", 1000, 2000_000, 2, source = SourceKind.NAS, folder = "Study NAS / Films"),
                point("d1", 1000, 2000_000, 1, source = SourceKind.DLNA),
            ),
        )
        assertEquals(listOf("Home NAS", "Study NAS", "DLNA"), e.map { it.badge })
    }

    @Test fun `time left`() {
        assertEquals("38 min left", WidgetModel.timeLeft(0, 38 * 60_000L))
        assertEquals("38 min left", WidgetModel.timeLeft(1_000, 38 * 60_000L))
        assertEquals("1 min left", WidgetModel.timeLeft(0, 60_000))
        assertEquals("Under a minute left", WidgetModel.timeLeft(10_000, 60_000))
        assertEquals("1 h left", WidgetModel.timeLeft(0, 3_600_000))
        assertEquals("1 h 12 min left", WidgetModel.timeLeft(0, 72 * 60_000L))
        assertEquals("2 h 1 min left", WidgetModel.timeLeft(0, 120 * 60_000L + 1))
        assertEquals("Carry on", WidgetModel.timeLeft(5_000, 0))
        assertEquals("Under a minute left", WidgetModel.timeLeft(9_000_000, 600_000))
    }
}

class CastTextTest {
    private fun item(source: SourceKind, subtitle: String = "", folder: String = "") =
        PlayItem("k", "u", "t", subtitle = subtitle, source = source, folderLabel = folder)

    @Test fun `screens found`() {
        assertEquals("No screens found on this Wi-Fi", CastText.found(0))
        assertEquals("1 screen found on this Wi-Fi", CastText.found(1))
        assertEquals("3 screens found on this Wi-Fi", CastText.found(3))
    }

    @Test fun `source line`() {
        assertEquals("From Home NAS · with subtitles", CastText.source(item(SourceKind.NAS, "Streaming from Home NAS · 1080p"), true))
        assertEquals("From this phone", CastText.source(item(SourceKind.PHONE), false))
        assertEquals("From your downloads", CastText.source(item(SourceKind.DOWNLOAD), false))
        assertEquals("Home IPTV list", CastText.source(item(SourceKind.STREAM, "Home IPTV list"), false))
        assertEquals("From Living room server", CastText.source(item(SourceKind.DLNA, folder = "Living room server › Films"), false))
        assertTrue(CastText.place(item(SourceKind.PHONE)) == null)
    }
}
