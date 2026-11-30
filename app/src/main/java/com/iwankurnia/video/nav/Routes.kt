package com.iwankurnia.video.nav

import kotlinx.serialization.Serializable

/*
 * Every screen in the main activity, typed. Owners (one feature track each) register them in their
 * own graph file:
 *   library -> feature/library/LibraryGraph.kt
 *   network -> feature/network/NetworkGraph.kt
 *   streams -> feature/streams/StreamsGraph.kt
 * The player (and its sheets, cast and subtitle search) is its own activity: feature/player.
 * A PlayItem travels as JSON in [itemJson] (kotlinx.serialization, PlayItem.serializer()).
 */

// library
@Serializable object WelcomeRoute
@Serializable object VideosRoute
@Serializable object FoldersRoute
/** One device folder, by LocalVideo.folderKey; [name] is the title shown while it loads. */
@Serializable data class FolderRoute(val folderKey: String, val name: String)
/** Bottom sheet over a folder (Folder menu board). */
@Serializable data class FolderMenuRoute(val folderKey: String, val name: String)
@Serializable object SearchRoute
/** Select mode over all videos, or one folder when [folderKey] is set. */
@Serializable data class SelectRoute(val folderKey: String? = null)
/** Bottom sheet for one video (Video menu board). */
@Serializable data class VideoMenuRoute(val itemJson: String)
/** Details page for one video. */
@Serializable data class InfoRoute(val itemJson: String)
@Serializable object SettingsRoute

// network
@Serializable object NetworkRoute
/**
 * A folder on a NAS share ([kind] "share", [sourceId] = Files location id) or on a DLNA server
 * ([kind] "dlna", [sourceId] = device UDN, [path] = container id). Empty path = the top.
 */
@Serializable data class NetworkFolderRoute(val kind: String, val sourceId: String, val path: String = "", val title: String = "")
@Serializable object DownloadsRoute

// streams
@Serializable object StreamsRoute
/** Add a list or link; [listId] > 0 edits that list. Bottom sheet. */
@Serializable data class StreamAddRoute(val listId: Long = 0)
