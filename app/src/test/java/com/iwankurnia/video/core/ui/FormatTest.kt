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

    @Test fun errorsLoseClassNames() {
        assertEquals("Connection reset", plainErrorText("a.b.c: Connection reset", "fallback"))
        assertEquals("Connection reset", plainErrorText("java.net.SocketException: Connection reset", "fallback"))
        assertEquals("timeout", plainErrorText("SSLException: a.b: timeout", "fallback"))
        assertEquals("HTTP 404 for GET", plainErrorText("HTTP 404 for GET", "fallback"))
        assertEquals("Couldn't read that list: it is too big", plainErrorText("Couldn't read that list: it is too big", "fallback"))
    }

    @Test fun unreadableErrorsFallBack() {
        assertEquals("Couldn't open this folder.", plainErrorText(null, "Couldn't open this folder."))
        assertEquals("Couldn't open this folder.", plainErrorText("  ", "Couldn't open this folder."))
        assertEquals("Couldn't open this folder.", plainErrorText("a.b", "Couldn't open this folder."))
        assertEquals("Couldn't open this folder.", plainErrorText("java.io.EOFException", "Couldn't open this folder."))
        assertEquals("Couldn't open this folder.", plainErrorText("a.b.c: ", "Couldn't open this folder."))
        assertEquals("Couldn't open this folder.", plainErrorText("x".repeat(200), "Couldn't open this folder."))
    }
}
