package com.iwankurnia.video.feature.network.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.ResumePoint
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.BackButton
import com.iwankurnia.video.core.ui.BottomScrim
import com.iwankurnia.video.core.ui.EmptyState
import com.iwankurnia.video.core.ui.FloatingPill
import com.iwankurnia.video.core.ui.Group
import com.iwankurnia.video.core.ui.ListRow
import com.iwankurnia.video.core.ui.NoteCard
import com.iwankurnia.video.core.ui.PILL_HEIGHT
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.RoundIconButton
import com.iwankurnia.video.core.ui.ScreenTitle
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.feature.network.browse.Browser
import com.iwankurnia.video.feature.network.browse.Listing
import com.iwankurnia.video.feature.network.dlna.ArtFetcher
import com.iwankurnia.video.feature.network.dlna.ContentDirectory
import com.iwankurnia.video.feature.network.dlna.DlnaServers
import com.iwankurnia.video.feature.network.downloads.VideoDownloads
import com.iwankurnia.video.feature.network.nas.NasPaths
import com.iwankurnia.video.feature.network.nas.NasShare
import com.iwankurnia.video.feature.network.shares.FilesShares
import com.iwankurnia.video.feature.network.shares.SharesStatus
import com.iwankurnia.video.nav.NetworkFolderRoute
import com.iwankurnia.video.nav.NetworkRoute
import com.iwankurnia.video.nav.VideoMenuRoute
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private sealed interface Load {
    data object Loading : Load
    data class Failed(val message: String) : Load
    data class Ready(val listing: Listing) : Load
}

/** Breadcrumbs and counts for folder pages, kept apart from Compose so they can be tested. */
object FolderText {
    /** The first chip of every folder page: back to the Network tab (its id is null). */
    const val NETWORK = "Network"

    /**
     * The chips of a share folder: "Network" first (back to the tab, id null), then the share's
     * name (its top, at [root]) and every folder below it down to [path].
     */
    fun nasCrumbs(shareName: String, root: String, path: String): List<Pair<String?, String>> {
        val r = NasPaths.segments(root)
        val p = NasPaths.segments(path)
        val below = if (p.size >= r.size && p.subList(0, r.size) == r) p.drop(r.size) else p
        val base = if (p.size >= r.size && p.subList(0, r.size) == r) r else emptyList()
        val out = mutableListOf<Pair<String?, String>>(null to NETWORK, NasPaths.normalise(base.joinToString("/")) to shareName)
        below.forEachIndexed { i, name -> out += NasPaths.normalise((base + below.take(i + 1)).joinToString("/")) to name }
        return out
    }

    /** "14 videos, 3 folders", "1 video", "Empty". */
    fun counts(videos: Int, folders: Int): String = listOfNotNull(
        videos.takeIf { it > 0 }?.let { NetworkText.count(it, "video", "videos") },
        folders.takeIf { it > 0 }?.let { NetworkText.count(it, "folder", "folders") },
    ).joinToString(", ").ifEmpty { "Empty" }
}

