package com.iwankurnia.video.feature.network

import com.iwankurnia.video.feature.network.dlna.ContentDirectory
import com.iwankurnia.video.feature.network.dlna.Didl
import com.iwankurnia.video.feature.network.dlna.ServerDescription
import com.iwankurnia.video.feature.network.dlna.Ssdp
import com.iwankurnia.video.feature.network.dlna.UpnpTime
import com.iwankurnia.video.feature.network.dlna.XmlText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser

class UpnpTest {
    @Test fun ssdpKeepsMediaServersOnly() {
        val reply = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.1.20:50001/desc/device.xml\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaServer:1\r\nUSN: uuid:abc::urn:schemas-upnp-org:device:MediaServer:1\r\nSERVER: Linux UPnP/1.0 Synology\r\n\r\n"
        val r = Ssdp.parse(reply)!!
        assertEquals("http://192.168.1.20:50001/desc/device.xml", r.location)
        val cd = reply.replace("device:MediaServer:1", "service:ContentDirectory:1")
        assertNotNull(Ssdp.parse(cd))
        assertNull(Ssdp.parse(reply.replace("MediaServer", "MediaRenderer")))
        assertNull(Ssdp.parse("M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\n\r\n"))
        val notify = "NOTIFY * HTTP/1.1\r\nLOCATION: http://10.0.0.5:8200/rootDesc.xml\r\nNT: urn:schemas-upnp-org:device:MediaServer:1\r\nNTS: ssdp:alive\r\n\r\n"
        assertEquals("http://10.0.0.5:8200/rootDesc.xml", Ssdp.parse(notify)!!.location)
        assertNull(Ssdp.parse(notify.replace("ssdp:alive", "ssdp:byebye")))
        assertTrue(Ssdp.search().contains("ST: urn:schemas-upnp-org:device:MediaServer:1"))
    }

    private val description = """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">
 <specVersion><major>1</major><minor>0</minor></specVersion>
 <device>
  <deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType>
  <dlna:X_DLNADOC>DMS-1.50</dlna:X_DLNADOC>
  <friendlyName>Living room NAS</friendlyName>
  <manufacturer>Synology</manufacturer>
  <modelName>DS220+</modelName>
  <UDN>uuid:11111111-2222</UDN>
  <serviceList>
   <service><serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType><controlURL>/cm/control</controlURL></service>
   <service><serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType><controlURL>/ctl/ContentDir</controlURL></service>
  </serviceList>
 </device>
</root>"""

    @Test fun parsesADescription() {
        val s = ServerDescription.parse(description, "http://192.168.1.20:50001/desc/device.xml")!!
        assertEquals("uuid:11111111-2222", s.udn)
        assertEquals("Living room NAS", s.name)
        assertEquals("http://192.168.1.20:50001/ctl/ContentDir", s.controlUrl)
        assertEquals("urn:schemas-upnp-org:service:ContentDirectory:1", s.serviceType)
        assertEquals("DLNA media server · Synology", s.kindLabel)
        assertEquals("192.168.1.20", s.host)
    }

    @Test fun noContentDirectoryNoServer() {
        assertNull(ServerDescription.parse(description.replace("ContentDirectory", "AVTransport"), "http://h/d.xml"))
    }

