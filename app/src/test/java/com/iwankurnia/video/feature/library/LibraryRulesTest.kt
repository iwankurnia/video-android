package com.iwankurnia.video.feature.library

import com.iwankurnia.video.core.data.VideoSort
import com.iwankurnia.video.core.model.LocalVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryRulesTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    private fun v(
        id: Long,
        name: String = "Clip $id.mp4",
        path: String = "DCIM/Camera/",
        folder: String = path.trimEnd('/').substringAfterLast('/'),
        volume: String = "external_primary",
        size: Long = id * 1000,
        duration: Long = id * 1000,
        added: Long = now - id * day,
        taken: Long = 0,
        w: Int = 1920,
        h: Int = 1080,
    ) = LocalVideo(id, "content://media/$volume/video/media/$id", name, folder, path, volume, size, duration, w, h, added, taken, "video/mp4")

    // --- kinds ---

    @Test fun kindsFromFolders() {
        assertEquals(VideoKind.CAMERA, LibraryRules.kindOf("DCIM/Camera/", "VID_1.mp4"))
        assertEquals(VideoKind.CAMERA, LibraryRules.kindOf("DCIM/100ANDRO/", "MOV_1.mp4"))
        assertEquals(VideoKind.MOVIES, LibraryRules.kindOf("Movies/Trips/", "Bali.mkv"))
        assertEquals(VideoKind.DOWNLOADS, LibraryRules.kindOf("Download/", "x.mp4"))
        assertEquals(VideoKind.DOWNLOADS, LibraryRules.kindOf("Downloads/Telegram/", "x.mp4"))
        assertEquals(VideoKind.WHATSAPP, LibraryRules.kindOf("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/", "VID-1-WA0001.mp4"))
        assertEquals(VideoKind.OTHER, LibraryRules.kindOf("Telegram/Telegram Video/", "x.mp4"))
    }

    @Test fun screenRecordingsBeatCamera() {
        // Samsung keeps them in DCIM, Pixel in Movies with a screen- prefix.
        assertEquals(VideoKind.SCREEN, LibraryRules.kindOf("DCIM/Screen recordings/", "Screen_Recording_20261129.mp4"))
        assertEquals(VideoKind.SCREEN, LibraryRules.kindOf("Movies/", "screen-20261129-211400.mp4"))
        assertEquals(VideoKind.SCREEN, LibraryRules.kindOf("Movies/ScreenRecorder/", "a.mp4"))
    }

    // --- visibility ---

    @Test fun hiddenFoldersAndCameraClipsLeave() {
        val cam = v(1)
        val movie = v(2, path = "Movies/")
        val hidden = v(3, path = "Telegram/Stickers/")
        val all = listOf(cam, movie, hidden)
        assertEquals(listOf(cam, movie), LibraryRules.visible(all, setOf(hidden.folderKey), showCameraClips = true))
        assertEquals(listOf(movie), LibraryRules.visible(all, setOf(hidden.folderKey), showCameraClips = false))
        assertEquals(all, LibraryRules.visible(all, emptySet(), showCameraClips = true))
    }

    @Test fun newMeansUnplayedAndRecent() {
        assertTrue(LibraryRules.isNew(v(1), everPlayed = false, now = now))
        assertFalse(LibraryRules.isNew(v(1), everPlayed = true, now = now))
        assertFalse(LibraryRules.isNew(v(8), everPlayed = false, now = now))
        assertTrue(LibraryRules.isNew(v(7), everPlayed = false, now = now))
    }

    // --- sorting ---

    @Test fun sortsEveryKeyBothWays() {
        val a = v(1, name = "b.mp4", size = 300, duration = 10, taken = now - 50 * day)
        val b = v(2, name = "a.mp4", size = 100, duration = 30, taken = 0)
        val c = v(3, name = "C.mp4", size = 200, duration = 20, taken = now - 1 * day)
        val all = listOf(a, b, c)
        assertEquals(listOf(a, b, c), LibraryRules.sort(all, VideoSort.DATE_ADDED, true))
        assertEquals(listOf(c, b, a), LibraryRules.sort(all, VideoSort.DATE_ADDED, false))
        assertEquals(listOf(b, a, c), LibraryRules.sort(all, VideoSort.NAME, false))
        assertEquals(listOf(c, a, b), LibraryRules.sort(all, VideoSort.NAME, true))
        assertEquals(listOf(a, c, b), LibraryRules.sort(all, VideoSort.SIZE, true))
        assertEquals(listOf(a, c, b), LibraryRules.sort(all, VideoSort.LENGTH, false))
        // Date taken falls back to date added when the phone has none (b: added 2 days ago).
        assertEquals(listOf(c, b, a), LibraryRules.sort(all, VideoSort.DATE_TAKEN, true))
    }

    @Test fun lastPlayedPutsNeverPlayedLast() {
        val a = v(1); val b = v(2); val c = v(3)
        val played = mapOf(b.key to 500L, c.key to 900L)
        assertEquals(listOf(c, b, a), LibraryRules.sort(listOf(a, b, c), VideoSort.LAST_PLAYED, true, played))
        assertEquals(listOf(a, b, c), LibraryRules.sort(listOf(a, b, c), VideoSort.LAST_PLAYED, false, played))
    }

    @Test fun tiesAreStableByName() {
        val a = v(1, name = "Zebra.mp4", size = 5)
        val b = v(2, name = "apple.mp4", size = 5)
        assertEquals(listOf(b, a), LibraryRules.sort(listOf(a, b), VideoSort.SIZE, true))
    }

    @Test fun naturalNameOrder() {
        assertTrue(LibraryRules.naturalCompare("Clip 2", "Clip 10") < 0)
        assertTrue(LibraryRules.naturalCompare("clip 10", "Clip 9") > 0)
        assertTrue(LibraryRules.naturalCompare("Episode 01", "Episode 1b") < 0)
        assertEquals(0, LibraryRules.naturalCompare("ABC", "abc"))
        assertTrue(LibraryRules.naturalCompare("abc", "abcd") < 0)
    }

    @Test fun sortWordsAndDefault() {
        assertEquals("A to Z" to "Z to A", LibraryRules.directionNames(VideoSort.NAME))
        assertEquals("Newest first", LibraryRules.directionName(VideoSort.LAST_PLAYED, true))
        assertEquals("Shortest first", LibraryRules.directionName(VideoSort.LENGTH, false))
        assertTrue(LibraryRules.isDefaultSort(VideoSort.DATE_ADDED, true))
        assertFalse(LibraryRules.isDefaultSort(VideoSort.DATE_ADDED, false))
        assertFalse(LibraryRules.isDefaultSort(VideoSort.NAME, true))
    }

    // --- folder sorts ---

    @Test fun folderSortsRoundTrip() {
        val key = "external_primary:DCIM/Camera/"
        var sorts = LibraryRules.withFolderSort(emptySet(), key, VideoSort.NAME, false)
        assertEquals(VideoSort.NAME to false, LibraryRules.folderSortOf(sorts, key))
        sorts = LibraryRules.withFolderSort(sorts, key, VideoSort.SIZE, true)
        assertEquals(1, sorts.size)
        assertEquals(VideoSort.SIZE to true, LibraryRules.folderSortOf(sorts, key))
        assertNull(LibraryRules.folderSortOf(sorts, "external_primary:Movies/"))
    }

    @Test fun folderSortSurvivesOddKeys() {
        val key = "1234-ABCD:Movies/a=b/"
        val sorts = LibraryRules.withFolderSort(setOf("other=NAME:asc", "x=BOGUS:asc"), key, VideoSort.LENGTH, false)
        assertEquals(VideoSort.LENGTH to false, LibraryRules.folderSortOf(sorts, key))
        assertNull(LibraryRules.folderSortOf(sorts, "x"))
        assertEquals(VideoSort.NAME to false, LibraryRules.folderSortOf(sorts, "other"))
    }

    // --- folders ---

    @Test fun groupsFoldersNewestFirst() {
        val cam1 = v(1)
        val cam2 = v(5)
        val mov = v(3, path = "Movies/")
        val sd = v(9, path = "DCIM/Camera/", volume = "1234-abcd")
        val played = setOf(cam1.key)
        val folders = LibraryRules.folders(listOf(cam1, cam2, mov, sd), { it in played }, now)
        assertEquals(listOf("external_primary:DCIM/Camera/", "external_primary:Movies/", "1234-abcd:DCIM/Camera/"), folders.map { it.key })
        val cam = folders[0]
        assertEquals(2, cam.count)
        assertEquals(6000L, cam.sizeBytes)
        assertEquals(cam1, cam.newest)
        assertEquals(1, cam.newCount) // cam2: 5 days old, never played; cam1 played
        assertEquals("Camera", cam.name)
    }

    @Test fun folderNameFallsBackToPath() {
        assertEquals("Trips", LibraryRules.folderName(v(1, path = "Movies/Trips/", folder = "")))
        assertEquals("Top folder", LibraryRules.folderName(v(1, path = "", folder = "")))
    }

    @Test fun pathAndStorageWords() {
        assertEquals("Phone › DCIM › Camera", LibraryRules.pathLabel("Phone", "DCIM/Camera/"))
        assertEquals("SD card", LibraryRules.pathLabel("SD card", ""))
        assertEquals(StorageKind.PHONE, LibraryRules.storageKind(true, "Internal shared storage"))
        assertEquals(StorageKind.USB, LibraryRules.storageKind(false, "SanDisk USB drive"))
        assertEquals(StorageKind.SD, LibraryRules.storageKind(false, "SD card"))
        assertEquals(StorageKind.SD, LibraryRules.storageKind(false, null))
        assertEquals("Phone", LibraryRules.storagesLabel(emptyList()))
        assertEquals("Phone and SD card", LibraryRules.storagesLabel(listOf(StorageKind.SD, StorageKind.PHONE)))
        assertEquals("Phone, SD card and USB stick", LibraryRules.storagesLabel(listOf(StorageKind.USB, StorageKind.PHONE, StorageKind.SD, StorageKind.SD)))
    }

    // --- search ---

    @Test fun searchNeedsEveryWord() {
        val x = v(1, name = "Bromo sunrise timelapse.mp4", path = "DCIM/Camera/")
        assertTrue(LibraryRules.matches(x, "bromo"))
        assertTrue(LibraryRules.matches(x, "  SUNRISE   bromo "))
        assertTrue(LibraryRules.matches(x, "camera bromo"))
        assertFalse(LibraryRules.matches(x, "bromo sunset"))
        assertFalse(LibraryRules.matches(x, "   "))
    }

    @Test fun lookForTiles() {
        val long = v(1, duration = 61L * 60 * 1000)
        val short = v(2, duration = 59L * 60 * 1000)
        assertTrue(LibraryRules.lookFor(long, LookFor.OVER_AN_HOUR, false, false, false))
        assertFalse(LibraryRules.lookFor(short, LookFor.OVER_AN_HOUR, false, false, false))
        assertTrue(LibraryRules.lookFor(short, LookFor.NOT_WATCHED, watched = false, everStarted = false, hdr = false))
        assertFalse(LibraryRules.lookFor(short, LookFor.NOT_WATCHED, watched = false, everStarted = true, hdr = false))
        assertFalse(LibraryRules.lookFor(short, LookFor.NOT_WATCHED, watched = true, everStarted = false, hdr = false))
        assertTrue(LibraryRules.lookFor(v(3, w = 3840, h = 2160), LookFor.UHD_HDR, false, false, false))
        assertTrue(LibraryRules.lookFor(v(3, w = 2160, h = 3840), LookFor.UHD_HDR, false, false, false))
        assertFalse(LibraryRules.lookFor(v(3), LookFor.UHD_HDR, false, false, false))
        // Wide films: 3840 on the long side is 4K even when the short side is under 2160.
        assertTrue(LibraryRules.lookFor(v(3, w = 3840, h = 1600), LookFor.UHD_HDR, false, false, false))
        // An upright 1080p clip is 1920 tall but not 4K.
        assertFalse(LibraryRules.lookFor(v(3, w = 1080, h = 1920), LookFor.UHD_HDR, false, false, false))
        assertTrue(LibraryRules.lookFor(v(3), LookFor.UHD_HDR, false, false, hdr = true))
    }

    @Test fun recentSearchesKeepNewestWithoutRepeats() {
        var r = emptyList<String>()
        r = LibraryRules.addRecent(r, "harbour")
        r = LibraryRules.addRecent(r, "bromo")
        r = LibraryRules.addRecent(r, " Harbour ")
        r = LibraryRules.addRecent(r, "   ")
        assertEquals(listOf("Harbour", "bromo"), r)
        val many = (1..20).fold(emptyList<String>()) { acc, i -> LibraryRules.addRecent(acc, "q$i") }
        assertEquals(8, many.size)
        assertEquals("q20", many.first())
    }

    // --- words ---

    @Test fun namesAndRenames() {
        assertEquals("Ayu first steps", LibraryRules.titleOf("Ayu first steps.mp4"))
        assertEquals("Harbour.Lights.Live.2025", LibraryRules.titleOf("Harbour.Lights.Live.2025.mkv"))
        assertEquals("README", LibraryRules.titleOf("README"))
        assertEquals("New name.mp4", LibraryRules.renamed("New name", "Old.mp4"))
        assertEquals("New name.MP4", LibraryRules.renamed("New name.MP4", "Old.mp4"))
        assertEquals("a b.mkv", LibraryRules.renamed(" a/b ", "x.mkv"))
        assertNull(LibraryRules.renamed("   ", "x.mkv"))
        assertNull(LibraryRules.renamed("..", "x.mkv"))
    }

    @Test fun resolutionAndTimeLeft() {
        assertEquals("4K", LibraryRules.resolutionTag(3840, 2160))
        assertEquals("1080p", LibraryRules.resolutionTag(1080, 1920))
        assertEquals("4K", LibraryRules.resolutionTag(2160, 3840))
        assertEquals("4K", LibraryRules.resolutionTag(3840, 1600))
        assertEquals("1440p", LibraryRules.resolutionTag(1440, 2560))
        assertEquals("", LibraryRules.resolutionTag(640, 360))
        assertEquals("38 min left", LibraryRules.leftLabel(38 * 60_000L + 5000))
        assertEquals("1 h 12 min left", LibraryRules.leftLabel(72 * 60_000L))
        assertEquals("Under a minute left", LibraryRules.leftLabel(30_000))
    }
}
