package com.iwankurnia.video.feature.player

import com.iwankurnia.video.core.ui.Resolution
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * The player's pure rules: no Android, no Media3, so they are unit-tested on the JVM
 * (app/src/test/.../feature/player/PlayerLogicTest.kt).
 */

// ---- Time ----

object PlayerTime {
    /** "3:41", "1:29:42" (the board's clock). Negative input reads as 0:00. */
    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) String.format(Locale.UK, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
        else String.format(Locale.UK, "%d:%02d", s / 60, s % 60)
    }

    /** Time left after the bar: "-1:12:40". Unknown length gives "". */
    fun left(positionMs: Long, durationMs: Long): String =
        if (durationMs <= 0) "" else "-" + clock((durationMs - positionMs).coerceAtLeast(0))

    /** Seek preview delta: "+5:24", "−0:10" (true minus sign, as on the canvas's offsets). */
    fun delta(ms: Long): String = (if (ms < 0) "−" else "+") + clock(abs(ms))

    /** Subtitle sync offset: "0.0 s", "+0.3 s", "−1.2 s". */
    fun offset(ms: Long): String {
        val tenths = (ms / 100.0).roundToLong()
        val sign = when { tenths > 0 -> "+"; tenths < 0 -> "−"; else -> "" }
        val a = abs(tenths)
        return "$sign${a / 10}.${a % 10} s"
    }

    /** Minutes left on a sleep timer, rounded up so "1 min" shows until the very end. */
    fun minutesLeft(remainingMs: Long): Int = ((remainingMs.coerceAtLeast(0) + 59_999) / 60_000).toInt()
}

// ---- Speed ----

object Speeds {
    /** The pill's cycle (Player board): up from normal, then the slow ones. */
    val cycle = listOf(1f, 1.25f, 1.5f, 2f, 3f, 4f, 0.25f, 0.5f, 0.75f)
    /** The menu's choices (PlayerMenu board). */
    val menu = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 4f)
    const val MIN = 0.25f
    const val MAX = 4f

    /** The speed after [current] in [cycle]; a speed not in the list goes to the next larger one. */
    fun next(current: Float): Float {
        val i = cycle.indexOfFirst { abs(it - current) < 0.001f }
        if (i >= 0) return cycle[(i + 1) % cycle.size]
        return cycle.filter { it > current && it >= 1f }.minOrNull() ?: cycle.first { it < 1f }
    }

    /** "1×", "1.25×", "0.5×". */
    fun label(speed: Float): String {
        val s = String.format(Locale.UK, "%.2f", speed).trimEnd('0').trimEnd('.')
        return "$s×"
    }

    fun clamp(speed: Float): Float = speed.coerceIn(MIN, MAX)
}

// ---- Picture fit ----

enum class FitMode(val label: String) {
    FIT("Fit"), FILL("Fill"), STRETCH("Stretch"), WIDE("16:9"), CLASSIC("4:3");

    fun next(): FitMode = entries[(ordinal + 1) % entries.size]
}

/** Width and height in the same unit as the container. */
data class Box2(val width: Float, val height: Float)

object FitMath {
    /**
     * The video's on-screen size inside [container] (centred by the caller; it may be larger than
     * the container for [FitMode.FILL], which crops). [videoW]/[videoH] are the decoded size,
     * [pixelRatio] the pixel aspect ratio. Unknown video sizes fill the container.
     */
    fun size(mode: FitMode, container: Box2, videoW: Int, videoH: Int, pixelRatio: Float = 1f): Box2 {
        if (container.width <= 0f || container.height <= 0f) return container
        if (mode == FitMode.STRETCH) return container
        val aspect = when (mode) {
            FitMode.WIDE -> 16f / 9f
            FitMode.CLASSIC -> 4f / 3f
            else -> if (videoW > 0 && videoH > 0) videoW * (if (pixelRatio > 0f) pixelRatio else 1f) / videoH else return container
        }
        val boxAspect = container.width / container.height
        val fitWidth = when (mode) {
            FitMode.FILL -> aspect < boxAspect // crop: match the wider side
            else -> aspect >= boxAspect
        }
        return if (fitWidth) Box2(container.width, container.width / aspect) else Box2(container.height * aspect, container.height)
    }

