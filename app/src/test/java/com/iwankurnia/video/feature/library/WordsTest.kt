package com.iwankurnia.video.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsTest {
    @Test fun codecs() {
        assertEquals("H.264", MediaWords.codec("video/avc"))
        assertEquals("HEVC", MediaWords.codec("video/hevc", 1))
        assertEquals("HEVC Main 10", MediaWords.codec("video/hevc", 2))
        assertEquals("AC-3", MediaWords.codec("audio/ac3"))
        assertEquals("AAC", MediaWords.codec("audio/mp4a-latm"))
        assertEquals("SRT", MediaWords.codec("application/x-subrip"))
        assertEquals("X-WEIRD", MediaWords.codec("video/x-weird"))
        assertEquals("", MediaWords.codec(null))
    }

    @Test fun channelsAndRates() {
        assertEquals("stereo", MediaWords.channels(2))
        assertEquals("5.1", MediaWords.channels(6))
        assertEquals("3 channels", MediaWords.channels(3))
        assertEquals("5.8 Mbit/s", MediaWords.bitrate(5_800_000))
        assertEquals("448 kbit/s", MediaWords.bitrate(448_000))
        assertEquals("", MediaWords.bitrate(0))
        assertEquals("25 fps", MediaWords.fps(25f))
        assertEquals("29.97 fps", MediaWords.fps(29.97f))
        assertEquals("59.9 fps", MediaWords.fps(59.9f))
        assertEquals("", MediaWords.fps(0f))
    }

    @Test fun languages() {
        assertEquals("English", MediaWords.language("en"))
        assertEquals("English", MediaWords.language("eng"))
        assertEquals("Bahasa Indonesia", MediaWords.language("ind"))
        assertEquals("Bahasa Indonesia", MediaWords.language("id"))
        assertNull(MediaWords.language("und"))
        assertNull(MediaWords.language(""))
        assertNull(MediaWords.language(null))
    }

    @Test fun subtitleMimes() {
        assertTrue(MediaWords.isSubtitle("text/vtt"))
        assertTrue(MediaWords.isSubtitle("application/x-subrip"))
        assertFalse(MediaWords.isSubtitle("audio/aac"))
        assertFalse(MediaWords.isSubtitle(null))
    }

    @Test fun settingsWords() {
        assertEquals("1×", SettingsWords.speed(1f))
        assertEquals("1.25×", SettingsWords.speed(1.25f))
        assertEquals("0.5×", SettingsWords.speed(0.5f))
        assertEquals("English, Bahasa Indonesia", SettingsWords.languages("en,id"))
        assertEquals("None chosen", SettingsWords.languages(""))
        assertEquals("Normal size, white, dark box", SettingsWords.textStyle(1, 0xFFFFFFFF, true))
        assertEquals("Huge size, yellow, no box", SettingsWords.textStyle(3, 0xFFFFFF00, false))
    }
}
