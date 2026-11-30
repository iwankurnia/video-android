package com.iwankurnia.video.feature.extras

import java.net.URL
import java.util.Locale

/*
 * UPnP / DLNA as plain functions, so the JVM tests can hold them to account: SSDP search
 * messages and replies, device descriptions, SOAP envelopes, DIDL-Lite metadata and the
 * HH:MM:SS times renderers speak. No Android types in this file.
 */

/** A reply to an M-SEARCH (or a NOTIFY), headers keyed in lower case. */
data class SsdpReply(val location: String, val st: String, val usn: String, val server: String)

object Ssdp {
    const val ADDRESS = "239.255.255.250"
    const val PORT = 1900
    const val MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"

    fun search(st: String = MEDIA_RENDERER, mx: Int = 2): String =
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
     * A search reply ("HTTP/1.1 200 OK") or an alive NOTIFY that has a LOCATION, else null.
     * [wantedSt] keeps only that search target (NT for a NOTIFY); null keeps everything.
     */
    fun parse(message: String, wantedSt: String? = MEDIA_RENDERER): SsdpReply? {
        val h = headers(message)
        val first = h[""].orEmpty().uppercase(Locale.ROOT)
        val isReply = first.startsWith("HTTP/") && first.split(' ').getOrNull(1) == "200"
        val isAlive = first.startsWith("NOTIFY") && h["nts"].equals("ssdp:alive", ignoreCase = true)
        if (!isReply && !isAlive) return null
        val location = h["location"]?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) } ?: return null
        val st = (if (isReply) h["st"] else h["nt"]).orEmpty()
        if (wantedSt != null && !st.equals(wantedSt, ignoreCase = true)) return null
        return SsdpReply(location, st, h["usn"].orEmpty(), h["server"].orEmpty())
    }
}

/** Lenient XML picking: enough for device descriptions and SOAP replies from cheap renderers. */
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

/** A service of a renderer: its type urn and absolute control URL. */
data class UpnpService(val type: String, val controlUrl: String)

/** A TV, projector or box that can play a URL (UPnP MediaRenderer with AVTransport). */
data class Renderer(
    /** UDN ("uuid:..."), or the description URL when the device has none. */
    val id: String,
    val name: String,
    val manufacturer: String,
    val model: String,
    val host: String,
    val location: String,
    val avTransport: UpnpService,
    val rendering: UpnpService?,
    /** Says it is a DLNA device (X_DLNADOC). */
    val dlna: Boolean,
) {
    /** A TV by its type, name or model; else a speaker. */
    val isTv: Boolean
        get() {
            val all = "$name $model".lowercase(Locale.ROOT)
            return Regex("\\btv\\b|television|bravia|webos|tizen|android tv|google tv|fire tv|roku|shield").containsMatchIn(all)
        }

    /** "Samsung · DLNA", "Kodi · DLNA", "UPnP" (the Play on list, as on the canvas). */
    val kindLabel: String get() = listOfNotNull(brand.takeIf { it.isNotBlank() }, if (dlna) "DLNA" else "UPnP").joinToString(" · ")

    /** The maker's short name: "Samsung Electronics" -> "Samsung"; Kodi says so in its model. */
    val brand: String
        get() {
            val all = "$name $model $manufacturer".lowercase(Locale.ROOT)
            return when {
                "kodi" in all -> "Kodi"
                "android tv" in all || "google tv" in all -> "Android TV"
                manufacturer.isNotBlank() -> manufacturer.trim().split(' ', ',').first().trimEnd('.')
                else -> model.trim()
            }
        }
}

object DeviceDescription {
    const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport"
    const val RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl"

