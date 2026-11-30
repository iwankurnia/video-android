package com.iwankurnia.video.feature.library

import com.iwankurnia.video.core.ui.Resolution
import com.iwankurnia.video.core.data.VideoSort
import com.iwankurnia.video.core.model.LocalVideo
import java.util.Locale

/** The Videos tab's filter chips, derived from where a video sits (All is "no filter"). */
enum class VideoKind(val label: String) {
    CAMERA("Camera"),
    MOVIES("Movies"),
    DOWNLOADS("Downloads"),
    WHATSAPP("WhatsApp"),
    SCREEN("Screen recordings"),
    OTHER("Other"),
}

/** The storage a MediaStore volume stands for (Folders tab chips). */
enum class StorageKind(val label: String) { PHONE("Phone"), SD("SD card"), USB("USB stick") }

/** One device folder on the Folders tab. [newest] gives the cover frame. */
data class FolderInfo(
    val key: String,
    val name: String,
    val volume: String,
    val relativePath: String,
    val count: Int,
    val sizeBytes: Long,
    val newest: LocalVideo,
    val newCount: Int,
)

/** The "Look for" tiles on the Search page. */
enum class LookFor(val label: String) {
    NOT_WATCHED("Not watched yet"),
    OVER_AN_HOUR("Longer than an hour"),
    UHD_HDR("4K and HDR"),
}

/**
 * The library's pure rules (no Android): which videos show, how they sort and group, and the
 * words for sorts and paths. Unit-tested in LibraryRulesTest.
 */
object LibraryRules {
    const val NEW_DAYS = 7
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Where a video sits decides its chip. Screen recordings win over Camera (Samsung keeps them in DCIM). */
    fun kindOf(relativePath: String, name: String): VideoKind {
        val p = relativePath.lowercase(Locale.ROOT)
        val n = name.lowercase(Locale.ROOT)
        return when {
            isScreenRecording(p, n) -> VideoKind.SCREEN
            "whatsapp" in p -> VideoKind.WHATSAPP
            p.startsWith("dcim/") -> VideoKind.CAMERA
            p.startsWith("download/") || p.startsWith("downloads/") -> VideoKind.DOWNLOADS
            p.startsWith("movies/") -> VideoKind.MOVIES
            else -> VideoKind.OTHER
        }
    }

    fun kindOf(v: LocalVideo): VideoKind = kindOf(v.relativePath, v.name)

    private fun isScreenRecording(path: String, name: String): Boolean {
        val squashed = path.replace(" ", "").replace("_", "").replace("-", "")
        if ("screenrecord" in squashed || "screencapture" in squashed) return true
        return name.startsWith("screen-") || name.startsWith("screen_recording") || name.startsWith("screenrecorder") ||
            name.startsWith("screen recording") || name.startsWith("record_screen")
    }

    /** Camera clips are what the camera app writes under DCIM (screen recordings excluded). */
    fun isCameraClip(v: LocalVideo): Boolean = kindOf(v) == VideoKind.CAMERA

    /** Videos for Videos, Folders and Search: hidden folders out, camera clips out when switched off. */
    fun visible(videos: List<LocalVideo>, hiddenFolders: Set<String>, showCameraClips: Boolean): List<LocalVideo> =
        videos.filter { v -> v.folderKey !in hiddenFolders && (showCameraClips || !isCameraClip(v)) }

    /** A clip added in the last [NEW_DAYS] days that has never been played. */
    fun isNew(v: LocalVideo, everPlayed: Boolean, now: Long): Boolean =
        !everPlayed && v.dateAddedMs > 0 && now - v.dateAddedMs <= NEW_DAYS * DAY_MS

    // --- Sorting -------------------------------------------------------------------------------

    fun sortName(sort: VideoSort): String = when (sort) {
        VideoSort.DATE_ADDED -> "Date added"
        VideoSort.DATE_TAKEN -> "Date taken"
        VideoSort.NAME -> "Name"
        VideoSort.SIZE -> "Size"
        VideoSort.LENGTH -> "Length"
        VideoSort.LAST_PLAYED -> "Last played"
    }

