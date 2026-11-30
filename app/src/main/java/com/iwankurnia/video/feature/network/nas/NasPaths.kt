package com.iwankurnia.video.feature.network.nas

import java.io.ByteArrayOutputStream

/**
 * Paths on a share as the NAS clients see them (the same rules as Files' NetPaths): "/" is the top
 * of the location, segments joined by "/", never a trailing "/" except the root. Plain functions
 * so the unit tests cover them.
 */
object NasPaths {
    fun normalise(path: String?): String {
        val segs = segments(path)
        return if (segs.isEmpty()) "/" else segs.joinToString("/", prefix = "/")
    }

    /** "/a/b" → ["a", "b"]. Empty and "." segments go; only "/" separates. */
    fun segments(path: String?): List<String> = (path ?: "").split('/').filter { it.isNotEmpty() && it != "." }

    /** SMB names can't hold a backslash, so there it separates too. */
    fun smbSegments(path: String?): List<String> = segments((path ?: "").replace('\\', '/'))

    fun child(parent: String, name: String): String {
        val p = normalise(parent)
        return if (p == "/") "/$name" else "$p/$name"
    }

    fun parent(path: String): String {
        val segs = segments(path)
        return if (segs.size <= 1) "/" else segs.dropLast(1).joinToString("/", prefix = "/")
    }

    fun name(path: String): String = segments(path).lastOrNull() ?: ""

    /** "/Video/2024" → "Video\2024"; the top of the share → "". */
    fun toSmb(path: String): String = smbSegments(path).joinToString("\\")

    /**
     * The folder of [filePath] relative to [root], without leading or trailing "/":
     * root "/Video", file "/Video/Concerts/Harbour Lights/live.mkv" → "Concerts/Harbour Lights".
     * A file right in the root gives "". A file outside the root keeps its full folder.
     */
    fun relativeFolder(root: String, filePath: String): String {
        val r = segments(root)
        val dir = segments(filePath).dropLast(1)
        val rel = if (dir.size >= r.size && dir.subList(0, r.size) == r) dir.drop(r.size) else dir
        return rel.joinToString("/")
    }

    /** Joins a relative folder ("Kite Radio/Monsoon Static") back onto [root]. */
    fun underRoot(root: String, relative: String): String =
        normalise((segments(root) + segments(relative)).joinToString("/"))

    /** The file name without its extension: "01 Gold.flac" → "01 Gold". */
    fun baseName(name: String): String = name.substringBeforeLast('.', name).ifEmpty { name }

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** Decodes %XX as UTF-8, leaving '+' alone; broken escapes stay as they are. */
    fun percentDecode(s: String): String {
        if ('%' !in s) return s
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hi = Character.digit(s[i + 1], 16)
                val lo = Character.digit(s[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write(hi * 16 + lo)
                    i += 3
                    continue
                }
            }
            // Keep surrogate pairs together so emoji survive.
            val end = if (Character.isHighSurrogate(c) && i + 1 < s.length) i + 2 else i + 1
            val bytes = s.substring(i, end).toByteArray(Charsets.UTF_8)
            out.write(bytes, 0, bytes.size)
            i = end
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /** Percent-encodes one path segment for a URL. */
    fun encodeSegment(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-._~!$&'()*+,;=:@") {
                sb.append(ch)
            } else {
                sb.append('%').append(HEX[c shr 4]).append(HEX[c and 15])
            }
        }
        return sb.toString()
    }

    private const val HEX = "0123456789ABCDEF"
}
