package com.iwankurnia.video.feature.network

import com.iwankurnia.video.feature.network.browse.VideoFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFilesTest {
    @Test fun knowsVideosAndSubtitles() {
        assertTrue(VideoFiles.isVideo("Film.MKV"))
        assertTrue(VideoFiles.isVideo("clip.m2ts"))
        assertFalse(VideoFiles.isVideo("._Film.mkv"))
        assertFalse(VideoFiles.isVideo("poster.jpg"))
        assertTrue(VideoFiles.isSubtitle("Film.en.SRT"))
        assertEquals("video/x-matroska", VideoFiles.mime("a.mkv"))
        assertNull(VideoFiles.mime("a.txt"))
    }

    @Test fun subtitleTags() {
        assertEquals("", VideoFiles.subtitleTag("Film.mkv", "Film.srt"))
        assertEquals("", VideoFiles.subtitleTag("Film.mkv", "film.VTT"))
        assertEquals("en", VideoFiles.subtitleTag("Film.mkv", "Film.en.srt"))
        assertEquals("en.forced", VideoFiles.subtitleTag("Film.mkv", "Film.en.forced.ass"))
        assertEquals("pt-br", VideoFiles.subtitleTag("Film (2019).mp4", "Film (2019).pt-BR.srt"))
        assertNull(VideoFiles.subtitleTag("Film.mkv", "Film2.srt"))
        assertNull(VideoFiles.subtitleTag("Film.mkv", "Other.srt"))
        assertNull(VideoFiles.subtitleTag("Film.mkv", "Film.en.txt"))
        assertNull(VideoFiles.subtitleTag("Film.mkv", "Film.a very long tag that is not a language.srt"))
    }

    @Test fun theLongestBaseNameWins() {
        val owners = VideoFiles.assignSubtitles(
            listOf("Film.mkv", "Film.2.mkv", "Other.mp4"),
            listOf("Film.2.srt", "Film.id.srt", "Film.srt", "Nobody.srt", "Film.2.en.srt"),
        )
        assertEquals(listOf("Film.srt", "Film.id.srt"), owners["Film.mkv"])
        assertEquals(listOf("Film.2.srt", "Film.2.en.srt"), owners["Film.2.mkv"])
        assertNull(owners["Other.mp4"])
    }

    @Test fun metaLines() {
        assertEquals("MKV · 1080p · 1.4 GB · subtitles", VideoFiles.metaLine("mkv", "1920x1080", 1_400_000_000, true))
        assertEquals("MP4 · 720p", VideoFiles.metaLine("mp4", "1280x720", 0, false))
        assertEquals("4K", VideoFiles.resolutionLabel("3840x2160"))
        assertEquals("1080p", VideoFiles.resolutionLabel("1080x1920"))
        assertEquals("4K", VideoFiles.resolutionLabel("3840x1600"))
        assertEquals("1440p", VideoFiles.resolutionLabel("2560x1440"))
        // Not 4K: neither 2160 on the short side nor 3840 on the long one.
        assertEquals("2000p", VideoFiles.resolutionLabel("3800x2000"))
        assertNull(VideoFiles.resolutionLabel("unknown"))
        assertEquals("MKV", VideoFiles.formatOfMime("video/x-matroska"))
        assertNull(VideoFiles.formatOfMime("application/octet-stream"))
    }

    @Test fun naturalOrder() {
        val sorted = listOf("Ep 10.mkv", "ep 2.mkv", "Ep 1.mkv", "Ep 02b.mkv").sortedWith(VideoFiles.natural)
        assertEquals(listOf("Ep 1.mkv", "ep 2.mkv", "Ep 02b.mkv", "Ep 10.mkv"), sorted)
    }
}
