package com.iwankurnia.video.feature.network

import com.iwankurnia.video.feature.network.nas.NasUri
import com.iwankurnia.video.feature.network.nas.SourceRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NasUriTest {
    @Test fun buildsAndParsesWithSpacesAndUnicode() {
        val uri = NasUri.of("loc1", "/Video/Konser 2024/Café + friends.mkv")
        assertEquals("nas://loc1/Video/Konser%202024/Caf%C3%A9%20%2B%20friends.mkv", uri)
        assertEquals("loc1" to "/Video/Konser 2024/Café + friends.mkv", NasUri.parse(uri))
    }

    @Test fun aBarePlusStaysAPlus() {
        assertEquals("a" to "/C++ talk.mp4", NasUri.parse("nas://a/C++%20talk.mp4"))
    }

    @Test fun keyMatchesTheContract() {
        assertEquals("nas:loc1/Video/a.mkv", NasUri.key("loc1", "Video/a.mkv"))
        assertEquals("nas:loc1/Video/a b.mkv", NasUri.keyOf(NasUri.of("loc1", "/Video/a b.mkv")))
    }

    @Test fun rejectsOtherSchemesAndEmptyIds() {
        assertNull(NasUri.parse("http://x/y"))
        assertNull(NasUri.parse("nas:///y"))
        assertEquals("loc" to "/", NasUri.parse("nas://loc"))
    }

    @Test fun downloadedCopyWinsForNasAndHttp() {
        val f = File("/x.mkv")
        val yes: (File) -> Boolean = { true }
        assertTrue(SourceRoute.decide("nas://a/b.mkv", f, yes) is SourceRoute.Downloaded)
        assertTrue(SourceRoute.decide("http://192.168.1.2:8200/MediaItems/1.mkv", f, yes) is SourceRoute.Downloaded)
        assertEquals(SourceRoute.Nas, SourceRoute.decide("nas://a/b.mkv", null))
        assertEquals(SourceRoute.Nas, SourceRoute.decide("nas://a/b.mkv", f) { false })
        assertEquals(SourceRoute.Default, SourceRoute.decide("http://x/y.mp4", null))
        assertEquals(SourceRoute.Default, SourceRoute.decide("file:///x.mkv", f, yes))
    }
}
