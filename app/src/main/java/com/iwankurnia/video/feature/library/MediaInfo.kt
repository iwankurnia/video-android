package com.iwankurnia.video.feature.library

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.util.Locale

/** One sound or subtitle track as Details lists it: "English" / "AC-3 · 5.1 · 448 kbit/s". */
data class TrackLine(val title: String, val detail: String)

/** What Details shows about the picture, sound and subtitles of a file on the phone. */
data class MediaDetails(
    val width: Int = 0,
    val height: Int = 0,
    val codec: String = "",
    val fps: Float = 0f,
    val bitrate: Long = 0,
    val hdr: Boolean = false,
    val hardware: Boolean? = null,
    val sound: List<TrackLine> = emptyList(),
    val subtitles: List<TrackLine> = emptyList(),
)

/** Words for codecs, channels, rates and languages (pure; unit-tested). */
object MediaWords {
    fun codec(mime: String?, profile: Int = -1): String = when (mime?.lowercase(Locale.ROOT)) {
        null, "" -> ""
        "video/avc" -> "H.264"
        "video/hevc" -> if (profile == 2 || profile == 4096) "HEVC Main 10" else "HEVC"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/av01" -> "AV1"
        "video/mp4v-es" -> "MPEG-4"
        "video/3gpp" -> "H.263"
        "video/mpeg2" -> "MPEG-2"
        "video/dolby-vision" -> "Dolby Vision"
        "audio/mp4a-latm" -> "AAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
        "audio/ac4" -> "AC-4"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/mpeg" -> "MP3"
        "audio/flac" -> "FLAC"
        "audio/raw" -> "PCM"
        "audio/3gpp" -> "AMR"
        "audio/amr-wb" -> "AMR-WB"
        "audio/vnd.dts", "audio/dts" -> "DTS"
        "audio/true-hd" -> "TrueHD"
        "application/x-subrip" -> "SRT"
        "text/vtt" -> "WebVTT"
        "text/x-ssa", "text/x-ass" -> "SSA"
        "application/ttml+xml" -> "TTML"
        "text/3gpp-tt", "application/x-quicktime-tx3g" -> "Timed text"
        "text/cea-608" -> "CEA-608"
        "text/cea-708" -> "CEA-708"
        "application/pgs" -> "PGS"
        "application/vobsub" -> "VobSub"
        else -> mime.substringAfter('/').uppercase(Locale.ROOT)
    }

    fun channels(n: Int): String = when (n) {
        0 -> ""
        1 -> "mono"
        2 -> "stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$n channels"
    }

    /** "5.8 Mbit/s", "448 kbit/s". */
    fun bitrate(bitsPerSecond: Long): String = when {
        bitsPerSecond <= 0 -> ""
        bitsPerSecond >= 1_000_000 -> String.format(Locale.UK, "%.1f Mbit/s", bitsPerSecond / 1e6)
        else -> String.format(Locale.UK, "%d kbit/s", bitsPerSecond / 1000)
    }

    /** "25 fps", "29.97 fps". */
    fun fps(f: Float): String {
        if (f <= 0f) return ""
        return String.format(Locale.UK, "%.2f", f).trimEnd('0').trimEnd('.') + " fps"
    }

    /** A language code as words: "en" -> "English", "id"/"ind" -> "Bahasa Indonesia"; blank or "und" -> null. */
    fun language(code: String?): String? {
        val c = code?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (c.isEmpty() || c == "und" || c == "mis" || c == "zxx") return null
        if (c == "id" || c == "in" || c == "ind") return "Bahasa Indonesia"
        // Files carry ISO 639-2 ("eng", "jpn"); Locale names the two-letter codes best.
        val two = if (c.length == 3) iso3To2[c] ?: c else c
        val name = Locale.forLanguageTag(two).getDisplayLanguage(Locale.UK)
        return name.takeIf { it.isNotBlank() && !it.equals(c, ignoreCase = true) } ?: c.uppercase(Locale.ROOT)
    }

    private val iso3To2: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for (two in Locale.getISOLanguages()) runCatching { map[Locale.forLanguageTag(two).isO3Language] = two }
        // Bibliographic codes some files use.
        mapOf("fre" to "fr", "ger" to "de", "dut" to "nl", "chi" to "zh", "cze" to "cs", "gre" to "el", "per" to "fa", "rum" to "ro", "slo" to "sk", "may" to "ms").forEach { (k, v) -> map.putIfAbsent(k, v) }
        map
    }

    fun isSubtitle(mime: String?): Boolean {
        val m = mime?.lowercase(Locale.ROOT) ?: return false
        return m.startsWith("text/") || m == "application/x-subrip" || m == "application/ttml+xml" ||
            m == "application/x-quicktime-tx3g" || m == "application/pgs" || m == "application/vobsub"
    }
}

/** Reads a phone or downloaded file's tracks with MediaMetadataRetriever and MediaExtractor. */
object MediaInfo {
    fun read(context: Context, uri: Uri): MediaDetails {
        var d = MediaDetails()
        runCatching {
            MediaMetadataRetriever().apply {
                try {
                    setDataSource(context, uri)
                    val w = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    val transfer = extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull() ?: -1
                    val bitrate = extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0
                    val frames = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: 0
                    val dur = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    val sideways = rot == 90 || rot == 270
                    d = d.copy(
                        width = if (sideways) h else w,
                        height = if (sideways) w else h,
                        bitrate = bitrate,
                        hdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG,
                        fps = if (frames > 0 && dur > 0) frames * 1000f / dur else 0f,
                    )
                } finally { release() }
            }
        }
        runCatching {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(context, uri, null)
                val sound = ArrayList<TrackLine>()
                val subs = ArrayList<TrackLine>()
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME)
                    val lang = MediaWords.language(f.getString(MediaFormat.KEY_LANGUAGE))
                    when {
                        mime?.startsWith("video/") == true && d.codec.isEmpty() -> {
                            val profile = if (f.containsKey(MediaFormat.KEY_PROFILE)) f.getInteger(MediaFormat.KEY_PROFILE) else -1
                            val rate = runCatching { f.getNumber(MediaFormat.KEY_FRAME_RATE)?.toFloat() }.getOrNull() ?: 0f
                            d = d.copy(codec = MediaWords.codec(mime, profile), fps = if (rate > 0f) rate else d.fps, hardware = hasHardwareDecoder(mime))
                        }
                        mime?.startsWith("audio/") == true -> {
                            val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 0
                            val br = if (f.containsKey(MediaFormat.KEY_BIT_RATE)) f.getInteger(MediaFormat.KEY_BIT_RATE).toLong() else 0L
                            val detail = listOf(MediaWords.codec(mime), MediaWords.channels(ch), MediaWords.bitrate(br)).filter { it.isNotBlank() }.joinToString(" · ")
                            sound += TrackLine(lang ?: "Sound ${sound.size + 1}", detail)
                        }
                        MediaWords.isSubtitle(mime) -> {
                            subs += TrackLine(lang ?: "Subtitles ${subs.size + 1}", "Inside the file · ${MediaWords.codec(mime)}")
                        }
                    }
                }
                d = d.copy(sound = sound, subtitles = subs)
            } finally { ex.release() }
        }
        return d
    }

    private fun hasHardwareDecoder(mime: String): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            !info.isEncoder && info.isHardwareAccelerated && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
    }.getOrDefault(false)
}