    /** Pinch: spreading fingers fills, pinching in fits; small pinches change nothing. */
    fun afterPinch(mode: FitMode, zoom: Float): FitMode = when {
        zoom > 1.12f -> FitMode.FILL
        zoom < 0.89f -> FitMode.FIT
        else -> mode
    }
}

// ---- A to B ----

/** A-B repeat: the first tap on the bar sets A, the second B; then it loops between them. */
data class AbLoop(val a: Long? = null, val b: Long? = null) {
    val complete: Boolean get() = a != null && b != null

    /** Adds a point; B before A swaps them; a span under [MIN_SPAN_MS] is ignored. A third tap starts again. */
    fun tap(ms: Long): AbLoop = when {
        a == null -> AbLoop(ms, null)
        b == null -> {
            val lo = minOf(a, ms); val hi = maxOf(a, ms)
            if (hi - lo < MIN_SPAN_MS) this else AbLoop(lo, hi)
        }
        else -> AbLoop(ms, null)
    }

    /** Where to jump at [positionMs], or null to carry on. */
    fun jumpAt(positionMs: Long): Long? {
        val start = a ?: return null
        val end = b ?: return null
        return if (positionMs >= end || positionMs < start - 1_000) start else null
    }

    companion object { const val MIN_SPAN_MS = 500L }
}

// ---- Subtitle timing ----

/**
 * Subtitle sync offset (Tracks board, "In sync with the picture"). Positive = later, negative =
 * earlier. Media3 has no subtitle delay, so the player draws subtitles itself (SubtitleView fed by
 * the engine) from one of two sources:
 *
 * 1. Subtitle FILES (beside the video, loaded): parsed whole with Media3's own
 *    parsers into a [CueTimeline]; the cues at (position − offset) are shown, so both directions
 *    are exact.
 * 2. Tracks INSIDE the video: only reachable through Player.Listener.onCues as they come due, so a
 *    [CueDelayBuffer] holds each cue change and releases it [offset] later. Earlier than the video
 *    cannot be known in advance, so embedded tracks take offsets of 0 or more ([clampFor]).
 */
object SubtitleSync {
    const val STEP_MS = 100L
    const val LIMIT_MS = 60_000L

    fun step(offsetMs: Long, later: Boolean, allowEarlier: Boolean): Long =
        clampFor(offsetMs + if (later) STEP_MS else -STEP_MS, allowEarlier)

    fun clampFor(offsetMs: Long, allowEarlier: Boolean): Long =
        offsetMs.coerceIn(if (allowEarlier) -LIMIT_MS else 0L, LIMIT_MS)
}

/** One parsed cue set with its time span (microseconds). */
data class TimedCues<T>(val startUs: Long, val endUs: Long, val cues: List<T>)

/**
 * Every cue of a subtitle file, sorted; overlapping entries are all shown together. An entry
 * without an end ([Long.MAX_VALUE]) lasts until the next one starts.
 */
class CueTimeline<T>(entries: List<TimedCues<T>>) {
    private val sorted: List<TimedCues<T>> = entries.sortedBy { it.startUs }.let { list ->
        list.mapIndexed { i, e ->
            if (e.endUs == Long.MAX_VALUE && i < list.lastIndex) e.copy(endUs = list[i + 1].startUs) else e
        }
    }
    private val maxSpan = sorted.filter { it.endUs != Long.MAX_VALUE }.maxOfOrNull { it.endUs - it.startUs } ?: 0L
    val size: Int get() = sorted.size

    /** Cues showing at media time [positionUs] with [offsetUs] applied (positive = later). */
    fun at(positionUs: Long, offsetUs: Long): List<T> {
        val t = positionUs - offsetUs
        if (sorted.isEmpty()) return emptyList()
        // Last entry starting at or before t, then walk back while an earlier one might still run.
        var hi = sorted.size - 1
        var lo = 0
        var last = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid].startUs <= t) { last = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (last < 0) return emptyList()
        val out = ArrayList<T>()
        var i = last
        while (i >= 0 && (i == last || t - sorted[i].startUs <= maxSpan)) {
            val e = sorted[i]
            if (t < e.endUs) out.addAll(0, e.cues)
            i--
        }
        return out
    }
}

/**
 * Delays cue changes from onCues by an offset. Each change is stamped with the playback position
 * it arrived at; [at] returns the newest change whose stamp + offset has been reached.
 */
class CueDelayBuffer<T> {
    private val entries = ArrayDeque<Pair<Long, List<T>>>()
    private var shown: List<T> = emptyList()