    @Test fun browseEnvelopeAndReply() {
        val env = ContentDirectory.browse("urn:schemas-upnp-org:service:ContentDirectory:1", "64$1&2", 200)
        assertTrue(env.contains("<ObjectID>64$1&amp;2</ObjectID>"))
        assertTrue(env.contains("<StartingIndex>200</StartingIndex>"))
        assertTrue(env.contains("<BrowseFlag>BrowseDirectChildren</BrowseFlag>"))
        val reply = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>
            <u:BrowseResponse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
            <Result>&lt;DIDL-Lite xmlns=&quot;urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/&quot;&gt;&lt;/DIDL-Lite&gt;</Result>
            <NumberReturned>0</NumberReturned><TotalMatches>12</TotalMatches><UpdateID>3</UpdateID>
            </u:BrowseResponse></s:Body></s:Envelope>"""
        val p = ContentDirectory.parseReply(reply)!!
        assertTrue(p.didl.startsWith("<DIDL-Lite"))
        assertEquals(12, p.total)
        val fault = "<s:Envelope><s:Body><s:Fault><detail><UPnPError><errorCode>701</errorCode><errorDescription>No such object</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"
        assertNull(ContentDirectory.parseReply(fault))
        assertEquals("No such object (701)", ContentDirectory.fault(fault))
    }

    @Test fun paging() {
        assertTrue(ContentDirectory.more(200, 450, 200))
        assertFalse(ContentDirectory.more(450, 450, 50))
        assertFalse(ContentDirectory.more(200, 450, 0))
        assertTrue(ContentDirectory.more(200, -1, 200))
        assertFalse(ContentDirectory.more(150, -1, 150))
        assertFalse(ContentDirectory.more(5000, 9000, 200))
    }

    private val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/"
 xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:sec="http://www.sec.co.kr/" xmlns:dlna="urn:schemas-dlna-org:metadata-1-0/">
 <container id="64$1" parentID="64" restricted="1" childCount="6"><dc:title>2024 Java Jazz</dc:title><upnp:class>object.container.storageFolder</upnp:class></container>
 <item id="64$2" parentID="64" restricted="1">
  <dc:title>Harbour Lights &amp; friends</dc:title>
  <upnp:class>object.item.videoItem</upnp:class>
  <upnp:albumArtURI dlna:profileID="JPEG_TN">http://192.168.1.20:50002/thumb/2.jpg</upnp:albumArtURI>
  <sec:CaptionInfoEx sec:type="srt">http://192.168.1.20:50002/sub/2.srt</sec:CaptionInfoEx>
  <res protocolInfo="http-get:*:video/x-matroska:DLNA.ORG_OP=01" size="3100000000" duration="1:12:40.500" resolution="1920x1080">http://192.168.1.20:50002/v/2.mkv</res>
  <res protocolInfo="http-get:*:video/mp4:DLNA.ORG_PN=AVC" size="900000000">http://192.168.1.20:50002/t/2.mp4</res>
  <res protocolInfo="http-get:*:text/srt:*">http://192.168.1.20:50002/sub/2b.srt</res>
 </item>
 <item id="64$3" parentID="64"><dc:title>A song</dc:title><upnp:class>object.item.audioItem.musicTrack</upnp:class>
  <res protocolInfo="http-get:*:audio/mpeg:*">http://h/a.mp3</res></item>
</DIDL-Lite>"""

    @Test fun parsesDidl() {
        val r = Didl.parse(didl) { KXmlParser() }
        assertEquals(1, r.containers.size)
        assertEquals("64$1", r.containers[0].id)
        assertEquals("2024 Java Jazz", r.containers[0].title)
        assertEquals(6, r.containers[0].childCount)
        assertEquals(2, r.items.size)
        val v = r.items[0]
        assertEquals("Harbour Lights & friends", v.title)
        assertTrue(v.isVideo)
        assertEquals("http://192.168.1.20:50002/v/2.mkv", v.video!!.url)
        assertEquals(4_360_500L, v.video!!.durationMs)
        assertEquals(3_100_000_000L, v.video!!.size)
        assertEquals("1920x1080", v.video!!.resolution)
        assertEquals("http://192.168.1.20:50002/thumb/2.jpg", v.albumArt)
        assertEquals(listOf("http://192.168.1.20:50002/sub/2.srt", "http://192.168.1.20:50002/sub/2b.srt"), v.captions)
        assertFalse(r.items[1].isVideo)
    }

    @Test fun didlWithAnUndeclaredPrefixStillParses() {
        val sloppy = didl.replace(" xmlns:sec=\"http://www.sec.co.kr/\"", "")
        val r = Didl.parse(sloppy) { KXmlParser() }
        assertEquals(2, r.items.size)
        assertEquals("http://192.168.1.20:50002/sub/2.srt", r.items[0].captions.first())
        assertEquals("64$1", r.containers[0].id)
    }

    @Test fun didlWithoutVideoResButVideoClass() {
        val x = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
            <item id="9" parentID="1"><dc:title>Clip</dc:title><upnp:class>object.item.videoItem.movie</upnp:class>
            <res protocolInfo="http-get:*:application/octet-stream:*">http://h/9</res></item></DIDL-Lite>"""
        assertEquals("http://h/9", Didl.parse(x) { KXmlParser() }.items.single().video!!.url)
        assertTrue(Didl.parse("") { KXmlParser() }.items.isEmpty())
    }

    @Test fun times() {
        assertEquals(4_360_500L, UpnpTime.parse("1:12:40.500"))
        assertEquals(187_000L, UpnpTime.parse("0:03:07"))
        assertEquals(1_500L, UpnpTime.parse("0:00:01.1/2"))
        assertNull(UpnpTime.parse("NOT_IMPLEMENTED"))
        assertNull(UpnpTime.parse(""))
        assertNull(UpnpTime.parse("0:75:00"))
    }

    @Test fun xmlText() {
        assertEquals("a & b", XmlText.first("<x><t>a &amp; b</t></x>", "t"))
        assertEquals("&lt;x&gt;", XmlText.escape("<x>"))
    }
}