    /** The renderer described by [xml] (fetched from [location]), or null when it can't play URLs. */
    fun parse(xml: String, location: String): Renderer? {
        val doc = XmlText.stripPrefixes(xml)
        val base = XmlText.first(doc, "URLBase")?.takeIf { it.isNotBlank() } ?: location
        val services = XmlText.blocks(doc, "service").mapNotNull { block ->
            val type = XmlText.first(block, "serviceType") ?: return@mapNotNull null
            val control = XmlText.first(block, "controlURL") ?: return@mapNotNull null
            UpnpService(type, resolve(base, control) ?: return@mapNotNull null)
        }
        val av = services.firstOrNull { it.type.startsWith(AV_TRANSPORT) } ?: return null
        val rc = services.firstOrNull { it.type.startsWith(RENDERING_CONTROL) }
        // The renderer's own device when it is embedded in another: its name and UDN follow its deviceType.
        val rendererAt = Regex("<deviceType>[^<]*MediaRenderer[^<]*</deviceType>").find(doc)?.range?.first
        val deviceXml = if (rendererAt != null) doc.substring(rendererAt) else doc
        val host = runCatching { URL(location).host }.getOrDefault("")
        val name = XmlText.first(deviceXml, "friendlyName")?.takeIf { it.isNotBlank() }
            ?: XmlText.first(deviceXml, "modelName")?.takeIf { it.isNotBlank() }
            ?: host
        return Renderer(
            id = XmlText.first(deviceXml, "UDN")?.takeIf { it.isNotBlank() } ?: location,
            name = name,
            manufacturer = XmlText.first(deviceXml, "manufacturer").orEmpty(),
            model = XmlText.first(deviceXml, "modelName").orEmpty(),
            host = host,
            location = location,
            avTransport = av,
            rendering = rc,
            dlna = doc.contains("X_DLNADOC"),
        )
    }

    fun resolve(base: String, url: String): String? = runCatching {
        val u = url.trim()
        if (u.startsWith("http://", true) || u.startsWith("https://", true)) u else URL(URL(base), u).toString()
    }.getOrNull()
}

/** SOAP calls to AVTransport and RenderingControl. */
object Soap {
    fun envelope(serviceType: String, action: String, args: List<Pair<String, String>>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
        append("<s:Body><u:").append(action).append(" xmlns:u=\"").append(XmlText.escape(serviceType)).append("\">")
        for ((k, v) in args) append('<').append(k).append('>').append(XmlText.escape(v)).append("</").append(k).append('>')
        append("</u:").append(action).append("></s:Body></s:Envelope>")
    }

    /** The SOAPACTION header value, quoted. */
    fun actionHeader(serviceType: String, action: String): String = "\"$serviceType#$action\""

    /** "Transition not available (701)" from a SOAP fault, or null when [body] is no fault. */
    fun fault(body: String): String? {
        val doc = XmlText.stripPrefixes(body)
        if (!doc.contains("<Fault", ignoreCase = false)) return null
        val code = XmlText.first(doc, "errorCode")
        val desc = XmlText.first(doc, "errorDescription")?.takeIf { it.isNotBlank() } ?: XmlText.first(doc, "faultstring") ?: "Device error"
        return if (code.isNullOrBlank()) desc else "$desc ($code)"
    }

    /** One value from an action's response ("RelTime", "CurrentTransportState"). */
    fun value(body: String, name: String): String? = XmlText.first(XmlText.stripPrefixes(body), name)

    // The calls this app makes. InstanceID is always 0.
    fun setUri(type: String, url: String, metadata: String) =
        envelope(type, "SetAVTransportURI", listOf("InstanceID" to "0", "CurrentURI" to url, "CurrentURIMetaData" to metadata))

    fun play(type: String) = envelope(type, "Play", listOf("InstanceID" to "0", "Speed" to "1"))
    fun pause(type: String) = envelope(type, "Pause", listOf("InstanceID" to "0"))
    fun stop(type: String) = envelope(type, "Stop", listOf("InstanceID" to "0"))
    fun seek(type: String, positionMs: Long) =
        envelope(type, "Seek", listOf("InstanceID" to "0", "Unit" to "REL_TIME", "Target" to UpnpTime.format(positionMs)))
    fun positionInfo(type: String) = envelope(type, "GetPositionInfo", listOf("InstanceID" to "0"))
    fun transportInfo(type: String) = envelope(type, "GetTransportInfo", listOf("InstanceID" to "0"))
    fun setVolume(type: String, percent: Int) =
        envelope(type, "SetVolume", listOf("InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to percent.coerceIn(0, 100).toString()))
    fun getVolume(type: String) = envelope(type, "GetVolume", listOf("InstanceID" to "0", "Channel" to "Master"))
}

/** UPnP times: "H+:MM:SS[.F+]" or "H+:MM:SS[.F0/F1]". */
object UpnpTime {
    /** "0:03:07" style is what renderers expect for REL_TIME targets; two-digit hours are safest. */
    fun format(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000)
        return String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    }

    /** DIDL `duration` attribute: "0:03:07.250". */
    fun formatDuration(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        val s = t / 1000
        return String.format(Locale.ROOT, "%d:%02d:%02d.%03d", s / 3600, (s / 60) % 60, s % 60, t % 1000)
    }

    /** Milliseconds, or null for "", "NOT_IMPLEMENTED" and anything unreadable. */
    fun parse(text: String?): Long? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        val negative = t.startsWith("-")
        val body = t.removePrefix("-").removePrefix("+")
        val parts = body.split(':')
        if (parts.size !in 2..3) return null
        val h = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0
        val m = parts[parts.size - 2].toLongOrNull() ?: return null
        val secPart = parts.last()
        val (secText, frac) = when {
            '.' in secPart -> secPart.substringBefore('.') to secPart.substringAfter('.')
            else -> secPart to ""
        }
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
        val ms = ((h * 3600 + m * 60 + sec) * 1000) + fracMs
        return if (negative) -ms else ms
    }
}

