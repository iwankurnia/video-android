package com.iwankurnia.video.feature.extras

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SsdpTest {
    @Test fun `search message asks for media renderers`() {
        val m = Ssdp.search()
        assertTrue(m.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue("ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n" in m)
        assertTrue("MAN: \"ssdp:discover\"\r\n" in m)
        assertTrue("HOST: 239.255.255.250:1900\r\n" in m)
        assertTrue(m.endsWith("\r\n\r\n"))
    }

    @Test fun `reply with odd header case is read`() {
        val r = Ssdp.parse(
            "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nlocation: http://192.168.1.42:49152/description.xml\r\n" +
                "St: urn:schemas-upnp-org:device:MediaRenderer:1\r\nUSN: uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
                "Server: Linux/4.9 UPnP/1.0 Kitchen/1.0\r\nEXT:\r\n\r\n",
        )
        assertNotNull(r)
        assertEquals("http://192.168.1.42:49152/description.xml", r!!.location)
        assertEquals("uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1", r.usn)
        assertEquals("Linux/4.9 UPnP/1.0 Kitchen/1.0", r.server)
    }

    @Test fun `bare newlines are tolerated`() {
        val r = Ssdp.parse("HTTP/1.1 200 OK\nLOCATION: http://10.0.0.5/d.xml\nST: urn:schemas-upnp-org:device:MediaRenderer:1\n\n")
        assertEquals("http://10.0.0.5/d.xml", r?.location)
    }

    @Test fun `alive notify counts, byebye does not`() {
        val alive = "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nNT: urn:schemas-upnp-org:device:MediaRenderer:1\r\nNTS: ssdp:alive\r\nLOCATION: http://10.0.0.9:8080/dd.xml\r\n\r\n"
        assertEquals("http://10.0.0.9:8080/dd.xml", Ssdp.parse(alive)?.location)
        assertNull(Ssdp.parse(alive.replace("ssdp:alive", "ssdp:byebye")))
    }

    @Test fun `other replies are ignored`() {
        assertNull(Ssdp.parse("HTTP/1.1 404 Not Found\r\nLOCATION: http://a/b\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"))
        assertNull(Ssdp.parse("HTTP/1.1 200 OK\r\nLOCATION: http://a/b\r\nST: urn:schemas-upnp-org:device:MediaServer:1\r\n\r\n"))
        assertNull(Ssdp.parse("HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"))
        assertNull(Ssdp.parse("HTTP/1.1 200 OK\r\nLOCATION: file:///etc/passwd\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"))
        assertNull(Ssdp.parse("M-SEARCH * HTTP/1.1\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"))
        assertNotNull(Ssdp.parse("HTTP/1.1 200 OK\r\nLOCATION: http://a/b\r\nST: upnp:rootdevice\r\n\r\n", wantedSt = null))
    }
}

class DeviceDescriptionTest {
    private val simple = """<?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">
          <specVersion><major>1</major><minor>0</minor></specVersion>
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>Kitchen speaker &amp; radio</friendlyName>
            <manufacturer>Acme</manufacturer>
            <modelName>Box One</modelName>
            <UDN>uuid:1234-5678</UDN>
            <dlna:X_DLNADOC>DMR-1.50</dlna:X_DLNADOC>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
                <controlURL>/upnp/control/rendercontrol1</controlURL>
              </service>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
                <controlURL>/upnp/control/avtransport1</controlURL>
              </service>
            </serviceList>
          </device>
        </root>"""

    @Test fun `reads name, ids and absolute control urls`() {
        val r = DeviceDescription.parse(simple, "http://192.168.1.42:49152/description.xml")!!
        assertEquals("Kitchen speaker & radio", r.name)
        assertEquals("uuid:1234-5678", r.id)
        assertEquals("Acme", r.manufacturer)
        assertEquals("Box One", r.model)
        assertEquals("192.168.1.42", r.host)
        assertEquals("http://192.168.1.42:49152/upnp/control/avtransport1", r.avTransport.controlUrl)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:1", r.avTransport.type)
        assertEquals("http://192.168.1.42:49152/upnp/control/rendercontrol1", r.rendering?.controlUrl)
        assertTrue(r.dlna)
        assertEquals("Acme · DLNA", r.kindLabel)
        assertFalse(r.isTv)
    }

    @Test fun `url base and relative paths without a slash`() {
        val xml = """<root><URLBase>http://10.0.0.7:8200/</URLBase><device><friendlyName>Living room TV</friendlyName>
            <serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:2</serviceType><controlURL>AVTransport/ctrl</controlURL></service></serviceList>
            </device></root>"""
        val r = DeviceDescription.parse(xml, "http://10.0.0.7:9999/desc/dd.xml")!!
        assertEquals("http://10.0.0.7:8200/AVTransport/ctrl", r.avTransport.controlUrl)
        assertNull(r.rendering)
        assertTrue(r.isTv)
        assertFalse(r.dlna)
        assertEquals("UPnP", r.kindLabel)
        // No UDN: the description url stands in.
        assertEquals("http://10.0.0.7:9999/desc/dd.xml", r.id)
    }

    @Test fun `renderer embedded in a root device`() {
        val xml = """<root><device><deviceType>urn:schemas-upnp-org:device:Basic:1</deviceType><friendlyName>Study box</friendlyName>
            <deviceList><device><deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><friendlyName>Study amplifier</friendlyName><UDN>uuid:amp</UDN>
            <serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/av</controlURL></service></serviceList>
            </device></deviceList></device></root>"""
        val r = DeviceDescription.parse(xml, "http://10.0.0.8/d.xml")!!
        assertEquals("http://10.0.0.8/av", r.avTransport.controlUrl)
        assertEquals("uuid:amp", r.id)
        assertEquals("Study amplifier", r.name)
    }

    @Test fun `namespaced tags are read`() {
        val xml = """<u:root xmlns:u="urn:schemas-upnp-org:device-1-0"><u:device><u:friendlyName>Bravia</u:friendlyName>
            <u:serviceList><u:service><u:serviceType>urn:schemas-upnp-org:service:AVTransport:1</u:serviceType><u:controlURL>/a</u:controlURL></u:service></u:serviceList></u:device></u:root>"""
        val r = DeviceDescription.parse(xml, "http://10.0.0.3:1/x.xml")!!
        assertEquals("Bravia", r.name)
        assertTrue(r.isTv)
    }

    @Test fun `no transport means no renderer`() {
        val xml = """<root><device><friendlyName>NAS</friendlyName><serviceList><service><serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
            <controlURL>/cd</controlURL></service></serviceList></device></root>"""
        assertNull(DeviceDescription.parse(xml, "http://10.0.0.2/d.xml"))
    }

    @Test fun `nameless device falls back to model then host`() {
        val xml = """<root><device><friendlyName></friendlyName><modelName>Echo</modelName><serviceList><service>
            <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/a</controlURL></service></serviceList></device></root>"""
        assertEquals("Echo", DeviceDescription.parse(xml, "http://10.0.0.2/d.xml")!!.name)
        assertEquals("10.0.0.2", DeviceDescription.parse(xml.replace("<modelName>Echo</modelName>", ""), "http://10.0.0.2/d.xml")!!.name)
    }
}

class SoapTest {
    private val av = "urn:schemas-upnp-org:service:AVTransport:1"

    @Test fun `envelope wraps the action and escapes arguments`() {
        val e = Soap.setUri(av, "http://10.0.0.4:4000/t/v/1.mp4?a=1&b=2", "<DIDL-Lite>x</DIDL-Lite>")
        assertTrue(e.startsWith("<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope"))
        assertTrue("<u:SetAVTransportURI xmlns:u=\"$av\">" in e)
        assertTrue("<InstanceID>0</InstanceID>" in e)
        assertTrue("<CurrentURI>http://10.0.0.4:4000/t/v/1.mp4?a=1&amp;b=2</CurrentURI>" in e)
        assertTrue("<CurrentURIMetaData>&lt;DIDL-Lite&gt;x&lt;/DIDL-Lite&gt;</CurrentURIMetaData>" in e)
        assertTrue(e.endsWith("</u:SetAVTransportURI></s:Body></s:Envelope>"))
    }

    @Test fun `commands carry their arguments`() {
        assertTrue("<Speed>1</Speed>" in Soap.play(av))
        assertTrue("<Unit>REL_TIME</Unit><Target>00:01:05</Target>" in Soap.seek(av, 65_400))
        val rc = "urn:schemas-upnp-org:service:RenderingControl:1"
        assertTrue("<Channel>Master</Channel><DesiredVolume>100</DesiredVolume>" in Soap.setVolume(rc, 140))
        assertTrue("<DesiredVolume>0</DesiredVolume>" in Soap.setVolume(rc, -3))
        assertEquals("\"$av#Play\"", Soap.actionHeader(av, "Play"))
    }

    @Test fun `values are read from namespaced replies`() {
        val body = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>
            <u:GetPositionInfoResponse xmlns:u="$av"><Track>1</Track><TrackDuration>0:04:10</TrackDuration>
            <TrackMetaData>&lt;DIDL-Lite&gt;&lt;/DIDL-Lite&gt;</TrackMetaData><RelTime>0:01:02.500</RelTime><AbsTime>NOT_IMPLEMENTED</AbsTime>
            </u:GetPositionInfoResponse></s:Body></s:Envelope>"""
        assertEquals("0:01:02.500", Soap.value(body, "RelTime"))
        assertEquals("0:04:10", Soap.value(body, "TrackDuration"))
        assertEquals("<DIDL-Lite></DIDL-Lite>", Soap.value(body, "TrackMetaData"))
        assertNull(Soap.value(body, "CurrentTransportState"))
        assertNull(Soap.fault(body))
    }

    @Test fun `empty element reads as empty`() {
        assertEquals("", Soap.value("<Envelope><Body><R><CurrentURI/></R></Body></Envelope>", "CurrentURI"))
    }

    @Test fun `faults give the upnp error`() {
        val f = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring>
            <detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>701</errorCode><errorDescription>Transition not available</errorDescription></UPnPError></detail>
            </s:Fault></s:Body></s:Envelope>"""
        assertEquals("Transition not available (701)", Soap.fault(f))
        assertEquals("UPnPError", Soap.fault("<s:Envelope><s:Body><s:Fault><faultstring>UPnPError</faultstring></s:Fault></s:Body></s:Envelope>"))
    }
}

class DidlTest {
    @Test fun `metadata is escaped and complete`() {
        val d = Didl.build(
            DidlItem(
                title = "Harbour Lights & <Live>", url = "http://10.0.0.4:4000/t/v/7.mkv", mime = "video/x-matroska",
                durationMs = 4_360_250, size = 2_147_483_648,
            ),
        )
        assertTrue(d.startsWith("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""))
        assertTrue("<dc:title>Harbour Lights &amp; &lt;Live&gt;</dc:title>" in d)
        assertTrue("<upnp:class>object.item.videoItem</upnp:class>" in d)
        assertTrue("protocolInfo=\"http-get:*:video/x-matroska:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\"" in d)
        assertTrue("duration=\"1:12:40.250\"" in d)
        assertTrue("size=\"2147483648\"" in d)
        assertTrue(d.endsWith(">http://10.0.0.4:4000/t/v/7.mkv</res></item></DIDL-Lite>"))
        assertFalse("sec:" in d)
        assertFalse("pv:" in d)
    }

    @Test fun `optional parts are left out`() {
        val d = Didl.build(DidlItem("", "http://h/s.mp4", "video/mp4", 0, 0))
        assertTrue("<dc:title>Video</dc:title>" in d)
        assertFalse("duration=" in d)
        assertFalse("size=" in d)
        assertFalse("CaptionInfo" in d)
    }

    @Test fun `subtitles go along every way TVs read them`() {
        val d = Didl.build(DidlItem("Film", "http://h:1/t/v/1.mp4", "video/mp4", 1000, 10, subtitleUrl = "http://h:1/t/s/1.srt", subtitleType = "srt"))
        assertTrue("xmlns:sec=\"http://www.sec.co.kr/\"" in d)
        assertTrue("xmlns:pv=\"http://www.pv.com/pvns/\"" in d)
        assertTrue("<sec:CaptionInfoEx sec:type=\"srt\">http://h:1/t/s/1.srt</sec:CaptionInfoEx>" in d)
        assertTrue("<sec:CaptionInfo sec:type=\"srt\">http://h:1/t/s/1.srt</sec:CaptionInfo>" in d)
        assertTrue("pv:subtitleFileUri=\"http://h:1/t/s/1.srt\" pv:subtitleFileType=\"srt\"" in d)
        assertTrue("<res protocolInfo=\"http-get:*:text/srt:*\">http://h:1/t/s/1.srt</res>" in d)
        // The video's own res comes first: renderers play the first res they can.
        assertTrue(d.indexOf("video/mp4") < d.indexOf("text/srt"))
    }

    @Test fun `vtt subtitles say so`() {
        val d = Didl.build(DidlItem("Film", "http://h/v.mp4", "video/mp4", 0, 0, subtitleUrl = "http://h/s.vtt", subtitleType = "vtt"))
        assertTrue("http-get:*:text/vtt:*" in d)
        assertEquals("vtt", Didl.subtitleType("file:///x/Film.en.VTT"))
        assertEquals("srt", Didl.subtitleType("content://media/external/file/12"))
        assertEquals("ass", Didl.subtitleType("nas://loc/Films/a.ass"))
    }

    @Test fun `escaped metadata survives a soap round trip`() {
        val d = Didl.build(DidlItem("A & B", "http://h/s.mp4?x=1&y=2", "video/mp4", 1000, 10, "http://h/s.srt?a=1&b=2"))
        val env = Soap.setUri("urn:schemas-upnp-org:service:AVTransport:1", "http://h/s.mp4", d)
        assertEquals(d, Soap.value(env, "CurrentURIMetaData"))
    }

    @Test fun `mime types TVs know`() {
        assertEquals("video/x-matroska", Didl.mime("video/x-mkv", "a.mkv"))
        assertEquals("video/x-msvideo", Didl.mime("video/avi", "a.avi"))
        assertEquals("video/mp4", Didl.mime("video/mp4", "a.mp4"))
        assertEquals("video/x-matroska", Didl.mime(null, "Film 01.MKV"))
        assertEquals("video/mp2t", Didl.mime("application/octet-stream", "rec.ts"))
        assertEquals("application/vnd.apple.mpegurl", Didl.mime("application/x-mpegURL", "live"))
        assertEquals("video/mp4", Didl.mime("", "noext"))
        assertEquals("mkv", Didl.extension("video/x-matroska"))
        assertEquals("mp4", Didl.extension("video/mp4"))
    }
}

class RendererLabelTest {
    private fun r(name: String, maker: String, model: String, dlna: Boolean = true) = Renderer(
        "uuid:1", name, maker, model, "10.0.0.2", "http://10.0.0.2/d.xml", UpnpService("t", "http://10.0.0.2/c"), null, dlna,
    )

    @Test fun `kind reads like the canvas`() {
        assertEquals("Samsung · DLNA", r("Living room TV", "Samsung Electronics", "UE55").kindLabel)
        assertEquals("Kodi · DLNA", r("Bedroom projector", "XBMC Foundation", "Kodi").kindLabel)
        assertEquals("Android TV · DLNA", r("Study monitor box", "Google", "Android TV").kindLabel)
        assertEquals("LG · UPnP", r("Lounge", "LG Electronics.", "webOS TV", dlna = false).kindLabel)
        assertEquals("DLNA", r("Box", "", "").kindLabel)
    }
}

class UpnpTimeTest {
    @Test fun parses() {
        assertEquals(192_000L, UpnpTime.parse("0:03:12"))
        assertEquals(192_000L, UpnpTime.parse("00:03:12"))
        assertEquals(192_500L, UpnpTime.parse("0:03:12.5"))
        assertEquals(192_250L, UpnpTime.parse("0:03:12.250"))
        assertEquals(192_123L, UpnpTime.parse("0:03:12.123456"))
        assertEquals(1_500L, UpnpTime.parse("0:00:01.1/2"))
        assertEquals(3_723_000L, UpnpTime.parse("1:02:03"))
        assertEquals(37_230_000L, UpnpTime.parse("10:20:30"))
        assertEquals(192_000L, UpnpTime.parse("3:12"))
        assertEquals(-5_000L, UpnpTime.parse("-0:00:05"))
        assertEquals(192_000L, UpnpTime.parse(" 0:03:12 "))
    }

    @Test fun `unreadable times are null`() {
        assertNull(UpnpTime.parse(null))
        assertNull(UpnpTime.parse(""))
        assertNull(UpnpTime.parse("NOT_IMPLEMENTED"))
        assertNull(UpnpTime.parse("0:61:00"))
        assertNull(UpnpTime.parse("0:00:75"))
        assertNull(UpnpTime.parse("12"))
        assertNull(UpnpTime.parse("a:b:c"))
        assertNull(UpnpTime.parse("0:00:01.3/2"))
        assertNull(UpnpTime.parse("1:2:3:4"))
    }

    @Test fun formats() {
        assertEquals("00:00:00", UpnpTime.format(0))
        assertEquals("00:00:00", UpnpTime.format(-40))
        assertEquals("00:03:12", UpnpTime.format(192_999))
        assertEquals("01:02:03", UpnpTime.format(3_723_000))
        assertEquals("0:03:12.250", UpnpTime.formatDuration(192_250))
        assertEquals("1:00:00.000", UpnpTime.formatDuration(3_600_000))
        assertEquals(192_000L, UpnpTime.parse(UpnpTime.format(192_000)))
    }
}

class XmlTextTest {
    @Test fun `unescapes entities and cdata`() {
        assertEquals("a & b < c > \"d\" 'e'", XmlText.unescape("a &amp; b &lt; c &gt; &quot;d&quot; &apos;e&apos;"))
        assertEquals("é€", XmlText.unescape("&#233;&#x20AC;"))
        assertEquals("<b>raw</b>", XmlText.unescape("<![CDATA[<b>raw</b>]]>"))
        assertEquals("&unknown;", XmlText.unescape("&unknown;"))
        assertEquals("&amp;", XmlText.unescape("&amp;amp;"))
    }

    @Test fun `escape drops control characters`() {
        assertEquals("a b", XmlText.escape("a\u0001b"))
        assertEquals("&lt;&amp;&gt;", XmlText.escape("<&>"))
    }
}

class TransportWatchTest {
    @Test fun `stop at the end is an ending`() {
        val w = TransportWatch()
        w.commandedPlay()
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("TRANSITIONING", 0, 0))
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("PLAYING", 1_000, 200_000))
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("PLAYING", 195_000, 200_000))
        // Many renderers reset the position to 0 on stop: the last one seen counts.
        assertEquals(TransportWatch.Verdict.ENDED, w.onPoll("STOPPED", 0, 0))
        // Only once.
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("STOPPED", 0, 0))
    }

    @Test fun `stop before it ever played is not an ending`() {
        val w = TransportWatch()
        w.commandedPlay()
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("STOPPED", 0, 0))
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("NO_MEDIA_PRESENT", 0, 0))
        assertTrue(w.expectPlaying)
    }

    @Test fun `stop from the device remote in the middle`() {
        val w = TransportWatch()
        w.commandedPlay()
        w.onPoll("PLAYING", 60_000, 200_000)
        assertEquals(TransportWatch.Verdict.STOPPED_BY_DEVICE, w.onPoll("STOPPED", 60_500, 200_000))
    }

    @Test fun `unknown length counts as the end`() {
        val w = TransportWatch()
        w.commandedPlay()
        w.onPoll("PLAYING", 5_000, null)
        assertEquals(TransportWatch.Verdict.ENDED, w.onPoll("NO_MEDIA_PRESENT", null, null))
    }

    @Test fun `our own pause and stop are not endings`() {
        val w = TransportWatch()
        w.commandedPlay()
        w.onPoll("PLAYING", 199_000, 200_000)
        w.commandedHalt()
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("STOPPED", 199_000, 200_000))
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("PAUSED_PLAYBACK", 199_000, 200_000))
    }

    @Test fun `a new video needs to be seen playing again`() {
        val w = TransportWatch()
        w.commandedPlay()
        w.onPoll("PLAYING", 199_000, 200_000)
        w.commandedPlay()
        assertEquals(TransportWatch.Verdict.NOTHING, w.onPoll("STOPPED", 0, 0))
        w.onPoll("playing", 2_000, 180_000)
        assertEquals(TransportWatch.Verdict.STOPPED_BY_DEVICE, w.onPoll("STOPPED", 2_000, 180_000))
    }
}

