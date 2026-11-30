package com.iwankurnia.video.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatTest {
    @Test fun resolutionGoesByTheShortSide() {
        assertEquals("1080p", Resolution.label(1920, 1080))
        assertEquals("1080p", Resolution.label(1080, 1920))
        assertEquals("720p", Resolution.label(720, 1280))
        assertEquals("480p", Resolution.label(854, 480))
        assertEquals("", Resolution.label(0, 1080))
    }

    @Test fun fourKByEitherSide() {
        assertTrue(Resolution.is4k(3840, 2160))
        assertTrue(Resolution.is4k(2160, 3840))
        assertTrue(Resolution.is4k(4096, 2160))
        assertTrue(Resolution.is4k(3840, 1600))
        assertFalse(Resolution.is4k(2560, 1440))
        assertFalse(Resolution.is4k(1080, 1920))
        assertFalse(Resolution.is4k(3800, 2000))
        assertEquals("4K", Resolution.label(1600, 3840))
    }
}
