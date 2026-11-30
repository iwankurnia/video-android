package com.iwankurnia.video.feature.network.dlna

import com.iwankurnia.video.feature.network.browse.VideoFiles
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.StringReader
import java.net.URL
import java.util.Locale

/*
 * UPnP / DLNA media servers as plain functions, so the JVM tests can hold them to account: SSDP
 * search messages and replies, device descriptions, ContentDirectory Browse calls and DIDL-Lite
 * results. No Android types in this file (the DIDL parser takes any XmlPullParser).
 */

/** A reply to an M-SEARCH (or an alive NOTIFY), headers keyed in lower case. */
data class SsdpReply(val location: String, val st: String, val usn: String, val server: String)

object Ssdp {
    const val ADDRESS = "239.255.255.250"
    const val PORT = 1900
    const val MEDIA_SERVER = "urn:schemas-upnp-org:device:MediaServer:1"
    const val CONTENT_DIRECTORY = "urn:schemas-upnp-org:service:ContentDirectory:1"

    fun search(st: String = MEDIA_SERVER, mx: Int = 2): String =
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: $ADDRESS:$PORT\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: $mx\r\n" +
            "ST: $st\r\n" +
            "USER-AGENT: Android UPnP/1.1 Video/1.0\r\n" +
            "\r\n"

    /** Header map (lower-case names) of an HTTP-over-UDP message; the first line under "". */
    fun headers(message: String): Map<String, String> {
        val lines = message.split("\r\n", "\n")
        val out = LinkedHashMap<String, String>()
        out[""] = lines.firstOrNull()?.trim().orEmpty()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
            if (name !in out) out[name] = line.substring(colon + 1).trim()
        }
        return out
    }

    /**
     * A search reply ("HTTP/1.1 200 OK") or an alive NOTIFY with a LOCATION for a media server
     * (its device type or its ContentDirectory service), else null.
     */
    fun parse(message: String): SsdpReply? {
        val h = headers(message)
        val first = h[""].orEmpty().uppercase(Locale.ROOT)
        val isReply = first.startsWith("HTTP/") && first.split(' ').getOrNull(1) == "200"
        val isAlive = first.startsWith("NOTIFY") && h["nts"].equals("ssdp:alive", ignoreCase = true)
        if (!isReply && !isAlive) return null
        val location = h["location"]?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) } ?: return null
        val st = (if (isReply) h["st"] else h["nt"]).orEmpty()
        val wanted = st.contains(":device:MediaServer:", ignoreCase = true) || st.contains(":service:ContentDirectory:", ignoreCase = true)
        if (!wanted) return null
        return SsdpReply(location, st, h["usn"].orEmpty(), h["server"].orEmpty())
    }
}

/** Lenient XML picking: enough for device descriptions and SOAP replies from home servers. */
object XmlText {
    private val prefix = Regex("<(/?)[A-Za-z_][\\w.-]*:")

    /** Drops namespace prefixes from tag names: `<s:Body>` -> `<Body>`. Attributes keep theirs. */
    fun stripPrefixes(xml: String): String = xml.replace(prefix, "<$1")

    /** Inner text of the first `<tag>` (unescaped, trimmed); "" for `<tag/>`; null when absent. */
    fun first(xml: String, tag: String): String? {
        val t = Regex.escape(tag)
        val m = Regex("<$t(\\s[^>]*)?>(.*?)</$t\\s*>", RegexOption.DOT_MATCHES_ALL).find(xml)
        if (m != null) return unescape(m.groupValues[2]).trim()
        return if (Regex("<$t(\\s[^>]*)?/>").containsMatchIn(xml)) "" else null
    }

    /** Raw inner XML of every `<tag>` block, in order (not nested in itself). */
    fun blocks(xml: String, tag: String): List<String> {
        val t = Regex.escape(tag)
        return Regex("<$t(\\s[^>]*)?>(.*?)</$t\\s*>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.groupValues[2] }.toList()
    }

    fun escape(s: String): String = buildString(s.length + 16) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> if (c < ' ' && c != '\t' && c != '\n' && c != '\r') append(' ') else append(c)
        }
    }

    fun unescape(raw: String): String {
        var s = raw
        if (s.contains("<![CDATA[")) s = s.replace(Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL)) { it.groupValues[1] }
        if ('&' !in s) return s
        return Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);").replace(s) { m ->
            when (val e = m.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> {
                    val code = if (e.startsWith("#x")) e.substring(2).toIntOrNull(16) else e.substring(1).toIntOrNull()
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
                }
            }
        }
    }
}