    /** (ascending, descending) words for a sort, as on the canvas's sort menu. */
    fun directionNames(sort: VideoSort): Pair<String, String> = when (sort) {
        VideoSort.NAME -> "A to Z" to "Z to A"
        VideoSort.SIZE -> "Smallest first" to "Largest first"
        VideoSort.LENGTH -> "Shortest first" to "Longest first"
        else -> "Oldest first" to "Newest first"
    }

    fun directionName(sort: VideoSort, descending: Boolean): String =
        directionNames(sort).let { if (descending) it.second else it.first }

    /** The usual order (newest added first); anything else tints the sort button. */
    fun isDefaultSort(sort: VideoSort, descending: Boolean): Boolean = sort == VideoSort.DATE_ADDED && descending

    /** Sorts [videos]; [lastPlayed] maps key -> last played time (0 or absent = never). Stable ties by name. */
    fun sort(videos: List<LocalVideo>, sort: VideoSort, descending: Boolean, lastPlayed: Map<String, Long> = emptyMap()): List<LocalVideo> {
        val primary: Comparator<LocalVideo> = when (sort) {
            VideoSort.DATE_ADDED -> compareBy { it.dateAddedMs }
            VideoSort.DATE_TAKEN -> compareBy { if (it.dateTakenMs > 0) it.dateTakenMs else it.dateAddedMs }
            VideoSort.NAME -> Comparator { a, b -> naturalCompare(a.name, b.name) }
            VideoSort.SIZE -> compareBy { it.sizeBytes }
            VideoSort.LENGTH -> compareBy { it.durationMs }
            VideoSort.LAST_PLAYED -> compareBy { lastPlayed[it.key] ?: 0L }
        }
        val ordered = if (descending) primary.reversed() else primary
        val ties = Comparator<LocalVideo> { a, b -> naturalCompare(a.name, b.name) }.thenBy { it.id }
        return videos.sortedWith(ordered.then(ties))
    }

    /** Case-insensitive comparison that orders digits by value: "Clip 2" before "Clip 10". */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i; while (i < a.length && a[i].isDigit()) i++
                val sj = j; while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++; j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    // --- Per-folder sort ("<folderKey>=<SORT>:<asc|desc>") ---------------------------------------

    fun folderSortOf(folderSorts: Set<String>, folderKey: String): Pair<VideoSort, Boolean>? {
        val entry = folderSorts.firstOrNull { it.substringBeforeLastOrNull('=') == folderKey } ?: return null
        val value = entry.substringAfterLast('=')
        val sort = runCatching { VideoSort.valueOf(value.substringBefore(':')) }.getOrNull() ?: return null
        return sort to (value.substringAfter(':', "desc") != "asc")
    }

    fun withFolderSort(folderSorts: Set<String>, folderKey: String, sort: VideoSort, descending: Boolean): Set<String> =
        folderSorts.filterNot { it.substringBeforeLastOrNull('=') == folderKey }.toSet() +
            "$folderKey=${sort.name}:${if (descending) "desc" else "asc"}"

    private fun String.substringBeforeLastOrNull(c: Char): String? {
        val i = lastIndexOf(c)
        return if (i < 0) null else substring(0, i)
    }

    // --- Folders -------------------------------------------------------------------------------

    /** A folder's name: MediaStore's bucket name, else the last part of its path. */
    fun folderName(v: LocalVideo): String =
        v.folder.ifBlank { v.relativePath.trimEnd('/').substringAfterLast('/') }.ifBlank { "Top folder" }

    /** Groups videos by folder, newest folder first. [played] says whether a key was ever played. */
    fun folders(videos: List<LocalVideo>, played: (String) -> Boolean, now: Long): List<FolderInfo> =
        videos.groupBy { it.folderKey }.map { (key, list) ->
            val newest = list.maxWith(compareBy<LocalVideo> { it.dateAddedMs }.thenBy { it.id })
            FolderInfo(
                key = key,
                name = folderName(newest),
                volume = newest.volume,
                relativePath = newest.relativePath,
                count = list.size,
                sizeBytes = list.sumOf { it.sizeBytes },
                newest = newest,
                newCount = list.count { isNew(it, played(it.key), now) },
            )
        }.sortedWith(compareByDescending<FolderInfo> { it.newest.dateAddedMs }.thenBy { it.name.lowercase(Locale.ROOT) })