class RangesTest {
    @Test fun ranges() {
        assertEquals(Ranges.Result.Full, Ranges.parse(null, 100))
        assertEquals(Ranges.Result.Part(0, 99), Ranges.parse("bytes=0-", 100))
        assertEquals(Ranges.Result.Part(10, 19), Ranges.parse("bytes=10-19", 100))
        assertEquals(Ranges.Result.Part(90, 99), Ranges.parse("bytes=90-500", 100))
        assertEquals(Ranges.Result.Part(80, 99), Ranges.parse("bytes=-20", 100))
        assertEquals(Ranges.Result.Part(0, 99), Ranges.parse("bytes=-500", 100))
        assertEquals(Ranges.Result.Unsatisfiable, Ranges.parse("bytes=100-", 100))
        assertEquals(Ranges.Result.Unsatisfiable, Ranges.parse("bytes=20-10", 100))
        assertEquals(Ranges.Result.Full, Ranges.parse("bytes=0-1,5-6", 100))
        assertEquals(Ranges.Result.Full, Ranges.parse("items=0-1", 100))
        assertEquals(Ranges.Result.Full, Ranges.parse("bytes=0-", 0))
        assertEquals(10L, (Ranges.parse("bytes=10-19", 100) as Ranges.Result.Part).length)
    }
}
