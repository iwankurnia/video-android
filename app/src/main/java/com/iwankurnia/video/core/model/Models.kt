package com.iwankurnia.video.core.model

import kotlinx.serialization.Serializable

/** Where a video lives. Drives the badge on a tile ("Home NAS", "DLNA") and what the menu offers. */
@Serializable
enum class SourceKind { PHONE, SD, USB, NAS, DLNA, STREAM, DOWNLOAD }

/**
 * A video on the phone (MediaStore). [uri] is a content:// uri; [key] is the stable id used for
 * resume positions everywhere ("ms:<MediaStore id>").
 */
data class LocalVideo(
    val id: Long,
    val uri: String,
    val name: String,
    /** Display name of the folder ("Camera"), its relative path ("DCIM/Camera/") and volume. */
    val folder: String,
    val relativePath: String,
    val volume: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val dateAddedMs: Long,
    val dateTakenMs: Long,
    val mime: String,
) {
    val key: String get() = "ms:$id"
    val upright: Boolean get() = height > width
    /** Folder identity used for hiding and sorting: "<volume>:<relativePath>". */
    val folderKey: String get() = "$volume:$relativePath"
}

/**
 * Anything the player can play: a phone video, a NAS or DLNA file, a downloaded copy or a live
 * stream. Everything travels as this, so the player, cast, downloads and resume treat all sources
 * alike.
 *
 * uri schemes: content:// and file:// (phone, downloads), nas://<locationId>/<path> (Files shares,
 * served by the network track's DataSource), http(s):// (DLNA, streams), rtsp://.
 */
@Serializable
data class PlayItem(
    /** Stable identity for resume and "watched": "ms:<id>", "nas:<loc>/<path>", "dlna:<udn>/<id>", "ch:<list>/<n>". */
    val key: String,
    val uri: String,
    val title: String,
    /** One line under the title: "Streaming from Home NAS · 1080p", "Home IPTV list". */
    val subtitle: String = "",
    val source: SourceKind = SourceKind.PHONE,
    val durationMs: Long = 0,
    val isLive: Boolean = false,
    val mime: String? = null,
    /** Extra HTTP headers (some IPTV lists need a User-Agent or Referer). */
    val headers: Map<String, String> = emptyMap(),
    /** Subtitle files found beside the video or picked by the user (uri strings, same schemes). */
    val subtitleUris: List<String> = emptyList(),
    /** For "Open its folder" and Details: the folder this came from, human readable. */
    val folderLabel: String = "",
    /** File size when known, for Details and downloads. */
    val sizeBytes: Long = 0,
)

/** A list of items to play in order, starting at [startIndex], optionally at [startMs]. */
@Serializable
data class PlayRequest(
    val items: List<PlayItem>,
    val startIndex: Int = 0,
    /** -1 = resume from the saved position (if "Carry on where I stopped" is on), else from here. */
    val startMs: Long = -1,
    val shuffle: Boolean = false,
)

/** A row in Continue watching (saved by the player for every item it played). */
data class ResumePoint(
    val key: String,
    val item: PlayItem,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val watched: Boolean,
) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val leftMs: Long get() = (durationMs - positionMs).coerceAtLeast(0)
}