/** A NAS share folder or a DLNA server folder (NAS folder board). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkFolderScreen(nav: NavController, route: NetworkFolderRoute) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val isShare = route.kind == "share"
    val objectId = if (isShare) route.path.ifEmpty { "/" } else route.path.ifEmpty { ContentDirectory.ROOT }
    var reload by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<Load>(Load.Loading) }
    var share by remember { mutableStateOf<NasShare?>(null) }
    var serverName by remember { mutableStateOf(if (isShare) "" else route.title) }
    val counts = remember { mutableStateMapOf<String, Int>() }
    val progress by VideoDownloads.progress.collectAsState()
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(setOf<String>()) }
    var menu by remember { mutableStateOf(false) }

    val title = when {
        isShare && share != null && NasPaths.normalise(objectId) == NasPaths.normalise(share!!.rootPath) -> share!!.name
        isShare -> NasPaths.name(objectId).ifEmpty { route.title }
        else -> route.title.ifEmpty { serverName }
    }

    LaunchedEffect(route, reload) {
        load = Load.Loading
        load = try {
            if (isShare) {
                if (FilesShares.status.value is SharesStatus.Loading) FilesShares.refresh(context)
                val s = FilesShares.find(route.sourceId)
                if (s == null) {
                    Load.Failed(
                        when (FilesShares.status.value) {
                            SharesStatus.Off -> "Video's access to your network shares is turned off in Files: Settings → Network and PC."
                            SharesStatus.Missing, SharesStatus.TooOld -> "This share comes from Files. Get the latest Files to open it."
                            else -> "${route.title.ifEmpty { "That share" }} isn't in Files any more."
                        },
                    )
                } else {
                    share = s
                    val listing = Browser.nas(s, objectId)
                    Load.Ready(listing)
                }
            } else {
                val server = DlnaServers.await(context, route.sourceId)
                if (server == null) {
                    Load.Failed("${route.title.ifEmpty { "That media server" }} didn't answer on this Wi-Fi.")
                } else {
                    serverName = server.name
                    val here = if (objectId == ContentDirectory.ROOT) server.name else title
                    Load.Ready(Browser.dlna(server, objectId, here))
                }
            }
        } catch (e: Exception) {
            Load.Failed(com.iwankurnia.video.core.ui.plainError(e, "Couldn't open this folder."))
        }
        // Counts beside the sub-folders (shares only: DLNA servers say theirs in the listing).
        val ready = load as? Load.Ready
        val s = share
        if (ready != null && isShare && s != null) {
            ready.listing.folders.take(40).forEach { f ->
                if (f.id !in counts) launch { Browser.nasCount(s, f.id)?.let { counts[f.id] = it } }
            }
        }
    }

    val listing = (load as? Load.Ready)?.listing
    val videos = listing?.videos.orEmpty()
    val keys = remember(videos) { videos.map { it.item.key } }
    val resume by remember(keys) { Positions.live { Positions.forKeys(keys) } }.collectAsState(initial = emptyMap())

    val sourceLabel = if (isShare) share?.let { "${it.name} · ${it.protocol.label}" } ?: route.title else "$serverName · DLNA"
    val subtitle = when (val l = load) {
        is Load.Ready -> "$sourceLabel · ${FolderText.counts(l.listing.videos.size, l.listing.folders.size)}"
        else -> sourceLabel
    }

    fun items(): List<PlayItem> = videos.map { it.item }
    fun open(id: String, name: String) {
        if (!isShare) DlnaServers.remember(route.sourceId, id, objectId, name)
        nav.navigate(NetworkFolderRoute(route.kind, route.sourceId, id, if (isShare) share?.name ?: route.title else name))
    }
    fun toggleDownload(item: PlayItem) {
        val p = progress[item.key]
        if (p == null) VideoDownloads.enqueue(context, listOf(item)) else VideoDownloads.remove(context, listOf(item.key))
    }

    val list = rememberLazyListState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(Modifier.fillMaxSize().background(cs.surface)) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = top, bottom = 150.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "header") {
                Column(Modifier.parallaxTitle(list, "header")) {
                    Box(Modifier.fillMaxWidth().height(PILL_HEIGHT)) {
                        BackButton({ nav.popBackStack() }, Modifier.align(Alignment.CenterStart))
                        RoundIconButton(Icons.Rounded.MoreVert, "Folder options", { menu = true }, Modifier.align(Alignment.CenterEnd))
                    }
                    ScreenTitle(title, subtitle)
                }
            }
            item(key = "crumbs") {
                val crumbs: List<Pair<String?, String>> = if (isShare) {
                    val s = share
                    if (s == null) emptyList() else FolderText.nasCrumbs(s.name, s.rootPath, objectId)
                } else {
                    listOf<Pair<String?, String>>(null to FolderText.NETWORK, ContentDirectory.ROOT to serverName) +
                        DlnaServers.crumbs(route.sourceId, objectId, title).map { it.first to it.second }
                }
                LazyRow(
                    Modifier.padding(top = 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    itemsIndexed(crumbs) { i, (id, name) ->
                        val here = i == crumbs.lastIndex
                        Crumb(name, here) {
                            when {
                                here -> {}
                                id == null -> nav.popBackStack(NetworkRoute, inclusive = false)
                                else -> nav.navigate(NetworkFolderRoute(route.kind, route.sourceId, id, if (isShare) share?.name ?: route.title else name)) {
                                    popUpTo(NetworkRoute)
                                }
                            }
                        }
                    }
                }
            }
            when (val l = load) {
                Load.Loading -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = cs.primary)
                    }
                }
                is Load.Failed -> item(key = "failed") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NoteCard(l.message, title = "Can't open this folder")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Try again", { reload++ }, icon = Icons.Rounded.Refresh)
                            if (isShare && FilesShares.status.value == SharesStatus.Off) PillButton("Open Files", { FilesShares.openFiles(context) })
                        }
                    }
                }
                is Load.Ready -> {
                    if (l.listing.folders.isNotEmpty()) item(key = "folders") {
                        Group {
                            l.listing.folders.forEach { f ->
                                item {
                                    val n = counts[f.id] ?: f.count
                                    ListRow(
                                        f.name,
                                        leading = { RowIcon(Icons.Rounded.Folder) },
                                        trailing = { if (n != null) Text("$n", fontSize = 14.sp, color = cs.onSurfaceVariant) },
                                        onClick = { open(f.id, f.name) },
                                    )
                                }
                            }
                        }
                    }
                    if (l.listing.videos.isEmpty() && l.listing.folders.isEmpty()) item(key = "empty") { EmptyState("No videos or folders here.") }
                    if (l.listing.videos.isNotEmpty()) item(key = "videos") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            l.listing.videos.forEachIndexed { i, v ->
                                val r: ResumePoint? = resume[v.item.key]
                                val sel = if (selecting) v.item.key in selected else null
                                VideoRow(
                                    item = v.item,
                                    meta = v.meta,
                                    thumbUri = ArtFetcher.dataFor(v.art) ?: v.item.uri,
                                    durationMs = v.item.durationMs.takeIf { it > 0 } ?: r?.durationMs ?: 0,
                                    resume = if (r != null && !r.watched) r.fraction else 0f,
                                    selected = sel,
                                    onClick = {
                                        if (selecting) {
                                            selected = if (v.item.key in selected) selected - v.item.key else selected + v.item.key
                                        } else {
                                            Playback.play(context, items(), i)
                                        }
                                    },
                                    onLongClick = {
                                        if (!selecting) nav.navigate(VideoMenuRoute(Json.encodeToString(PlayItem.serializer(), v.item)))
                                    },
                                    trailing = { DownloadButton(progress[v.item.key], v.item.title) { toggleDownload(v.item) } },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Centred bottom pill: Play all / Download all / Select, or the selection's own actions.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            BottomScrim(Modifier.align(Alignment.BottomCenter), height = 130.dp)
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp), contentAlignment = Alignment.Center) {
                if (videos.isNotEmpty()) {
                    val chosenCount = items().count { it.key in selected }
                    val pillLabels = if (!selecting) listOf("Play all", "Download all", "Select")
                        else listOf(if (chosenCount == 0) "Play" else "Play $chosenCount", "Download", "Done")
                    com.iwankurnia.video.core.ui.FitPill(pillLabels, iconCount = 2) {
                    FloatingPill {
                        if (!selecting) {
                            Seg("Play all", Icons.Rounded.PlayArrow, on = true) { Playback.play(context, items(), 0, fromStart = false) }
                            Seg("Download all", Icons.Rounded.Download) {
                                VideoDownloads.enqueue(context, items().filter { progress[it.key] == null })
                            }
                            Seg("Select") { selecting = true; selected = emptySet() }
                        } else {
                            val chosen = items().filter { it.key in selected }
                            Seg(if (chosen.isEmpty()) "Play" else "Play ${chosen.size}", Icons.Rounded.PlayArrow, on = chosen.isNotEmpty()) {
                                if (chosen.isNotEmpty()) Playback.play(context, chosen, 0)
                            }
                            Seg("Download", Icons.Rounded.Download) {
                                VideoDownloads.enqueue(context, chosen.filter { progress[it.key] == null })
                                selecting = false
                                selected = emptySet()
                            }
                            Seg("Done") { selecting = false; selected = emptySet() }
                        }
                    }
                    }
                }
            }
        }
    }

    if (menu) {
        ModalBottomSheet(onDismissRequest = { menu = false }, containerColor = cs.surfaceContainerLow, contentColor = cs.onSurface) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                Group {
                    item {
                        ListRow("Look again", subtitle = "Read this folder from the server again", leading = { RowIcon(Icons.Rounded.Refresh) }, onClick = {
                            menu = false
                            counts.clear()
                            reload++
                        })
                    }
                    if (videos.isNotEmpty()) item {
                        ListRow("Download all", subtitle = "Keep copies of these videos on the phone", leading = { RowIcon(Icons.Rounded.Download) }, onClick = {
                            menu = false
                            VideoDownloads.enqueue(context, items().filter { progress[it.key] == null })
                        })
                    }
                    if (isShare && share != null) item {
                        ListRow("Edit the share in Files", subtitle = "Sign-in, address and folder", leading = { RowIcon(Icons.Rounded.Edit) }, onClick = {
                            menu = false
                            FilesShares.openAddLocation(context, share!!.id)
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun Crumb(text: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = !on,
        shape = CircleShape,
        color = if (on) cs.primaryContainer else cs.surfaceContainerHigh,
        contentColor = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant,
        modifier = Modifier.height(40.dp),
    ) {
        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** One segment of the bottom pill (52 dp); [on] = the accent container. */
@Composable
private fun Seg(text: String, icon: ImageVector? = null, on: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (on) cs.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (on) cs.onPrimaryContainer else cs.onSurface,
        modifier = Modifier.height(PILL_HEIGHT),
    ) {
        val fit = com.iwankurnia.video.core.ui.LocalPillFit.current
        Row(Modifier.padding(horizontal = fit.padding), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null && fit.icons) Icon(icon, null, Modifier.size(20.dp))
            Text(text, fontSize = fit.size(), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}