/** What a renderer is told about a video. */
data class DidlItem(
    val title: String,
    val url: String,
    val mime: String,
    val durationMs: Long,
    val size: Long,
    /** A subtitle file served beside the video, or null. */
    val subtitleUrl: String? = null,
    /** "srt" or "vtt" (what Samsung's sec:CaptionInfoEx calls the type). */
    val subtitleType: String = "srt",
)

object Didl {
    /** Plays from a URL with byte seeking (OP=01) and streaming transfer (FLAGS). */
    fun protocolInfo(mime: String): String =
        "http-get:*:$mime:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    /** The same, for HTTP headers on the served file (contentFeatures.dlna.org). */
    const val CONTENT_FEATURES = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    /**
     * DIDL-Lite for one video. A subtitle goes along three ways, since every TV maker reads a
     * different one: Samsung's sec:CaptionInfoEx (and sec:CaptionInfo), a second res with a text
     * mime (LG, Sony, Kodi) and pv:subtitleFileUri on the video's res (Panasonic and others).
     */
    fun build(item: DidlItem): String = buildString {
        val e = XmlText::escape
        val sub = item.subtitleUrl?.takeIf { it.isNotBlank() }
        val subMime = subtitleMime(item.subtitleType)
        append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
        append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" xmlns:dlna=\"urn:schemas-dlna-org:metadata-1-0/\"")
        if (sub != null) append(" xmlns:sec=\"http://www.sec.co.kr/\" xmlns:pv=\"http://www.pv.com/pvns/\"")
        append('>')
        append("<item id=\"1\" parentID=\"0\" restricted=\"1\">")
        append("<dc:title>").append(e(item.title.ifBlank { "Video" })).append("</dc:title>")
        append("<upnp:class>object.item.videoItem</upnp:class>")
        if (sub != null) {
            append("<sec:CaptionInfoEx sec:type=\"").append(e(item.subtitleType)).append("\">").append(e(sub)).append("</sec:CaptionInfoEx>")
            append("<sec:CaptionInfo sec:type=\"").append(e(item.subtitleType)).append("\">").append(e(sub)).append("</sec:CaptionInfo>")
        }
        append("<res protocolInfo=\"").append(e(protocolInfo(item.mime))).append('"')
        if (item.durationMs > 0) append(" duration=\"").append(UpnpTime.formatDuration(item.durationMs)).append('"')
        if (item.size > 0) append(" size=\"").append(item.size).append('"')
        if (sub != null) {
            append(" pv:subtitleFileUri=\"").append(e(sub)).append("\" pv:subtitleFileType=\"").append(e(item.subtitleType)).append('"')
        }
        append('>').append(e(item.url)).append("</res>")
        if (sub != null) {
            append("<res protocolInfo=\"http-get:*:").append(subMime).append(":*\">").append(e(sub)).append("</res>")
        }
        append("</item></DIDL-Lite>")
    }

    fun subtitleMime(type: String): String = when (type.lowercase(Locale.ROOT)) {
        "vtt" -> "text/vtt"
        "ass", "ssa" -> "text/x-ssa"
        "smi", "sami" -> "smi/caption"
        else -> "text/srt"
    }

    /** "srt" from a subtitle's file name or uri ("Film.en.SRT" -> "srt"); unknown -> "srt". */
    fun subtitleType(name: String): String {
        val ext = name.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (ext in setOf("srt", "vtt", "ass", "ssa", "smi")) ext else "srt"
    }

    /** A mime type TVs know, from the item's own or its file name. */
    fun mime(itemMime: String?, fileName: String): String {
        val m = itemMime.orEmpty().lowercase(Locale.ROOT).trim()
        if (m.startsWith("video/") && m != "video/*") {
            return when (m) {
                "video/mkv", "video/x-mkv" -> "video/x-matroska"
                "video/avi", "video/msvideo" -> "video/x-msvideo"
                "video/x-m4v" -> "video/mp4"
                "video/mp2ts", "video/m2ts" -> "video/mp2t"
                else -> m
            }
        }
        if (m == "application/x-mpegurl" || m == "application/vnd.apple.mpegurl" || m == "audio/x-mpegurl") return "application/vnd.apple.mpegurl"
        return when (fileName.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "ts", "m2ts", "mts" -> "video/mp2t"
            "mpg", "mpeg", "vob" -> "video/mpeg"
            "wmv", "asf" -> "video/x-ms-wmv"
            "3gp" -> "video/3gpp"
            "flv" -> "video/x-flv"
            "m3u8" -> "application/vnd.apple.mpegurl"
            else -> "video/mp4"
        }
    }

    fun extension(mime: String): String = when (mime) {
        "video/mp4" -> "mp4"
        "video/x-matroska" -> "mkv"
        "video/webm" -> "webm"
        "video/x-msvideo" -> "avi"
        "video/quicktime" -> "mov"
        "video/mp2t" -> "ts"
        "video/mpeg" -> "mpg"
        "video/x-ms-wmv" -> "wmv"
        "video/3gpp" -> "3gp"
        "video/x-flv" -> "flv"
        else -> "video"
    }
}

