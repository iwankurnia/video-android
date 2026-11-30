package com.iwankurnia.video.feature.streams

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URLDecoder

/** One channel line of an M3U list, with what its #EXTINF and option lines said about it. */
data class M3uEntry(
    val name: String,
    val url: String,
    /** #EXTINF duration in seconds; -1 for live channels (the usual value) or when missing. */
    val durationSec: Int = -1,
    val tvgId: String = "",
    val tvgName: String = "",
    val logo: String = "",
    val group: String = "",
    /** tvg-chno, when the list numbers its channels. */
    val number: Int? = null,
    /** User-Agent, Referer, Origin… from #EXTVLCOPT, #KODIPROP, #EXTHTTP or a Kodi-style `url|Header=value`. */
    val headers: Map<String, String> = emptyMap(),
)

data class M3uPlaylist(
    val entries: List<M3uEntry>,
    /** Guide links from the #EXTM3U line (url-tvg, x-tvg-url, tvg-url), in order. */
    val guideUrls: List<String> = emptyList(),
    /** True when the text started with #EXTM3U. */
    val extended: Boolean = false,
    /**
     * True when the text is an HLS stream (an .m3u8 media or master playlist), not a channel list:
     * the link itself is then the one channel.
     */
    val isHlsStream: Boolean = false,
)

/**
 * Reads M3U and M3U8 channel lists the way IPTV players do. Forgiving by design: a BOM, CRLF or
 * lone CR line ends, unknown tags and lines that are not links are skipped, never fatal.
 */