/** A DLNA/UPnP media server with a ContentDirectory to browse. */
data class MediaServer(
    /** UDN ("uuid:..."), or the description URL when the device has none. */
    val udn: String,
    val name: String,
    val manufacturer: String,
    val model: String,
    val host: String,
    val location: String,
    /** ContentDirectory service type (version included) and its absolute control URL. */
    val serviceType: String,
    val controlUrl: String,
) {
    /** "DLNA media server · Synology". */
    val kindLabel: String
        get() = listOfNotNull("DLNA media server", manufacturer.takeIf { it.isNotBlank() } ?: model.takeIf { it.isNotBlank() }).joinToString(" · ")
}

object ServerDescription {
    const val CONTENT_DIRECTORY = "urn:schemas-upnp-org:service:ContentDirectory"

    /** The media server described by [xml] (fetched from [location]), or null when it has no ContentDirectory. */
    fun parse(xml: String, location: String): MediaServer? {
        val doc = XmlText.stripPrefixes(xml)
        val base = XmlText.first(doc, "URLBase")?.takeIf { it.isNotBlank() } ?: location
        val cd = XmlText.blocks(doc, "service").firstNotNullOfOrNull { block ->
            val type = XmlText.first(block, "serviceType") ?: return@firstNotNullOfOrNull null
            if (!type.startsWith(CONTENT_DIRECTORY)) return@firstNotNullOfOrNull null
            val control = XmlText.first(block, "controlURL") ?: return@firstNotNullOfOrNull null
            resolve(base, control)?.let { type to it }
        } ?: return null
        // The server's own device when it is embedded in another: name and UDN follow its deviceType.
        val serverAt = Regex("<deviceType>[^<]*MediaServer[^<]*</deviceType>").find(doc)?.range?.first
        val deviceXml = if (serverAt != null) doc.substring(serverAt) else doc
        val host = runCatching { URL(location).host }.getOrDefault("")
        val name = XmlText.first(deviceXml, "friendlyName")?.takeIf { it.isNotBlank() }
            ?: XmlText.first(deviceXml, "modelName")?.takeIf { it.isNotBlank() }
            ?: host
        return MediaServer(
            udn = XmlText.first(deviceXml, "UDN")?.takeIf { it.isNotBlank() } ?: location,
            name = name,
            manufacturer = XmlText.first(deviceXml, "manufacturer").orEmpty(),
            model = XmlText.first(deviceXml, "modelName").orEmpty(),
            host = host,
            location = location,
            serviceType = cd.first,
            controlUrl = cd.second,
        )
    }

    fun resolve(base: String, url: String): String? = runCatching {
        val u = url.trim()
        if (u.startsWith("http://", true) || u.startsWith("https://", true)) u else URL(URL(base), u).toString()
    }.getOrNull()
}

/** ContentDirectory Browse: the SOAP call and its reply. */
object ContentDirectory {
    const val ROOT = "0"
    const val PAGE = 200