/**
 * Tells when a renderer has finished a video, from what it reports once a second.
 *
 * The video ended when the transport stops after it was seen playing, without our asking, close
 * to the end (or when the length is unknown). A stop far from the end (the TV's own remote) only
 * counts as paused.
 */
class TransportWatch(private val endMarginMs: Long = 10_000) {
    enum class Verdict { NOTHING, ENDED, STOPPED_BY_DEVICE }

    /** We asked it to play and expect it to play on. */
    var expectPlaying = false
        private set
    private var seenPlaying = false
    private var lastPosMs = 0L
    private var lastDurMs = 0L

    fun commandedPlay() {
        expectPlaying = true
        seenPlaying = false
    }

    /** After a pause or stop we sent: a stop is no longer an ending. */
    fun commandedHalt() {
        expectPlaying = false
    }

    fun onPoll(state: String, posMs: Long?, durMs: Long?): Verdict {
        val s = state.uppercase(Locale.ROOT)
        if (s == "PLAYING") {
            seenPlaying = true
            if (posMs != null && posMs > 0) lastPosMs = posMs
            if (durMs != null && durMs > 0) lastDurMs = durMs
            return Verdict.NOTHING
        }
        if (posMs != null && posMs > 0) lastPosMs = posMs
        if (durMs != null && durMs > 0) lastDurMs = durMs
        if (!expectPlaying || !seenPlaying) return Verdict.NOTHING
        if (s != "STOPPED" && s != "NO_MEDIA_PRESENT") return Verdict.NOTHING
        expectPlaying = false
        val nearEnd = lastDurMs <= 0 || lastPosMs >= lastDurMs - endMarginMs
        return if (nearEnd) Verdict.ENDED else Verdict.STOPPED_BY_DEVICE
    }
}

/** One byte range of a request ("bytes=100-", "bytes=100-199", "bytes=-500"). */
object Ranges {
    sealed interface Result {
        data object Full : Result
        data class Part(val start: Long, val end: Long) : Result {
            val length: Long get() = end - start + 1
        }
        data object Unsatisfiable : Result
    }

    fun parse(header: String?, length: Long): Result {
        val h = header?.trim() ?: return Result.Full
        if (!h.startsWith("bytes=") || ',' in h || length <= 0) return Result.Full
        val spec = h.removePrefix("bytes=").trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return Result.Full
        val a = spec.substring(0, dash).trim()
        val b = spec.substring(dash + 1).trim()
        return when {
            a.isEmpty() -> {
                val n = b.toLongOrNull() ?: return Result.Full
                if (n <= 0) Result.Unsatisfiable else Result.Part(maxOf(0, length - n), length - 1)
            }
            else -> {
                val start = a.toLongOrNull() ?: return Result.Full
                val end = if (b.isEmpty()) length - 1 else (b.toLongOrNull() ?: return Result.Full).coerceAtMost(length - 1)
                if (start >= length || start > end) Result.Unsatisfiable else Result.Part(start, end)
            }
        }
    }
}
