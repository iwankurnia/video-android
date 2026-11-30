package com.iwankurnia.video.feature.network.browse

import com.iwankurnia.video.core.ui.formatBytes
import java.util.Locale

/**
 * What counts as a video or a subtitle on a share, which subtitles go with which video, and the
 * one-line descriptions under each row. Plain functions so the unit tests cover them.
 */
object VideoFiles {
    val VIDEO = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "flv", "mpg", "mpeg", "m2ts", "mts", "ts",
        "3gp", "3g2", "ogv", "vob", "divx", "rmvb", "asf", "f4v", "m2v",
    )
    val SUBTITLES = setOf("srt", "vtt", "ass", "ssa")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun baseName(name: String): String = name.substringBeforeLast('.', name).ifEmpty { name }

    fun isVideo(name: String): Boolean = !name.startsWith('.') && extension(name) in VIDEO

    fun isSubtitle(name: String): Boolean = !name.startsWith('.') && extension(name) in SUBTITLES

    /** The mime type Media3 and renderers know for a video file name, or null. */
    fun mime(name: String): String? = when (extension(name)) {
        "mp4", "m4v", "f4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi", "divx" -> "video/x-msvideo"
        "wmv", "asf" -> "video/x-ms-wmv"
        "flv" -> "video/x-flv"
        "mpg", "mpeg", "vob", "m2v" -> "video/mpeg"
        "ts", "m2ts", "mts" -> "video/mp2t"
        "3gp" -> "video/3gpp"
        "3g2" -> "video/3gpp2"
        "ogv" -> "video/ogg"
        "rmvb" -> "application/vnd.rn-realmedia-vbr"
        else -> null
    }

    /** A file extension for a video mime type (downloads of DLNA items, which have no file name). */
    fun extensionFor(mime: String?): String = when (mime?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()) {
        "video/mp4" -> "mp4"
        "video/x-matroska", "video/x-mkv", "video/mkv" -> "mkv"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        "video/x-msvideo", "video/avi" -> "avi"
        "video/x-ms-wmv", "video/x-ms-asf" -> "wmv"
        "video/x-flv" -> "flv"
        "video/mpeg" -> "mpg"
        "video/mp2t", "video/vnd.dlna.mpeg-tts" -> "ts"
        "video/3gpp" -> "3gp"
        "video/ogg" -> "ogv"
        else -> "video"
    }

    /** A subtitle extension for a mime type DLNA servers announce, or null when it isn't one. */
    fun subtitleExtensionFor(mime: String?): String? = when (mime?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()) {
        "text/srt", "application/x-subrip", "text/x-subrip", "application/srt", "smi/caption" -> "srt"
        "text/vtt" -> "vtt"
        "text/x-ssa", "text/ssa" -> "ssa"
        "text/x-ass", "text/ass" -> "ass"
        else -> null
    }

    /**
     * What a subtitle's name adds after a video's base name, when it belongs to it: "" for
     * "Film.srt" beside "Film.mkv", "en" for "Film.en.srt", "en.forced" for "Film.en.forced.srt";
     * null when it doesn't belong. Case doesn't matter.
     */
    fun subtitleTag(videoName: String, subtitleName: String): String? {
        if (!isSubtitle(subtitleName)) return null
        val base = baseName(videoName).lowercase(Locale.ROOT)
        val sub = baseName(subtitleName).lowercase(Locale.ROOT)
        if (sub == base) return ""
        if (!sub.startsWith("$base.")) return null
        val tag = sub.removePrefix("$base.")
        return tag.takeIf { it.length in 1..24 && TAG.matches(it) }
    }

    private val TAG = Regex("[\\p{L}0-9_-]+(\\.[\\p{L}0-9_-]+)*")

    /**
     * Hands each subtitle to the video it belongs to. When two videos could claim it ("Film.mkv"
     * and "Film.2.mkv" both match "Film.2.srt"), the longer base name wins. Order of the subtitles
     * is kept: plain match first, then by tag.
     */
    fun assignSubtitles(videos: List<String>, subtitles: List<String>): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        for (s in subtitles) {
            val owner = videos
                .mapNotNull { v -> subtitleTag(v, s)?.let { v to it } }
                .maxByOrNull { baseName(it.first).length }
                ?: continue
            out.getOrPut(owner.first) { mutableListOf() } += s to owner.second
        }
        return out.mapValues { (_, list) -> list.sortedWith(compareBy({ it.second.isNotEmpty() }, { it.second })).map { it.first } }
    }

    /** "1080p", "720p", "4K" from "1920x1080"; null when unreadable. */
    fun resolutionLabel(resolution: String?): String? {
        val r = resolution?.lowercase(Locale.ROOT)?.split('x')?.mapNotNull { it.trim().toIntOrNull() } ?: return null
        if (r.size != 2) return null
        val short = minOf(r[0], r[1])
        val long = maxOf(r[0], r[1])
        return when {
            short >= 2000 || long >= 3800 -> "4K"
            short <= 0 -> null
            else -> "${short}p"
        }
    }

    /** "MKV · 1080p · 1.4 GB · subtitles": the bits that are known, in that order. */
    fun metaLine(format: String?, resolution: String?, sizeBytes: Long, hasSubtitles: Boolean): String =
        listOfNotNull(
            format?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() },
            resolutionLabel(resolution),
            sizeBytes.takeIf { it > 0 }?.let(::formatBytes),
            "subtitles".takeIf { hasSubtitles },
        ).joinToString(" · ")

    /** Short format name from a mime type ("video/x-matroska" -> "MKV"), or null. */
    fun formatOfMime(mime: String?): String? = extensionFor(mime).takeIf { it != "video" }?.uppercase(Locale.ROOT)

    /** Names sorted the way people expect: "Ep 2" before "Ep 10", case ignored. */
    val natural: Comparator<String> = Comparator { a, b -> compareNatural(a, b) }

    fun compareNatural(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
