package com.iwankurnia.video.feature.library

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.data.VideoSort
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.ResumePoint
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.ChoicePill
import com.iwankurnia.video.core.ui.DockPadding
import com.iwankurnia.video.core.ui.DockPaddingWithMini
import com.iwankurnia.video.core.ui.EmptyState
import com.iwankurnia.video.core.ui.MainTab
import com.iwankurnia.video.core.ui.NoteCard
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.PillStyle
import com.iwankurnia.video.core.ui.VideoDock
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.formatCount
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.nav.SearchRoute
import com.iwankurnia.video.nav.SelectRoute
import com.iwankurnia.video.nav.SettingsRoute
import com.iwankurnia.video.nav.VideoMenuRoute
import kotlinx.coroutines.launch

/** Bottom padding for a tab page: room for the dock, and for the mini player while sound plays. */
@Composable
fun tabBottomPadding(): androidx.compose.ui.unit.Dp {
    val now by Playback.nowPlaying.collectAsState()
    return (if (now?.soundOnly == true) DockPaddingWithMini else DockPadding) + 20.dp
}

/**
 * The Videos tab (Main board): title and counts, Continue watching from every source, then All
 * videos with filter chips, Select and one sort button.
 */
@Composable
fun VideosScreen(nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = librarySnapshot()
    val settings = appSettings() ?: AppSettings()
    LifecycleResumeEffect(Unit) {
        VideoIndex.refreshIfPermissionChanged(context)
        onPauseOrDispose { }
    }
    var refused by remember { mutableStateOf(false) }
    val askVideos = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refused = !ok
        VideoIndex.refresh()
    }

    val visible = remember(lib, settings.hiddenFolders, settings.showCameraClips) {
        lib?.let { LibraryRules.visible(it.videos, settings.hiddenFolders, settings.showCameraClips) }.orEmpty()
    }
    val keys = remember(visible) { visible.map { it.key } }
    val positions = positionsFor(keys)
    val continueFlow = remember { Positions.live { Positions.continueWatching() } }
    val continuing by continueFlow.collectAsState(initial = emptyList())
    val now = remember(lib) { System.currentTimeMillis() }

    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val kinds = remember(visible) { visible.groupingBy { LibraryRules.kindOf(it) }.eachCount() }
    val chips = remember(kinds, filter) {
        VideoKind.entries.filter { it != VideoKind.OTHER && ((kinds[it] ?: 0) > 0 || it.name == filter) }
    }
    val lastPlayed = remember(positions, settings.sort) { if (settings.sort == VideoSort.LAST_PLAYED) positions.mapValues { it.value.updatedAt } else emptyMap() }
    val sorted = remember(visible, settings.sort, settings.sortDescending, lastPlayed) {
        LibraryRules.sort(visible, settings.sort, settings.sortDescending, lastPlayed)
    }
    val shown = remember(sorted, filter) { if (filter == null) sorted else sorted.filter { LibraryRules.kindOf(it).name == filter } }
    val items = remember(shown, lib) { lib?.playItems(shown).orEmpty() }

    // Continue watching: any source; phone items must still exist (and take their current name).
    val resume: List<Pair<PlayItem, ResumePoint>> = remember(continuing, lib) {
        continuing.mapNotNull { rp ->
            if (rp.key.startsWith("ms:")) {
                val v = lib?.byKey(rp.key) ?: return@mapNotNull null
                v.toPlayItem(lib.storageOf(v)) to rp
            } else if (rp.item.uri.isNotBlank()) rp.item to rp else null
        }
    }

    val subtitle = if (lib == null) "Looking for videos" else listOf(
        if (visible.size == 1) "1 video" else "${formatCount(visible.size)} videos",
        formatBytes(visible.sumOf { it.sizeBytes }),
        LibraryRules.storagesLabel(visible.map { lib.storageOf(it) }.toSet()),
    ).joinToString(" · ")

    val list = rememberLazyListState()
    val bottom = tabBottomPadding()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = pagePadding(bottom = bottom), modifier = Modifier.fillMaxSize()) {
            item(key = "header") {
                TabHeader("Videos", subtitle, { nav.navigate(SearchRoute) }, { nav.navigate(SettingsRoute) }, Modifier.parallaxTitle(list, "header"))
            }
            if (lib != null && !lib.permitted) {
                item(key = "permission") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 22.dp)) {
                        NoteCard("Allow Videos so the videos on this phone, SD card and USB stick show up here.", title = "Video can't see your videos yet")
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (refused) PillButton("Open app settings", { openAppSettings(context) }, style = PillStyle.CONTAINER)
                            else PillButton("Allow", { askVideos.launch(Manifest.permission.READ_MEDIA_VIDEO) }, style = PillStyle.ACCENT)
                        }
                    }
                }
            }
            if (resume.isNotEmpty()) {
                item(key = "continue") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 22.dp)) {
                        H2("Continue watching")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                            items(resume, key = { it.second.key }) { (item, rp) ->
                                ContinueTile(item, rp) { Playback.play(context, listOf(item)) }
                            }
                        }
                    }
                }
            }
            if (visible.isNotEmpty() || filter != null) {
                item(key = "all") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("All videos", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        PillButton("Select", { nav.navigate(SelectRoute()) })
                        SortButton(
                            settings.sort, settings.sortDescending,
                            LibraryRules.isDefaultSort(settings.sort, settings.sortDescending),
                            onSort = { k -> scope.launch { SettingsStore.update(context) { it.copy(sort = k) } } },
                            onDirection = { d -> scope.launch { SettingsStore.update(context) { it.copy(sortDescending = d) } } },
                        )
                    }
                }
                item(key = "chips") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier.padding(bottom = 12.dp),
                    ) {
                        item(key = "all") { ChoicePill("All", filter == null, { filter = null }) }
                        items(chips, key = { it.name }) { k -> ChoicePill(k.label, filter == k.name, { filter = if (filter == k.name) null else k.name }) }
                    }
                }
            }
            itemsIndexed(items, key = { _, it -> it.key }) { i, item ->
                val v = shown[i]
                val rp = positions[item.key]
                VideoRow(
                    item = item,
                    meta = metaFor(v, lib!!.storageOf(v), now),
                    fresh = LibraryRules.isNew(v, rp != null && (rp.updatedAt > 0 || rp.watched), now),
                    progress = rp?.takeIf { !it.watched }?.fraction ?: 0f,
                    onClick = { Playback.play(context, items, i) },
                    onLongClick = { nav.navigate(VideoMenuRoute(item.toJson())) },
                    onMore = { nav.navigate(VideoMenuRoute(item.toJson())) },
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            if (lib != null && lib.permitted && visible.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        if (lib.videos.isEmpty()) "No videos on this phone yet. Videos you record, download or copy here show up by themselves."
                        else "Every video here is in a folder you hid or a camera clip left to Gallery. Settings brings them back.",
                    )
                }
            }
            if (items.isEmpty() && visible.isNotEmpty()) {
                item(key = "nofilter") { EmptyState("No videos of this kind.") }
            }
        }
        VideoDock(nav, MainTab.VIDEOS, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun ContinueTile(item: PlayItem, rp: ResumePoint, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.width(250.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VideoFrame(item, Modifier.fillMaxWidth(), corner = 18.dp, progress = rp.fraction, badge = sourceBadge(item))
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val where = item.subtitle.ifBlank { item.folderLabel }
            Text(
                listOf(LibraryRules.leftLabel(rp.leftMs), where).filter { it.isNotBlank() }.joinToString(" · "),
                fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(0.dp))
    }
}
