package com.iwankurnia.video.feature.streams

import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.SourceKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What a list in Streams is: an M3U list read from a link, the user's own stream links, or an M3U file on the phone. */
enum class ListKind { LIST, LINKS, FILE }

data class StreamList(
    val id: Long,
    val name: String,
    val kind: ListKind,
    /** The list's link (LIST) or the file's content:// uri (FILE); empty for LINKS. */
    val url: String,
    /** The TV guide link the user typed; empty = use the one the list names, if any. */
    val guideUrl: String,
    /** Guide link(s) named in the list's #EXTM3U line. */
    val listGuideUrl: String,
    val refreshDaily: Boolean,
    val addedAt: Long,
    val refreshedAt: Long,
    val guideAt: Long,
    /** Why the last refresh failed, or empty. */
    val error: String,
    val count: Int,
) {
    /** The guide to read: the user's, else the first the list names. */
    val effectiveGuide: String get() = guideUrl.ifBlank { listGuideUrl.split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty() }
}

data class Channel(
    val listId: Long,
    /** Place in the list, from 0. */
    val pos: Int,
    /** Stable within the list (M3uParser.channelKeys). */
    val key: String,
    val name: String,
    val url: String,
    val logo: String,
    val group: String,
    val number: Int?,
    val tvgId: String,
    val tvgName: String,
    /** The guide channel id this channel matched (lower-cased), or empty. */
    val guideId: String,
    val headers: Map<String, String>,
    /** The list's #EXTINF duration in seconds; -1 (or 0) for a live channel or when unknown. */
    val durationSec: Int = -1,
) {
    /** A link the user added on its own ("One link"), not a channel read from a list. */
    val isOneLink: Boolean get() = key.startsWith(ChannelItems.LINK_KEY_PREFIX)

    /** Live (no seeking, speed or resume) unless the list gives a length or the link is a plain file. */
    val isLive: Boolean get() = ChannelItems.isLive(url, durationSec, isOneLink)

    /** The number shown on the row: tvg-chno, else its place in the list. */
    val shownNumber: Int get() = number ?: (pos + 1)
}

/** What is on now: the programme's title and when it ends. */
data class NowOn(val title: String, val untilMs: Long)

/** When lists and guides are read again. Kept apart so it can be tested. */
object RefreshRules {
    const val DAY_MS = 24L * 3600 * 1000
    const val GUIDE_MS = 12L * 3600 * 1000

    /** A list read from a link or a file, with "Refresh the list every day" on, last read a day or more ago. */
    fun listDue(list: StreamList, now: Long): Boolean =
        list.kind != ListKind.LINKS && list.refreshDaily && (list.refreshedAt <= 0 || now - list.refreshedAt >= DAY_MS || now < list.refreshedAt)

    /** The guide only holds the next 24 hours: read it again after 12, whatever the list's own setting. */
    fun guideDue(list: StreamList, now: Long): Boolean =
        list.kind != ListKind.LINKS && list.effectiveGuide.isNotBlank() &&
            (list.guideAt <= 0 || now - list.guideAt >= GUIDE_MS || now < list.guideAt)

    /** "48 channels · refreshed today, 06:00" (the line under a list in Your lists). */
    fun note(list: StreamList, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val count = if (list.count == 1) "1 channel" else "${list.count} channels"
        val tail = when {
            list.kind == ListKind.LINKS -> "links, no refresh"
            list.error.isNotBlank() -> "couldn't refresh: ${list.error}"
            else -> refreshed(list.refreshedAt, now, zone)
        }
        return "$count · $tail"
    }

    fun refreshed(at: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        if (at <= 0) return "not read yet"
        if (now - at in 0 until 60_000) return "refreshed just now"
        val days = dayIndex(now, zone) - dayIndex(at, zone)
        val fmt = { p: String -> SimpleDateFormat(p, Locale.UK).apply { timeZone = zone }.format(Date(at)) }
        return when {
            days <= 0 -> "refreshed today, ${fmt("HH:mm")}"
            days == 1L -> "refreshed yesterday"
            days < 7 -> "refreshed $days days ago"
            else -> "refreshed ${fmt("d MMM")}"
        }
    }

    /** Days since the epoch in [zone] (so "today" and "yesterday" follow the phone's clock). */
    private fun dayIndex(ms: Long, zone: TimeZone): Long = Math.floorDiv(ms + zone.getOffset(ms), DAY_MS)
}

/** Channels as the player's PlayItems (contract in docs/IMPLEMENTING.md). */
object ChannelItems {
    fun key(listId: Long, channelKey: String) = "ch:$listId/$channelKey"

    /** Keys of the user's own links ("One link") start with this. */
    const val LINK_KEY_PREFIX = "link-"