    fun add(positionMs: Long, cues: List<T>) {
        // A stamp behind the last one means playback went back: older entries no longer apply.
        while (entries.isNotEmpty() && entries.last().first > positionMs) entries.removeLast()
        entries.addLast(positionMs to cues)
        while (entries.size > 512) entries.removeFirst()
    }

    fun at(positionMs: Long, offsetMs: Long): List<T> {
        while (entries.isNotEmpty() && entries.first().first + offsetMs <= positionMs) {
            shown = entries.removeFirst().second
        }
        return shown
    }

    fun clear() { entries.clear(); shown = emptyList() }
}

// ---- Orientation ----

enum class ScreenTurn { LANDSCAPE, PORTRAIT, FOLLOW_PHONE }

object Orientation {
    /**
     * Which way the screen goes. With [autoRotate], wide videos go sideways and upright ones
     * upright; unknown sizes start sideways (the player's home). Without it, the phone decides.
     * [turned] (the Turn the screen button) flips it the other way and holds it; with the phone
     * deciding, it holds the opposite of [currentPortrait].
     */
    fun choose(autoRotate: Boolean, videoW: Int, videoH: Int, pixelRatio: Float, turned: Boolean, currentPortrait: Boolean): ScreenTurn {
        val base = when {
            !autoRotate -> ScreenTurn.FOLLOW_PHONE
            videoW <= 0 || videoH <= 0 -> ScreenTurn.LANDSCAPE
            isUpright(videoW, videoH, pixelRatio) -> ScreenTurn.PORTRAIT
            else -> ScreenTurn.LANDSCAPE
        }
        if (!turned) return base
        return when (base) {
            ScreenTurn.LANDSCAPE -> ScreenTurn.PORTRAIT
            ScreenTurn.PORTRAIT -> ScreenTurn.LANDSCAPE
            ScreenTurn.FOLLOW_PHONE -> if (currentPortrait) ScreenTurn.LANDSCAPE else ScreenTurn.PORTRAIT
        }
    }

    fun isUpright(videoW: Int, videoH: Int, pixelRatio: Float = 1f): Boolean =
        videoW > 0 && videoH > 0 && videoW * (if (pixelRatio > 0f) pixelRatio else 1f) < videoH

    /** Picture in picture ratio, kept inside what Android accepts (1:2.39 to 2.39:1). */
    fun pipRatio(videoW: Int, videoH: Int, pixelRatio: Float = 1f): Pair<Int, Int> {
        if (videoW <= 0 || videoH <= 0) return 16 to 9
        val w = (videoW * (if (pixelRatio > 0f) pixelRatio else 1f)).toInt().coerceAtLeast(1)
        val r = w.toFloat() / videoH
        return when {
            r > 2.39f -> 239 to 100
            r < 1f / 2.39f -> 100 to 239
            else -> w to videoH
        }
    }
}

// ---- Gestures ----

object GestureMath {
    /** Milliseconds one full screen-width swipe moves: a quarter of the video, 1 to 10 minutes. */
    fun seekSpanMs(durationMs: Long): Long = (durationMs / 4).coerceIn(60_000L, 600_000L)

    /** Seek target for a horizontal swipe of [dxFraction] of the screen width. */
    fun seekTarget(startMs: Long, dxFraction: Float, durationMs: Long): Long {
        val target = startMs + (dxFraction * seekSpanMs(durationMs)).toLong()
        return if (durationMs > 0) target.coerceIn(0L, durationMs) else target.coerceAtLeast(0L)
    }

    /** Brightness or volume after a vertical swipe (up is more): 70 % of the height is the full range. */
    fun level(start: Float, dyPx: Float, heightPx: Float): Float =
        if (heightPx <= 0f) start else (start - dyPx / (heightPx * 0.7f)).coerceIn(0f, 1f)

    /** Double-tap seek: left third back, right third forward, the middle does nothing. */
    fun doubleTapSide(x: Float, width: Float): Int = when {
        width <= 0f -> 0
        x < width / 3f -> -1
        x > width * 2f / 3f -> 1
        else -> 0
    }
}

// ---- Subtitles: names, languages, search query ----

