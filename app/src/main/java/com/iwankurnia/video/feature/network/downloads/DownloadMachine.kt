package com.iwankurnia.video.feature.network.downloads

import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.feature.network.browse.VideoFiles
import java.security.MessageDigest

/** The `downloads.state` column. */
enum class DlState { QUEUED, RUNNING, PAUSED, DONE, FAILED }

enum class DlEvent {
    /** Someone asked for the video on the phone. */
    ENQUEUE,
    /** The service picked it up. */
    START,
    COMPLETE,
    FAIL,
    /** The user paused it. */
    PAUSE,
    /** The user carried on, or tried a failed one again. */
    RESUME,
    /** The network went away mid-transfer: back in the queue, the part file kept. */
    INTERRUPT,
    /** Cancelled, or the copy removed. */
    REMOVE,
}

/** How one download moves between states. Pure, so the tests cover every edge. */
object DownloadMachine {
    /** The next state, or null when the row goes away. Events that don't apply leave it as it is. */
    fun next(state: DlState?, event: DlEvent): DlState? = when (event) {
        DlEvent.REMOVE -> null
        DlEvent.ENQUEUE -> when (state) {
            null, DlState.FAILED, DlState.PAUSED -> DlState.QUEUED
            else -> state
        }
        DlEvent.START -> if (state == DlState.QUEUED) DlState.RUNNING else state
        DlEvent.COMPLETE -> if (state == DlState.RUNNING) DlState.DONE else state
        DlEvent.FAIL -> if (state == DlState.RUNNING || state == DlState.QUEUED) DlState.FAILED else state
        DlEvent.PAUSE -> if (state == DlState.QUEUED || state == DlState.RUNNING) DlState.PAUSED else state
        DlEvent.RESUME -> if (state == DlState.PAUSED || state == DlState.FAILED) DlState.QUEUED else state
        DlEvent.INTERRUPT -> if (state == DlState.RUNNING) DlState.QUEUED else state
    }

    /**
     * Where a transfer starts again: the end of the part file when it is a real prefix of the
     * video, else from the top (a part longer than the video means the file changed on the share).
     * An unknown [total] (-1) trusts the part.
     */
    fun resumeFrom(partLength: Long, total: Long): Long = when {
        partLength <= 0 -> 0L
        total < 0 -> partLength
        partLength < total -> partLength
        else -> 0L
    }

    /** What the download buttons in lists show: 1 = done, else the share copied; failed ones leave the map. */
    fun progressOf(state: DlState, bytes: Long, total: Long): Float? = when (state) {
        DlState.DONE -> 1f
        DlState.FAILED -> null
        else -> if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 0.999f) else 0f
    }

    /** The copy's file name: a hash of the key (stable, never clashes) and the video's extension. */
    fun fileName(key: String, nameOrUri: String, mime: String?): String {
        val ext = VideoFiles.extension(nameOrUri.substringBefore('?')).takeIf { it in VideoFiles.VIDEO } ?: VideoFiles.extensionFor(mime)
        return "${hash(key)}.$ext"
    }

    /**
     * A subtitle copy's file name beside [videoFile] ("ab12.mkv"): it keeps what its own name adds
     * after the video's ("Film.en.srt" -> "ab12.en.srt"), else gets a number ("ab12.2.srt").
     */
    fun subtitleFileName(videoFile: String, videoName: String, subtitleName: String, index: Int, mime: String? = null): String {
        val base = VideoFiles.baseName(videoFile)
        val ext = VideoFiles.extension(subtitleName.substringBefore('?')).takeIf { it in VideoFiles.SUBTITLES }
            ?: VideoFiles.subtitleExtensionFor(mime) ?: "srt"
        val tag = VideoFiles.subtitleTag(videoName, subtitleName)
        return when {
            tag == null -> "$base.${index + 1}.$ext"
            tag.isEmpty() -> if (index == 0) "$base.$ext" else "$base.${index + 1}.$ext"
            else -> "$base.$tag.$ext"
        }
    }

    fun hash(key: String): String =
        MessageDigest.getInstance("SHA-1").digest(key.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }

    /** "3.6 of 9.6 GB · 4 min left on Wi-Fi", "Paused at 3.6 of 9.6 GB", "Waiting for Wi-Fi". */
    fun line(state: DlState, bytes: Long, total: Long, bytesPerSecond: Double, wifi: Boolean, waiting: String?, error: String?): String {
        val amount = if (total > 0) "${shortBytes(bytes, total)} of ${formatBytes(total)}" else formatBytes(bytes)
        return when (state) {
            DlState.RUNNING -> {
                val left = if (bytesPerSecond > 0 && total > bytes) ((total - bytes) / bytesPerSecond).toLong() else -1
                val eta = when {
                    left < 0 -> null
                    left < 60 -> "under a minute left"
                    left < 3600 -> "${left / 60} min left"
                    else -> "${left / 3600} h ${(left % 3600) / 60} min left"
                }
                listOfNotNull(amount, eta?.let { if (wifi) "$it on Wi-Fi" else it }).joinToString(" · ")
            }
            DlState.PAUSED -> "Paused at $amount"
            DlState.QUEUED -> waiting ?: if (bytes > 0) "Waiting · $amount" else "Waiting"
            DlState.FAILED -> error ?: "Couldn't download"
            DlState.DONE -> formatBytes(total)
        }
    }

    /** [bytes] in [total]'s unit without the unit: "3.6" of "9.6 GB". */
    fun shortBytes(bytes: Long, total: Long): String {
        val t = formatBytes(total)
        val unit = t.substringAfterLast(' ')
        val b = formatBytes(bytes)
        return if (b.substringAfterLast(' ') == unit) b.substringBeforeLast(' ') else b
    }
}

/** Whether downloads may run on the network there is now. */
object DownloadPolicy {
    enum class Verdict { GO, NO_NETWORK, WAIT_FOR_WIFI }

    fun verdict(connected: Boolean, metered: Boolean, wifiOnly: Boolean): Verdict = when {
        !connected -> Verdict.NO_NETWORK
        wifiOnly && metered -> Verdict.WAIT_FOR_WIFI
        else -> Verdict.GO
    }

    fun label(v: Verdict): String? = when (v) {
        Verdict.GO -> null
        Verdict.NO_NETWORK -> "Waiting for a network"
        Verdict.WAIT_FOR_WIFI -> "Waiting for Wi-Fi"
    }
}
