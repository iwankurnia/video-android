package com.iwankurnia.video.feature.streams

import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/** One programme on one guide channel (ids lower-cased). */
data class Programme(val channel: String, val startMs: Long, val stopMs: Long, val title: String)

data class XmltvGuide(
    /** Programmes inside the window, sorted by channel then start. */
    val programmes: List<Programme>,
    /** Lower-cased display name → lower-cased channel id, for lists without tvg-id. */
    val names: Map<String, String>,
)

/**
 * XMLTV guides, read as a stream (they run to tens of megabytes) with an [XmlPullParser]: only the
 * programmes of the wanted channels that are on between now and the next 24 hours are kept. A file
 * cut short keeps what was read before the break.
 */
object Xmltv {
    const val WINDOW_MS = 24L * 3600 * 1000

    /**
     * [wantedIds] / [wantedNames] (lower-cased) limit the channels kept; both null keeps every
     * channel. A display name in [wantedNames] brings its channel's id in.
     */
    fun parse(
        input: InputStream,
        parser: XmlPullParser,
        now: Long,
        wantedIds: Set<String>? = null,
        wantedNames: Set<String>? = null,
        windowMs: Long = WINDOW_MS,
    ): XmltvGuide {
        val names = HashMap<String, String>()
        val byName = HashSet<String>()
        val raw = ArrayList<RawProgramme>()
        val all = wantedIds == null && wantedNames == null
        fun wanted(id: String) = all || (wantedIds?.contains(id) == true) || id in byName

        runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        parser.setInput(unzipIfNeeded(input), null)
        var channelId: String? = null
        var prog: RawProgramme? = null
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "channel" -> channelId = parser.getAttributeValue(null, "id")?.trim()?.lowercase()
                        "display-name" -> {
                            val id = channelId
                            val text = parser.nextText().trim().lowercase()
                            if (id != null && text.isNotEmpty()) {
                                names.putIfAbsent(text, id)
                                if (wantedNames?.contains(text) == true) byName += id
                            }
                        }
                        "programme" -> {
                            val ch = parser.getAttributeValue(null, "channel")?.trim()?.lowercase()
                            val start = parser.getAttributeValue(null, "start")?.let(::parseTime)
                            prog = if (ch != null && start != null && wanted(ch)) {
                                RawProgramme(ch, start, parser.getAttributeValue(null, "stop")?.let(::parseTime))
                            } else null
                        }
                        "title" -> {
                            val p = prog
                            if (p != null && p.title.isEmpty()) p.title = parser.nextText().trim()
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    when (parser.name) {
                        "channel" -> channelId = null
                        "programme" -> { prog?.let { raw += it }; prog = null }
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
            // Truncated or broken: keep what was read.
        }
        return XmltvGuide(window(raw, now, windowMs), names)
    }

    private class RawProgramme(val channel: String, val start: Long, val stop: Long?) { var title: String = "" }

    /** Fills a missing stop with the next start (or one hour), keeps what is on in [now, now + window). */
    private fun window(raw: List<RawProgramme>, now: Long, windowMs: Long): List<Programme> {
        val out = ArrayList<Programme>()
        raw.groupBy { it.channel }.toSortedMap().forEach { (ch, list) ->
            val sorted = list.sortedBy { it.start }
            sorted.forEachIndexed { i, p ->
                val stop = p.stop?.takeIf { it > p.start }
                    ?: sorted.getOrNull(i + 1)?.start?.takeIf { it > p.start }
                    ?: (p.start + 3600_000)
                if (stop > now && p.start < now + windowMs && p.title.isNotEmpty()) out += Programme(ch, p.start, stop, p.title)
            }
        }
        return out
    }

    /**
     * XMLTV times: "20261130183000 +0700", also without seconds/minutes or zone (UTC then), and
     * "+07:00". Null when unreadable.
     */
    fun parseTime(s: String): Long? {
        val t = s.trim()
        val digits = t.takeWhile { it.isDigit() }
        if (digits.length < 8) return null
        val padded = digits.padEnd(14, '0').take(14)
        val zone = t.drop(digits.length).trim()
        val offsetMin = if (zone.isEmpty() || zone.equals("Z", true) || zone.equals("UTC", true) || zone.equals("GMT", true)) 0 else {
            val m = Regex("^([+-])(\\d{2}):?(\\d{2})$").find(zone) ?: return null
            val sign = if (m.groupValues[1] == "-") -1 else 1
            sign * (m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt())
        }
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.isLenient = false
        return runCatching {
            cal.set(
                padded.substring(0, 4).toInt(), padded.substring(4, 6).toInt() - 1, padded.substring(6, 8).toInt(),
                padded.substring(8, 10).toInt(), padded.substring(10, 12).toInt(), padded.substring(12, 14).toInt(),
            )
            cal.timeInMillis - offsetMin * 60_000L
        }.getOrNull()
    }

    /** Gzip by its magic bytes (servers often send .xml.gz without saying so). */
    fun unzipIfNeeded(input: InputStream): InputStream {
        val b = if (input is BufferedInputStream) input else BufferedInputStream(input, 64 * 1024)
        b.mark(2)
        val one = b.read()
        val two = b.read()
        b.reset()
        return if (one == 0x1f && two == 0x8b) BufferedInputStream(GZIPInputStream(b, 64 * 1024), 64 * 1024) else b
    }

    /** What is on at [now] and what comes after it, from one channel's programmes sorted by start. */
    fun nowAndNext(programmes: List<Programme>, now: Long): Pair<Programme?, Programme?> {
        val current = programmes.firstOrNull { it.startMs <= now && now < it.stopMs }
        val next = programmes.firstOrNull { it.startMs >= (current?.stopMs ?: now) }
        return current to next
    }
}