    /** "Phone › DCIM › Camera". */
    fun pathLabel(storage: String, relativePath: String): String =
        (listOf(storage) + relativePath.split('/').filter { it.isNotBlank() }).joinToString(" › ")

    // --- Storage -------------------------------------------------------------------------------

    /**
     * What a MediaStore volume is. Android does not say SD or USB in a public API; the volume's
     * description does ("SanDisk SD card", "USB drive"), so a "USB" in it means a USB stick.
     */
    fun storageKind(isPrimary: Boolean, description: String?): StorageKind = when {
        isPrimary -> StorageKind.PHONE
        description?.contains("usb", ignoreCase = true) == true -> StorageKind.USB
        else -> StorageKind.SD
    }

    /** "Phone, SD card and USB stick". */
    fun storagesLabel(kinds: Collection<StorageKind>): String {
        val names = kinds.distinct().sortedBy { it.ordinal }.map { it.label }
        return when (names.size) {
            0 -> "Phone"
            1 -> names[0]
            else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
        }
    }

    // --- Search --------------------------------------------------------------------------------

    /** Every word of [query] must appear in the name, folder or path (case-insensitive). */
    fun matches(v: LocalVideo, query: String): Boolean {
        val words = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val hay = (v.name + " " + v.folder + " " + v.relativePath).lowercase(Locale.ROOT)
        return words.all { it in hay }
    }

    /** 4K (2160 on the short side or 3840 on the long one, upright or wide), or marked HDR by the phone. */
    fun isUhdOrHdr(v: LocalVideo, hdr: Boolean): Boolean = hdr || Resolution.is4k(v.width, v.height)

    fun lookFor(v: LocalVideo, what: LookFor, watched: Boolean, everStarted: Boolean, hdr: Boolean): Boolean = when (what) {
        LookFor.NOT_WATCHED -> !watched && !everStarted
        LookFor.OVER_AN_HOUR -> v.durationMs >= 60L * 60 * 1000
        LookFor.UHD_HDR -> isUhdOrHdr(v, hdr)
    }

    /** Keeps the newest [max] searches, most recent first, without repeats (case-insensitive). */
    fun addRecent(recent: List<String>, query: String, max: Int = 8): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return recent
        return (listOf(q) + recent.filterNot { it.equals(q, ignoreCase = true) }).take(max)
    }

    // --- Words ---------------------------------------------------------------------------------

    /** A file name without its extension, for titles ("Ayu first steps.mp4" -> "Ayu first steps"). */
    fun titleOf(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0 && fileName.length - dot <= 6) fileName.substring(0, dot) else fileName
    }

    fun extensionOf(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0 && fileName.length - dot <= 6) fileName.substring(dot) else ""
    }

    /** A new display name from what was typed: no slashes, the old extension kept. Null if empty. */
    fun renamed(typed: String, oldName: String): String? {
        val clean = typed.replace('/', ' ').replace('\u0000', ' ').trim()
        if (clean.isEmpty() || clean == "." || clean == "..") return null
        val ext = extensionOf(oldName)
        return if (ext.isNotEmpty() && !clean.endsWith(ext, ignoreCase = true)) clean + ext else clean
    }

    /** "Picture" tag for a list line: "4K", "1080p", "720p", or "" for small ones (by the SHORT side). */
    fun resolutionTag(width: Int, height: Int): String {
        val short = minOf(width, height)
        return when {
            Resolution.is4k(width, height) -> "4K"
            short >= 1440 -> "1440p"
            short >= 1080 -> "1080p"
            short >= 720 -> "720p"
            else -> ""
        }
    }

    /** "38 min left", "1 h 12 min left", "Under a minute left". */
    fun leftLabel(leftMs: Long): String {
        val min = leftMs / 60_000
        return when {
            min < 1 -> "Under a minute left"
            min < 60 -> "$min min left"
            else -> "${min / 60} h ${min % 60} min left"
        }
    }
}