    fun browse(serviceType: String, objectId: String, start: Int, count: Int = PAGE): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
        append("<s:Body><u:Browse xmlns:u=\"").append(XmlText.escape(serviceType)).append("\">")
        append("<ObjectID>").append(XmlText.escape(objectId)).append("</ObjectID>")
        append("<BrowseFlag>BrowseDirectChildren</BrowseFlag>")
        append("<Filter>*</Filter>")
        append("<StartingIndex>").append(start).append("</StartingIndex>")
        append("<RequestedCount>").append(count).append("</RequestedCount>")
        append("<SortCriteria></SortCriteria>")
        append("</u:Browse></s:Body></s:Envelope>")
    }

    fun actionHeader(serviceType: String): String = "\"$serviceType#Browse\""

    /** One page of a Browse reply. */
    data class Page(val didl: String, val returned: Int, val total: Int)

    /** The page in a SOAP reply, or null for a fault or nonsense. */
    fun parseReply(body: String): Page? {
        val doc = XmlText.stripPrefixes(body)
        if (doc.contains("<Fault")) return null
        val result = XmlText.first(doc, "Result") ?: return null
        return Page(
            didl = result,
            returned = XmlText.first(doc, "NumberReturned")?.toIntOrNull() ?: -1,
            total = XmlText.first(doc, "TotalMatches")?.toIntOrNull() ?: -1,
        )
    }

    /** "Server said: No such object (701)" from a fault, else null. */
    fun fault(body: String): String? {
        val doc = XmlText.stripPrefixes(body)
        if (!doc.contains("<Fault")) return null
        val code = XmlText.first(doc, "errorCode")
        val desc = XmlText.first(doc, "errorDescription")?.takeIf { it.isNotBlank() } ?: XmlText.first(doc, "faultstring") ?: "Server error"
        return if (code.isNullOrBlank()) desc else "$desc ($code)"
    }

    /** Whether to ask for another page after [got] items of [total] (-1 = unknown) with the last page holding [lastReturned]. */
    fun more(got: Int, total: Int, lastReturned: Int, limit: Int = 5000): Boolean = when {
        got >= limit -> false
        lastReturned <= 0 -> false
        total >= 0 -> got < total
        else -> lastReturned >= PAGE
    }
}

/** One `<res>` of a DIDL item. */
data class DidlRes(
    val url: String,
    val protocolInfo: String,
    val durationMs: Long?,
    val size: Long?,
    val resolution: String?,
) {
    /** The third field of protocolInfo ("http-get:*:video/mp4:DLNA..."), lower case. */
    val mime: String get() = protocolInfo.split(':').getOrNull(2)?.lowercase(Locale.ROOT)?.trim().orEmpty()
    val isVideo: Boolean get() = mime.startsWith("video/")
    val isHttp: Boolean get() = url.startsWith("http://", true) || url.startsWith("https://", true)
}

data class DidlContainer(val id: String, val parentId: String, val title: String, val childCount: Int?, val upnpClass: String)

data class DidlItem(
    val id: String,
    val parentId: String,
    val title: String,
    val upnpClass: String,
    val res: List<DidlRes>,
    val albumArt: String?,
    /** Subtitle URLs: `sec:CaptionInfoEx` / `sec:CaptionInfo` and subtitle-typed `res`. */
    val captions: List<String>,
) {
    /** The resource to play: the first video one with an http URL (the original, on most servers). */
    val video: DidlRes?
        get() = res.firstOrNull { it.isHttp && it.isVideo }
            ?: res.firstOrNull { it.isHttp && upnpClass.startsWith("object.item.videoItem") && VideoFiles.subtitleExtensionFor(it.mime) == null && !it.mime.startsWith("image/") && !it.mime.startsWith("audio/") }

    val isVideo: Boolean get() = video != null
}

data class DidlResult(val containers: List<DidlContainer>, val items: List<DidlItem>)

/** DIDL-Lite results, namespace-aware (`dc:title`, `upnp:class`…), lenient about missing bits. */
object Didl {
    /**
     * Parses namespace-aware first; a server that uses a prefix it never declared (it happens with
     * `sec:` and `dlna:`) gets a second, prefix-blind pass instead of an error.
     */
    fun parse(xml: String, newParser: () -> XmlPullParser): DidlResult {
        if (xml.isBlank()) return DidlResult(emptyList(), emptyList())
        return try {
            parse(xml, newParser(), namespaces = true)
        } catch (e: XmlPullParserException) {
            parse(xml, newParser(), namespaces = false)
        } catch (e: RuntimeException) {
            // kxml (Android's parser) reports an undefined prefix as a plain RuntimeException.
            parse(xml, newParser(), namespaces = false)
        }
    }

    private fun parse(xml: String, parser: XmlPullParser, namespaces: Boolean): DidlResult {
        val containers = mutableListOf<DidlContainer>()
        val items = mutableListOf<DidlItem>()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, namespaces)
        parser.setInput(StringReader(xml))

