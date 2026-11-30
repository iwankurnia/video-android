package com.iwankurnia.video.feature.network

import com.iwankurnia.video.core.model.SourceKind
import com.iwankurnia.video.feature.network.browse.RemoteItems
import com.iwankurnia.video.feature.network.dlna.DidlItem
import com.iwankurnia.video.feature.network.dlna.DidlRes
import com.iwankurnia.video.feature.network.dlna.MediaServer
import com.iwankurnia.video.feature.network.nas.NasEntry
import com.iwankurnia.video.feature.network.nas.NasProtocol
import com.iwankurnia.video.feature.network.nas.NasShare
import com.iwankurnia.video.feature.network.shares.SharesStatus
import com.iwankurnia.video.feature.network.ui.FolderText
import com.iwankurnia.video.feature.network.ui.NetworkText
import org.junit.Assert.assertEquals
import org.junit.Test

class ListingTest {
    private val share = NasShare("loc1", "Home NAS", NasProtocol.SMB, "192.168.1.20", 445, share = "media", rootPath = "/Video")

    private fun f(path: String, size: Long = 100) = NasEntry(path, path.substringAfterLast('/'), false, size, 0)
    private fun d(path: String) = NasEntry(path, path.substringAfterLast('/'), true, 0, 0)

    @Test fun nasListing() {
        val l = RemoteItems.nasListing(
            share,
            listOf(
                f("/Video/Concerts/Ep 10.mkv", 1_400_000_000), f("/Video/Concerts/Ep 2.mkv"), f("/Video/Concerts/Ep 2.en.srt"),
                f("/Video/Concerts/Ep 2.srt"), f("/Video/Concerts/cover.jpg"), d("/Video/Concerts/Small venues"), d("/Video/Concerts/2024"),
                d("/Video/Concerts/.thumbs"), f("/Video/Concerts/.hidden.mkv"),
            ),
        )
        assertEquals(listOf("2024", "Small venues"), l.folders.map { it.name })
        assertEquals(listOf("Ep 2", "Ep 10"), l.videos.map { it.item.title })
        val ep2 = l.videos[0].item
        assertEquals("nas:loc1/Video/Concerts/Ep 2.mkv", ep2.key)
        assertEquals("nas://loc1/Video/Concerts/Ep%202.mkv", ep2.uri)
        assertEquals(listOf("nas://loc1/Video/Concerts/Ep%202.srt", "nas://loc1/Video/Concerts/Ep%202.en.srt"), ep2.subtitleUris)
        assertEquals(SourceKind.NAS, ep2.source)
        assertEquals("video/x-matroska", ep2.mime)
        assertEquals("Home NAS · /Video/Concerts", ep2.folderLabel)
        assertEquals("MKV · 100 B · subtitles", l.videos[0].meta)
        assertEquals("MKV · 1.4 GB", l.videos[1].meta)
    }

    @Test fun dlnaItem() {
        val server = MediaServer("uuid:1", "Living room NAS", "Synology", "", "h", "http://h/d.xml", "t", "http://h/c")
        val item = DidlItem("64$2", "64", "Harbour Lights", "object.item.videoItem", listOf(DidlRes("http://h/2.mkv", "http-get:*:video/x-matroska:*", 60_000, 3_100_000_000, "1920x1080")), "http://h/a.jpg", listOf("http://h/2.srt"))
        val v = RemoteItems.dlnaItem(server, item, "Concerts")!!
        assertEquals("dlna:uuid:1/64$2", v.item.key)
        assertEquals("http://h/2.mkv", v.item.uri)
        assertEquals(SourceKind.DLNA, v.item.source)
        assertEquals(60_000L, v.item.durationMs)
        assertEquals(listOf("http://h/2.srt"), v.item.subtitleUris)
        assertEquals("Living room NAS (DLNA) · Concerts", v.item.folderLabel)
        assertEquals("MKV · 1080p · 3.1 GB · subtitles", v.meta)
        assertEquals("http://h/a.jpg", v.art)
    }

    @Test fun crumbs() {
        assertEquals(
            listOf(null to "Network", "/Video" to "Home NAS", "/Video/Concerts" to "Concerts", "/Video/Concerts/Live" to "Live"),
            FolderText.nasCrumbs("Home NAS", "/Video", "/Video/Concerts/Live"),
        )
        // A share at the server's top: the share's name once, then its folders.
        assertEquals(
            listOf(null to "Network", "/" to "Home NAS", "/Video" to "Video", "/Video/Concerts" to "Concerts"),
            FolderText.nasCrumbs("Home NAS", "/", "/Video/Concerts"),
        )
        assertEquals(listOf(null to "Network", "/" to "Home NAS"), FolderText.nasCrumbs("Home NAS", "/", "/"))
        assertEquals("14 videos, 3 folders", FolderText.counts(14, 3))
        assertEquals("1 video", FolderText.counts(1, 0))
        assertEquals("Empty", FolderText.counts(0, 0))
    }

    @Test fun networkSubtitle() {
        assertEquals("3 shares from Files · 2 media servers", NetworkText.subtitle(SharesStatus.Ready(listOf(share, share, share)), 2, true))
        assertEquals("1 share from Files", NetworkText.subtitle(SharesStatus.Ready(listOf(share)), 0, false))
        assertEquals("2 media servers on this Wi-Fi", NetworkText.subtitle(SharesStatus.Missing, 2, true))
        assertEquals("SMB · 192.168.1.20 · /media/Video", NetworkText.shareLine(share, true))
        assertEquals("SMB · not reachable from here", NetworkText.shareLine(share, false))
    }
}