object M3uParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
    private val attr = Regex("""([A-Za-z0-9_:.\-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s,"']+))""")
    private val hlsTags = listOf("#EXT-X-TARGETDURATION", "#EXT-X-STREAM-INF", "#EXT-X-MEDIA-SEQUENCE")

    /** Schemes a channel may use; anything else is a bad line. */
    val PLAYABLE = setOf("http", "https", "rtsp", "rtsps", "rtmp", "rtmps", "rtp", "udp", "mms", "mmsh", "srt")

    /** [baseUrl] resolves relative links (a list read from a URL); without it they are skipped. */
    fun parse(text: String, baseUrl: String? = null): M3uPlaylist {
        val body = text.removePrefix("﻿")
        val lines = body.split("\r\n", "\n", "\r")
        val first = lines.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val extended = first.startsWith("#EXTM3U", ignoreCase = true)
        if (lines.any { l -> hlsTags.any { l.trimStart().startsWith(it, ignoreCase = true) } }) {
            return M3uPlaylist(emptyList(), emptyList(), extended, isHlsStream = true)
        }

        val entries = ArrayList<M3uEntry>()
        val guides = ArrayList<String>()
        var info: Info? = null
        var stickyGroup = ""
        val headers = LinkedHashMap<String, String>()

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                val upper = line.uppercase()
                when {
                    upper.startsWith("#EXTM3U") -> {
                        val attrs = attributes(line.substring(7))
                        for (k in listOf("url-tvg", "x-tvg-url", "tvg-url")) {
                            attrs[k]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { if (it !in guides) guides += it }
                        }
                    }
                    upper.startsWith("#EXTINF:") -> info = extinf(line.substring(8))
                    upper.startsWith("#EXTGRP:") -> stickyGroup = line.substring(8).trim()
                    upper.startsWith("#EXTVLCOPT:") -> vlcOption(line.substring(11), headers)
                    upper.startsWith("#KODIPROP:") -> kodiProp(line.substring(10), headers)
                    upper.startsWith("#EXTHTTP:") -> extHttp(line.substring(9), headers)
                }
                continue
            }
            // A link line: maybe with Kodi-style headers after a pipe.
            val pipe = line.indexOf('|')
            val linkPart = if (pipe >= 0) line.substring(0, pipe).trim() else line
            if (pipe >= 0) headerPairs(line.substring(pipe + 1), headers)
            val url = resolve(linkPart, baseUrl)
            if (url == null) {
                // Not a link: forget the #EXTINF so it can't name the next channel.
                info = null; headers.clear()
                continue
            }
            val i = info
            val name = i?.name?.takeIf { it.isNotBlank() }
                ?: i?.attrs?.get("tvg-name")?.takeIf { it.isNotBlank() }
                ?: nameFromUrl(url)
            entries += M3uEntry(
                name = name,
                url = url,
                durationSec = i?.duration ?: -1,
                tvgId = i?.attrs?.get("tvg-id").orEmpty().trim(),
                tvgName = i?.attrs?.get("tvg-name").orEmpty().trim(),
                logo = (i?.attrs?.get("tvg-logo") ?: i?.attrs?.get("logo")).orEmpty().trim().let { resolveLogo(it, baseUrl) },
                group = i?.attrs?.get("group-title")?.trim()?.takeIf { it.isNotEmpty() } ?: stickyGroup,
                number = (i?.attrs?.get("tvg-chno") ?: i?.attrs?.get("channel-number"))?.trim()?.toIntOrNull(),
                headers = LinkedHashMap(headers),
            )
            info = null
            headers.clear()
        }
        return M3uPlaylist(entries, guides, extended)
    }

    private class Info(val duration: Int, val attrs: Map<String, String>, val name: String)

    /** `-1 tvg-id="a" group-title="News, local",Channel name` (the comma inside quotes is not the split). */
    private fun extinf(rest: String): Info {
        var quote: Char? = null
        var split = -1
        for ((i, c) in rest.withIndex()) {
            if (quote != null) { if (c == quote) quote = null; continue }
            if (c == '"') { quote = c; continue }
            if (c == ',') { split = i; break }
        }
        val head = if (split >= 0) rest.substring(0, split) else rest
        val name = if (split >= 0) rest.substring(split + 1).trim() else ""
        val durationToken = head.trimStart().takeWhile { !it.isWhitespace() }
        val duration = durationToken.toDoubleOrNull()?.toInt() ?: -1
        return Info(duration, attributes(head.trimStart().drop(durationToken.length)), name)
    }

    /** key="value" pairs (also 'value' and bare value); keys lower-cased. */
    fun attributes(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in attr.findAll(text)) {
            val key = m.groupValues[1].lowercase()
            val value = m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value ?: ""
            if (key !in out) out[key] = value
        }
        return out
    }

    private fun vlcOption(opt: String, into: MutableMap<String, String>) {
        val eq = opt.indexOf('=')
        if (eq <= 0) return
        val key = opt.substring(0, eq).trim().lowercase()
        val value = opt.substring(eq + 1).trim().trim('"')
        if (value.isEmpty()) return
        when (key) {
            "http-user-agent" -> into["User-Agent"] = value
            "http-referrer", "http-referer" -> into["Referer"] = value
            "http-origin" -> into["Origin"] = value
            "http-cookie" -> into["Cookie"] = value
        }
    }

    /** `inputstream.adaptive.stream_headers=User-Agent=x&Referer=y` (and manifest_headers, common_headers). */
    private fun kodiProp(prop: String, into: MutableMap<String, String>) {
        val eq = prop.indexOf('=')
        if (eq <= 0) return
        val key = prop.substring(0, eq).trim().lowercase()
        if (key.endsWith("stream_headers") || key.endsWith("manifest_headers") || key.endsWith("common_headers")) {
            headerPairs(prop.substring(eq + 1), into)
        }
    }

    /** `#EXTHTTP:{"User-Agent":"x","Referer":"y"}`. */
    private fun extHttp(text: String, into: MutableMap<String, String>) {
        val obj = runCatching { json.parseToJsonElement(text.trim()) as? JsonObject }.getOrNull() ?: return
        for ((k, v) in obj) {
            val s = (v as? JsonPrimitive)?.content ?: continue
            if (k.isNotBlank() && s.isNotEmpty()) into[canonicalHeader(k)] = s
        }
    }

    /** `User-Agent=x&Referer=y` with url-encoded values. */
    private fun headerPairs(text: String, into: MutableMap<String, String>) {
        for (pair in text.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = pair.substring(0, eq).trim()
            val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1)).trim().trim('"')
            if (k.isNotEmpty() && v.isNotEmpty()) into[canonicalHeader(k)] = v
        }
    }

    private fun canonicalHeader(k: String): String = when (k.trim().lowercase()) {
        "user-agent", "useragent", "http-user-agent" -> "User-Agent"
        "referer", "referrer", "http-referrer", "http-referer" -> "Referer"
        "origin" -> "Origin"
        "cookie" -> "Cookie"
        else -> k.trim()
    }

    /** An absolute playable link, a relative one resolved against [base], or null for a bad line. */
    fun resolve(link: String, base: String?): String? {
        val t = link.trim()
        if (t.isEmpty()) return null
        if (scheme.containsMatchIn(t)) {
            val s = t.substringBefore("://").lowercase()
            return if (s in PLAYABLE) t else null
        }
        // A relative link looks like a path ("live/news.m3u8", "../a.ts"); a line of words is not one.
        if (base == null || t.any { it.isWhitespace() } || (!t.contains('/') && !t.contains('.'))) return null
        val b = base.trim()
        if (!b.startsWith("http://", true) && !b.startsWith("https://", true)) return null
        return runCatching { URI(b).resolve(t).toString() }.getOrNull()
            ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    private fun resolveLogo(logo: String, base: String?): String {
        if (logo.isEmpty() || logo.startsWith("http://", true) || logo.startsWith("https://", true)) return logo
        if (base == null) return ""
        return runCatching { URI(base.trim()).resolve(logo.replace(" ", "%20")).toString() }.getOrDefault("")
    }

    /** "news-24.m3u8" → "news-24"; a bare host → the host. */
    fun nameFromUrl(url: String): String {
        val noQuery = url.substringBefore('?').substringBefore('#').trimEnd('/')
        val afterScheme = noQuery.substringAfter("://")
        // No path: the server's name ("cam.local") is the best there is.
        if (!afterScheme.contains('/')) return afterScheme.substringAfter('@').substringBefore(':')
        val last = afterScheme.substringAfterLast('/')
        val base = last.substringBeforeLast('.').ifBlank { last }
        return runCatching { URLDecoder.decode(base, "UTF-8") }.getOrDefault(base).ifBlank { afterScheme.substringBefore('/') }
    }

    /**
     * Stable keys for the channels of one list (favourites and resume stay with a channel when the
     * list is refreshed): tvg-id, else the name, lower-cased; repeats get "#2", "#3".
     */
    fun channelKeys(entries: List<M3uEntry>): List<String> {
        val seen = HashMap<String, Int>()
        return entries.map { e ->
            val base = e.tvgId.ifBlank { e.name }.trim().lowercase().ifBlank { e.url }
            val n = (seen[base] ?: 0) + 1
            seen[base] = n
            if (n == 1) base else "$base#$n"
        }
    }
}