object SubtitleNames {
    private val releaseTag = Regex(
        "^(\\d{3,4}p|2160p|4k|uhd|hdr|hdr10|dv|web|webrip|web-dl|webdl|bluray|blu-ray|brrip|bdrip|dvdrip|hdtv|hdrip|" +
            "x264|x265|h264|h265|hevc|avc|aac|ac3|dts|ddp|dd5|atmos|10bit|8bit|remux|proper|repack|extended|unrated|nf|amzn|hmax|dsnp)$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A clean title from a file name (labels of subtitle files): extension off, dots and underscores
     * become spaces, brackets go, and release tags (1080p, WEB, x265 ...) and whatever follows them
     * are dropped. "Harbour.Lights.Live.at.the.Pier.2025.1080p.WEB.mkv" -> "Harbour Lights Live at the Pier 2025".
     */
    fun query(fileName: String): String {
        var s = fileName.trim()
        val dot = s.lastIndexOf('.')
        if (dot > 0 && s.length - dot in 2..5 && s.substring(dot + 1).all { it.isLetterOrDigit() } && !s.substring(dot + 1).all { it.isDigit() }) {
            s = s.substring(0, dot)
        }
        s = s.replace('.', ' ').replace('_', ' ').replace(Regex("[\\[\\](){}]"), " ")
        val words = s.split(' ', '-').filter { it.isNotBlank() }
        val kept = ArrayList<String>()
        for (w in words) {
            if (releaseTag.matches(w)) break
            kept += w
        }
        return (if (kept.isEmpty()) words else kept).joinToString(" ").trim()
    }

    /** Media3 mime type for a subtitle file name, or null if it is not one Video reads. */
    fun mimeFor(name: String): String? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "srt" -> "application/x-subrip"
        "ass", "ssa" -> "text/x-ssa"
        "vtt", "webvtt" -> "text/vtt"
        "ttml", "dfxp" -> "application/ttml+xml"
        else -> null
    }

    /** Short format name for a subtitle mime type or codec string: "SRT", "ASS", "VTT", "PGS". */
    fun formatName(mimeOrCodec: String?): String = when (mimeOrCodec?.lowercase(Locale.ROOT)) {
        null, "" -> ""
        "application/x-subrip" -> "SRT"
        "text/x-ssa" -> "ASS"
        "text/vtt" -> "VTT"
        "application/ttml+xml" -> "TTML"
        "application/pgs" -> "PGS"
        "application/vobsub" -> "VobSub"
        "application/dvbsubs" -> "DVB"
        "application/cea-608", "application/x-mp4-cea-608" -> "CC"
        "application/cea-708" -> "CC"
        "text/x-unknown" -> ""
        "application/x-quicktime-tx3g" -> "TX3G"
        else -> mimeOrCodec.substringAfterLast('/').substringAfterLast('-').uppercase(Locale.ROOT)
    }

    /**
     * A language hidden in a subtitle file name: "Harbour Lights.id.srt" -> "id",
     * "film.eng.forced.srt" -> "en". Null when none is there.
     */
    fun languageFromName(name: String): String? {
        val parts = name.substringBeforeLast('.').split('.', '_', ' ', '-').map { it.lowercase(Locale.ROOT) }
        for (p in parts.reversed().take(3)) {
            three[p]?.let { return it }
            if (p.length == 2 && p in two) return p
        }
        return null
    }

    private val two = setOf("en", "id", "ms", "nl", "de", "fr", "es", "it", "pt", "ja", "ko", "zh", "ar", "ru", "th", "vi", "tr", "pl", "sv", "no", "da", "fi", "hi", "tl")
    private val three = mapOf(
        "eng" to "en", "ind" to "id", "indo" to "id", "may" to "ms", "msa" to "ms", "dut" to "nl", "nld" to "nl",
        "ger" to "de", "deu" to "de", "fre" to "fr", "fra" to "fr", "spa" to "es", "ita" to "it", "por" to "pt",
        "jpn" to "ja", "kor" to "ko", "chi" to "zh", "zho" to "zh", "ara" to "ar", "rus" to "ru", "tha" to "th",
        "vie" to "vi", "tur" to "tr", "pol" to "pl", "swe" to "sv", "nor" to "no", "dan" to "da", "fin" to "fi", "hin" to "hi",
        "english" to "en", "indonesian" to "id", "malay" to "ms", "dutch" to "nl",
    )

