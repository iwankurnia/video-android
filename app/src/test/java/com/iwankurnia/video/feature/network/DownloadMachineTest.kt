package com.iwankurnia.video.feature.network

import com.iwankurnia.video.feature.network.downloads.DlEvent
import com.iwankurnia.video.feature.network.downloads.DlState
import com.iwankurnia.video.feature.network.downloads.DownloadMachine
import com.iwankurnia.video.feature.network.downloads.DownloadPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadMachineTest {
    private fun n(s: DlState?, e: DlEvent) = DownloadMachine.next(s, e)

    @Test fun happyPath() {
        assertEquals(DlState.QUEUED, n(null, DlEvent.ENQUEUE))
        assertEquals(DlState.RUNNING, n(DlState.QUEUED, DlEvent.START))
        assertEquals(DlState.DONE, n(DlState.RUNNING, DlEvent.COMPLETE))
    }

    @Test fun pauseCarryOnAndFailures() {
        assertEquals(DlState.PAUSED, n(DlState.RUNNING, DlEvent.PAUSE))
        assertEquals(DlState.PAUSED, n(DlState.QUEUED, DlEvent.PAUSE))
        assertEquals(DlState.QUEUED, n(DlState.PAUSED, DlEvent.RESUME))
        assertEquals(DlState.QUEUED, n(DlState.FAILED, DlEvent.RESUME))
        assertEquals(DlState.FAILED, n(DlState.RUNNING, DlEvent.FAIL))
        assertEquals(DlState.QUEUED, n(DlState.RUNNING, DlEvent.INTERRUPT))
        assertEquals(DlState.QUEUED, n(DlState.FAILED, DlEvent.ENQUEUE))
        assertEquals(DlState.QUEUED, n(DlState.PAUSED, DlEvent.ENQUEUE))
    }

    @Test fun eventsThatDontApplyChangeNothing() {
        assertEquals(DlState.DONE, n(DlState.DONE, DlEvent.ENQUEUE))
        assertEquals(DlState.DONE, n(DlState.DONE, DlEvent.PAUSE))
        assertEquals(DlState.DONE, n(DlState.DONE, DlEvent.FAIL))
        assertEquals(DlState.PAUSED, n(DlState.PAUSED, DlEvent.COMPLETE))
        assertEquals(DlState.PAUSED, n(DlState.PAUSED, DlEvent.START))
        assertNull(n(DlState.DONE, DlEvent.REMOVE))
        assertNull(n(null, DlEvent.START))
    }

    @Test fun resumePoints() {
        assertEquals(500L, DownloadMachine.resumeFrom(500, 1000))
        assertEquals(0L, DownloadMachine.resumeFrom(1000, 1000))
        assertEquals(0L, DownloadMachine.resumeFrom(1500, 1000))
        assertEquals(0L, DownloadMachine.resumeFrom(0, 1000))
        assertEquals(700L, DownloadMachine.resumeFrom(700, -1))
    }

    @Test fun progressForTheButtons() {
        assertEquals(1f, DownloadMachine.progressOf(DlState.DONE, 0, 0))
        assertNull(DownloadMachine.progressOf(DlState.FAILED, 10, 100))
        assertEquals(0.5f, DownloadMachine.progressOf(DlState.RUNNING, 50, 100)!!, 0.001f)
        assertTrue(DownloadMachine.progressOf(DlState.RUNNING, 100, 100)!! < 1f)
        assertEquals(0f, DownloadMachine.progressOf(DlState.QUEUED, 0, 0))
    }

    @Test fun fileNames() {
        val a = DownloadMachine.fileName("nas:loc/Video/Film.mkv", "Film.mkv", null)
        assertTrue(a.matches(Regex("[0-9a-f]{16}\\.mkv")))
        assertEquals(a, DownloadMachine.fileName("nas:loc/Video/Film.mkv", "Film.mkv", null))
        assertTrue(DownloadMachine.fileName("dlna:uuid:1/42", "http://h/MediaItems/42?x=1", "video/mp4").endsWith(".mp4"))
        assertTrue(DownloadMachine.fileName("dlna:uuid:1/43", "http://h/res/43.mkv", "video/x-matroska").endsWith(".mkv"))
        assertEquals("ab.srt", DownloadMachine.subtitleFileName("ab.mkv", "Film.mkv", "Film.srt", 0))
        assertEquals("ab.en.srt", DownloadMachine.subtitleFileName("ab.mkv", "Film.mkv", "Film.en.srt", 1))
        assertEquals("ab.3.vtt", DownloadMachine.subtitleFileName("ab.mkv", "http://h/42", "caption.vtt", 2))
    }

    @Test fun lines() {
        assertEquals("3.6 of 9.6 GB · 4 min left on Wi-Fi", DownloadMachine.line(DlState.RUNNING, 3_600_000_000, 9_600_000_000, 25_000_000.0, true, null, null))
        assertEquals("Paused at 3.6 of 9.6 GB", DownloadMachine.line(DlState.PAUSED, 3_600_000_000, 9_600_000_000, 0.0, true, null, null))
        assertEquals("Waiting for Wi-Fi", DownloadMachine.line(DlState.QUEUED, 0, 100, 0.0, false, "Waiting for Wi-Fi", null))
        assertEquals("820 MB of 1.2 GB", DownloadMachine.line(DlState.RUNNING, 820_000_000, 1_200_000_000, 0.0, true, null, null))
    }

    @Test fun policy() {
        assertEquals(DownloadPolicy.Verdict.GO, DownloadPolicy.verdict(true, false, true))
        assertEquals(DownloadPolicy.Verdict.WAIT_FOR_WIFI, DownloadPolicy.verdict(true, true, true))
        assertEquals(DownloadPolicy.Verdict.GO, DownloadPolicy.verdict(true, true, false))
        assertEquals(DownloadPolicy.Verdict.NO_NETWORK, DownloadPolicy.verdict(false, false, false))
    }
}