    private val liveSchemes = setOf("rtsp", "rtsps", "rtmp", "rtmps", "rtp", "udp", "mms", "mmsh", "srt")
    private val fileExtensions = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "flv", "ts", "m2ts", "mts", "3gp", "mpg", "mpeg", "ogv")

    /**
     * Whether a channel is live. A list entry is live when its #EXTINF duration is 0 or less (the
     * usual -1). A "One link" entry is decided by the link: a stream (.m3u8, .mpd, rtsp://,
     * udp://…) is live, a plain file (.mp4, .mkv…) is not; anything else stays live.
     */
    fun isLive(url: String, durationSec: Int, oneLink: Boolean): Boolean {
        if (!oneLink) return durationSec <= 0
        val u = url.trim()
        val scheme = u.substringBefore("://", "").lowercase()
        if (scheme in liveSchemes) return true
        val path = u.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', "")
        val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return ext !in fileExtensions
    }

    /** "ch:3/bbc.one" → (3, "bbc.one"). */
    fun parseKey(key: String): Pair<Long, String>? {
        if (!key.startsWith("ch:")) return null
        val rest = key.substring(3)
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val id = rest.substring(0, slash).toLongOrNull() ?: return null
        return id to rest.substring(slash + 1)
    }

    fun toPlayItem(ch: Channel, listName: String, now: String?): PlayItem = PlayItem(
        key = key(ch.listId, ch.key),
        uri = ch.url,
        title = ch.name,
        subtitle = if (now.isNullOrBlank()) listName else "$listName · Now: $now",
        source = SourceKind.STREAM,
        durationMs = if (!ch.isLive && ch.durationSec > 0) ch.durationSec * 1000L else 0L,
        isLive = ch.isLive,
        mime = mimeFor(ch.url),
        headers = ch.headers,
        folderLabel = if (ch.group.isBlank()) listName else "$listName · ${ch.group}",
    )

    fun toPlayItems(channels: List<Channel>, listNames: Map<Long, String>, now: (Channel) -> String?): List<PlayItem> =
        channels.map { toPlayItem(it, listNames[it.listId].orEmpty(), now(it)) }

    /** A hint for the player when the link says what it is; null lets the player work it out. */
    fun mimeFor(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.startsWith("rtsp://") || path.startsWith("rtsps://") -> null
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> "application/x-mpegURL"
            path.endsWith(".mpd") -> "application/dash+xml"
            path.endsWith(".ism/manifest") || path.endsWith(".isml/manifest") -> "application/vnd.ms-sstr+xml"
            else -> null
        }
    }
}

/** Checks for the Add to Streams sheet. Messages are shown as they are. */
object AddRules {
    private val linkSchemes = setOf("http", "https", "rtsp", "rtsps")

    /** The first problem with what was typed, or null when it can be added. */
    fun problem(kind: ListKind, url: String, guide: String, hasFile: Boolean): String? {
        val u = url.trim()
        val scheme = u.substringBefore("://", "").lowercase()
        when (kind) {
            ListKind.LIST -> {
                if (u.isEmpty()) return "Add the link to the list."
                if (scheme != "http" && scheme != "https") return "A list link starts with http:// or https://."
                if (u.substringAfter("://").substringBefore('/').isBlank()) return "That link has no server in it."
            }
            ListKind.LINKS -> {
                if (u.isEmpty()) return "Add the stream link."
                if (scheme !in linkSchemes) return "Video plays http, https and rtsp links."
                if (u.substringAfter("://").substringBefore('/').isBlank()) return "That link has no server in it."
            }
            ListKind.FILE -> if (!hasFile) return "Choose the M3U file."
        }
        val g = guide.trim()
        if (kind != ListKind.LINKS && g.isNotEmpty() && !g.startsWith("http://", true) && !g.startsWith("https://", true)) {
            return "The TV guide link starts with http:// or https://."
        }
        return null
    }

    /** The name to use when the Name field is left empty. */
    fun defaultName(kind: ListKind, url: String, fileName: String?): String = when (kind) {
        ListKind.FILE -> fileName?.substringBeforeLast('.')?.ifBlank { null } ?: "My list"
        ListKind.LINKS -> M3uParser.nameFromUrl(url.trim()).ifBlank { "Stream" }
        ListKind.LIST -> {
            val n = M3uParser.nameFromUrl(url.trim())
            val host = url.trim().substringAfter("://").substringBefore('/').substringBefore(':')
            if (n.isBlank() || n.equals("playlist", true) || n.equals("get", true) || n == host) host.ifBlank { "My list" } else n
        }
    }

    /** "Couldn't read that list: the server answered 404." */
    fun readError(reason: String) = "Couldn't read that list: $reason"
}

/** The circle that stands in for a missing logo: initials and a colour pair from the canvas. */
object LogoFallback {
    /** "Kota News 24" → "K24", "Laut Biru TV" → "LBT", "Arena Sport 1" → "AS1", "Garden" → "GAR". */
    fun initials(name: String): String {
        val words = name.split(Regex("[\\s_\\-.|/]+")).map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return "TV"
        if (words.size == 1) {
            val w = words[0]
            return if (w.all { it.isDigit() }) w.take(3) else w.take(3).uppercase()
        }
        val parts = words.map { w -> if (w.all { it.isDigit() }) w else w.first().uppercase() }
        val joined = parts.joinToString("")
        if (joined.length <= 3) return joined
        // Too long: keep the first initial and a trailing number, else the first three initials.
        val last = parts.last()
        return if (last.all { it.isDigit() }) (parts.first() + last).take(4) else parts.take(3).joinToString("")
    }

    /** Background and text colours (ARGB) from the Streams board. */
    val PAIRS: List<Pair<Long, Long>> = listOf(
        0xFFFFD46B to 0xFF3A2A00,
        0xFF9FD0FF to 0xFF062E4F,
        0xFFFF8A5C to 0xFF3D1200,
        0xFF7ACB72 to 0xFF0E3A10,
        0xFFD6C2FF to 0xFF2A1A55,
        0xFFFFB3CF to 0xFF4A1430,
        0xFFC9CFD3 to 0xFF1C1F21,
    )

    fun pair(name: String): Pair<Long, Long> = PAIRS[Math.floorMod(name.trim().lowercase().hashCode(), PAIRS.size)]
}
