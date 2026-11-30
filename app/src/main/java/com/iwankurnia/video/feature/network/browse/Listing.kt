package com.iwankurnia.video.feature.network.browse

import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.SourceKind
import com.iwankurnia.video.feature.network.dlna.DidlItem
import com.iwankurnia.video.feature.network.dlna.DlnaServers
import com.iwankurnia.video.feature.network.dlna.MediaServer
import com.iwankurnia.video.feature.network.nas.NasClients
import com.iwankurnia.video.feature.network.nas.NasEntry
import com.iwankurnia.video.feature.network.nas.NasPaths
import com.iwankurnia.video.feature.network.nas.NasShare
import com.iwankurnia.video.feature.network.nas.NasUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A sub-folder on a share ([id] = its path) or a DLNA server ([id] = its container id). */
data class RemoteFolder(val id: String, val name: String, val count: Int? = null)

/** A playable video in a folder, with its row's second line and an optional picture. */
data class RemoteVideo(val item: PlayItem, val meta: String, val art: String? = null)

data class Listing(val folders: List<RemoteFolder>, val videos: List<RemoteVideo>)

/** Turning share listings and DIDL items into [PlayItem]s. Pure, so the tests cover the keys. */
object RemoteItems {
    /**
     * A NAS video: key "nas:<locationId>/<path>", uri nas://<locationId>/<path>, its subtitle
     * files (same folder, same base name) as nas:// uris too.
     */
    fun nasItem(share: NasShare, file: NasEntry, subtitles: List<NasEntry>): PlayItem = PlayItem(
        key = NasUri.key(share.id, file.path),
        uri = NasUri.of(share.id, file.path),
        title = VideoFiles.baseName(file.name),
        subtitle = "Streaming from ${share.name}",
        source = SourceKind.NAS,
        mime = VideoFiles.mime(file.name),
        subtitleUris = subtitles.map { NasUri.of(share.id, it.path) },
        folderLabel = "${share.name} · ${NasPaths.parent(file.path)}",
        sizeBytes = file.size.coerceAtLeast(0),
    )

    /** Videos and folders of one share folder, sorted by name, subtitles matched to their videos. */
    fun nasListing(share: NasShare, entries: List<NasEntry>): Listing {
        val visible = entries.filterNot { it.name.startsWith('.') }
        val folders = visible.filter { it.isDir }.sortedWith(compareBy(VideoFiles.natural) { it.name }).map { RemoteFolder(it.path, it.name) }
        val files = visible.filter { !it.isDir }
        val videos = files.filter { VideoFiles.isVideo(it.name) }.sortedWith(compareBy(VideoFiles.natural) { it.name })
        val subs = files.filter { VideoFiles.isSubtitle(it.name) }
        val byName = subs.associateBy { it.name }
        val owners = VideoFiles.assignSubtitles(videos.map { it.name }, subs.map { it.name })
        return Listing(
            folders,
            videos.map { v ->
                val mine = owners[v.name].orEmpty().mapNotNull { byName[it] }
                RemoteVideo(nasItem(share, v, mine), VideoFiles.metaLine(VideoFiles.extension(v.name), null, v.size, mine.isNotEmpty()))
            },
        )
    }

    /** A DLNA video: key "dlna:<udn>/<objectId>", uri the http resource, its captions as subtitles. */
    fun dlnaItem(server: MediaServer, item: DidlItem, folderTitle: String): RemoteVideo? {
        val res = item.video ?: return null
        val mime = res.mime.takeIf { it.startsWith("video/") }
        return RemoteVideo(
            item = PlayItem(
                key = "dlna:${server.udn}/${item.id}",
                uri = res.url,
                title = item.title,
                subtitle = "From ${server.name}",
                source = SourceKind.DLNA,
                durationMs = res.durationMs ?: 0,
                mime = mime,
                subtitleUris = item.captions,
                folderLabel = "${server.name} (DLNA) · $folderTitle",
                sizeBytes = res.size ?: 0,
            ),
            meta = VideoFiles.metaLine(VideoFiles.formatOfMime(mime), res.resolution, res.size ?: 0, item.captions.isNotEmpty()),
            art = item.albumArt,
        )
    }
}

/** Loads one folder from a share or a media server, off the main thread. Throws worded IOExceptions. */
object Browser {
    suspend fun nas(share: NasShare, path: String): Listing = withContext(Dispatchers.IO) {
        val client = NasClients.get(share.id)
        RemoteItems.nasListing(share, client.list(path))
    }

    /** How many videos and folders are in [path] (for the counts beside sub-folders); null on failure. */
    suspend fun nasCount(share: NasShare, path: String): Int? = withContext(Dispatchers.IO) {
        runCatching {
            NasClients.get(share.id).list(path).count { !it.name.startsWith('.') && (it.isDir || VideoFiles.isVideo(it.name)) }
        }.getOrNull()
    }

    suspend fun dlna(server: MediaServer, objectId: String, title: String): Listing {
        val r = DlnaServers.browse(server, objectId)
        return Listing(
            folders = r.containers.map { RemoteFolder(it.id, it.title, it.childCount) },
            videos = r.items.mapNotNull { RemoteItems.dlnaItem(server, it, title) },
        )
    }
}