        var inContainer = false
        var inItem = false
        var id = ""
        var parentId = ""
        var title = ""
        var cls = ""
        var childCount: Int? = null
        var art: String? = null
        val res = mutableListOf<DidlRes>()
        val captions = mutableListOf<String>()
        var resAttrs: Array<String?>? = null
        val text = StringBuilder()

        fun attr(name: String): String? {
            for (i in 0 until parser.attributeCount) if (parser.getAttributeName(i).substringAfter(':') == name) return parser.getAttributeValue(i)
            return null
        }

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    text.setLength(0)
                    when (val tag = parser.name.substringAfter(':')) {
                        "container", "item" -> if (!inContainer && !inItem) {
                            if (tag == "container") inContainer = true else inItem = true
                            id = attr("id").orEmpty()
                            parentId = attr("parentID").orEmpty()
                            childCount = attr("childCount")?.toIntOrNull()
                            title = ""; cls = ""; art = null
                            res.clear(); captions.clear()
                        }
                        "res" -> resAttrs = arrayOf(attr("protocolInfo"), attr("duration"), attr("size"), attr("resolution"))
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> parser.text?.let { text.append(it) }
                XmlPullParser.END_TAG -> {
                    val value = text.toString().trim()
                    if (inContainer || inItem) when (parser.name.substringAfter(':')) {
                        "title" -> if (title.isEmpty()) title = value
                        "class" -> if (cls.isEmpty()) cls = value
                        "albumArtURI" -> if (art == null && value.isNotBlank()) art = value
                        "CaptionInfoEx", "CaptionInfo" -> if (value.isNotBlank()) captions += value
                        "res" -> {
                            val a = resAttrs
                            if (a != null && value.isNotBlank()) {
                                val r = DidlRes(
                                    url = value,
                                    protocolInfo = a[0].orEmpty(),
                                    durationMs = UpnpTime.parse(a[1]),
                                    size = a[2]?.trim()?.toLongOrNull()?.takeIf { it > 0 },
                                    resolution = a[3]?.trim()?.takeIf { it.isNotEmpty() },
                                )
                                if (VideoFiles.subtitleExtensionFor(r.mime) != null) captions += r.url else res += r
                            }
                            resAttrs = null
                        }
                        "container" -> if (inContainer) {
                            inContainer = false
                            if (id.isNotEmpty()) containers += DidlContainer(id, parentId, title.ifBlank { "Folder" }, childCount, cls)
                        }
                        "item" -> if (inItem) {
                            inItem = false
                            if (id.isNotEmpty()) items += DidlItem(id, parentId, title.ifBlank { "Video" }, cls, res.toList(), art, captions.distinct())
                        }
                    }
                    text.setLength(0)
                }
            }
            event = parser.next()
        }
        return DidlResult(containers, items)
    }
}

/** UPnP times: "H+:MM:SS[.F+]" or "H+:MM:SS[.F0/F1]". */
object UpnpTime {
    /** Milliseconds, or null for "", "NOT_IMPLEMENTED" and anything unreadable. */
    fun parse(text: String?): Long? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        val parts = t.removePrefix("+").split(':')
        if (parts.size !in 2..3) return null
        val h = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0
        val m = parts[parts.size - 2].toLongOrNull() ?: return null
        val secPart = parts.last()
        val secText = secPart.substringBefore('.')
        val frac = if ('.' in secPart) secPart.substringAfter('.') else ""
        val sec = secText.toLongOrNull() ?: return null
        if (m >= 60 || sec >= 60 || h < 0 || m < 0 || sec < 0) return null
        val fracMs = when {
            frac.isEmpty() -> 0L
            '/' in frac -> {
                val a = frac.substringBefore('/').toLongOrNull() ?: return null
                val b = frac.substringAfter('/').toLongOrNull() ?: return null
                if (b <= 0 || a >= b) return null
                a * 1000 / b
            }
            frac.all { it.isDigit() } -> (frac + "00").take(3).toLong()
            else -> return null
        }
        return (h * 3600 + m * 60 + sec) * 1000 + fracMs
    }
}