    /** Language name as the canvas writes it: "English", "Bahasa Indonesia", "Malay". */
    fun languageName(code: String?): String {
        if (code.isNullOrBlank() || code == "und") return ""
        val base = code.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
        val iso = three[base] ?: base
        if (iso == "id" || iso == "in") return "Bahasa Indonesia"
        val name = Locale.forLanguageTag(iso).getDisplayLanguage(Locale.UK)
        return if (name.isBlank() || name.equals(iso, ignoreCase = true)) code else name
    }

    /** The preferred languages setting ("en,id") as codes. */
    fun preferred(setting: String): List<String> =
        setting.split(',', ' ', ';').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()
}

// ---- Audio track description ----

object AudioNames {
    /** "Stereo", "5.1", "7.1", "Mono", "4 channels". */
    fun channels(count: Int): String = when (count) {
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        in 3..32 -> "$count channels"
        else -> ""
    }

    /** "AAC", "AC-3", "E-AC-3", "DTS", "Opus" ... from a sample mime type. */
    fun codec(mime: String?): String = when (mime?.lowercase(Locale.ROOT)) {
        null, "" -> ""
        "audio/mp4a-latm" -> "AAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
        "audio/ac4" -> "AC-4"
        "audio/vnd.dts", "audio/vnd.dts.hd", "audio/vnd.dts.uhd;profile=p2" -> "DTS"
        "audio/true-hd" -> "TrueHD"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/mpeg" -> "MP3"
        "audio/mpeg-l2" -> "MP2"
        "audio/raw" -> "PCM"
        "audio/alac" -> "ALAC"
        else -> mime.substringAfter('/').uppercase(Locale.ROOT)
    }

    /** "HEVC", "H.264", "AV1", "VP9" from a video sample mime type. */
    fun videoCodec(mime: String?): String = when (mime?.lowercase(Locale.ROOT)) {
        null, "" -> ""
        "video/hevc" -> "HEVC"
        "video/avc" -> "H.264"
        "video/av01" -> "AV1"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/mp4v-es" -> "MPEG-4"
        "video/mpeg2" -> "MPEG-2"
        "video/dolby-vision" -> "Dolby Vision"
        else -> mime.substringAfter('/').uppercase(Locale.ROOT)
    }

    /** "1080p" from a frame size: the SHORT side, so an upright 1080 × 1920 clip is 1080p; "4K" from 2160/3840. */
    fun resolution(width: Int, height: Int): String = Resolution.label(width, height)
}

// ---- Live line ----

object LiveLine {
    /**
     * Splits a channel's subtitle into its source and the now/next guide line:
     * "Home IPTV list · Now: Evening news, until 19:30 · Next: Weather at 19:30" ->
     * ("Home IPTV list", "Now: Evening news, until 19:30 · Next: Weather at 19:30").
     */
    fun split(subtitle: String): Pair<String, String?> {
        val i = subtitle.indexOf("Now:")
        if (i < 0) return subtitle.trim() to null
        val source = subtitle.substring(0, i).trim().trimEnd('·').trim()
        return source to subtitle.substring(i).trim()
    }

    /** "channel 12 of 48". */
    fun position(index: Int, count: Int): String = if (count > 1) "channel ${index + 1} of $count" else ""
}

// ---- Live retry ----

/**
 * A live channel that ends or drops out is tried again (the same channel, never the next one):
 * after [DELAY_MS], at most [MAX] times in a row, then the error card. Error codes are Media3's
 * PlaybackException codes, kept as numbers so this stays pure.
 */
object LiveRetry {
    const val MAX = 3
    const val DELAY_MS = 2_000L
    /** Playing this long again gives the channel its retries back. */
    const val SETTLED_MS = 10_000L

    fun canRetry(done: Int): Boolean = done < MAX

    /** Network and stream hiccups (IO, timeouts, a broken segment or playlist), not "can't play this". */
    fun recoverable(errorCode: Int): Boolean = when (errorCode) {
        1000, 1003 -> true // unspecified, timeout
        2006, 2007 -> false // no permission, cleartext not allowed
        in 2000..2999 -> true // IO
        3001, 3002 -> true // a malformed segment or playlist
        else -> false
    }
}

// ---- Sleep ----

enum class SleepChoice(val label: String, val minutes: Int) {
    OFF("Off", 0), M15("15 min", 15), M30("30 min", 30), H1("1 hour", 60), END("End of video", 0)
}

// ---- Repeat ----

enum class RepeatChoice(val label: String) { OFF("Off"), ONE("This video"), ALL("Folder"), AB("A to B") }
