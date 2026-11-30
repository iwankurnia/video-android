package com.iwankurnia.video.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.data.VideoSort
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.BackButton
import com.iwankurnia.video.core.ui.BottomScrim
import com.iwankurnia.video.core.ui.EmptyState
import com.iwankurnia.video.core.ui.RoundIconButton
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.formatCount
import com.iwankurnia.video.core.ui.formatWhen
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.nav.FolderMenuRoute
import com.iwankurnia.video.nav.FolderRoute
import com.iwankurnia.video.nav.SelectRoute
import com.iwankurnia.video.nav.VideoMenuRoute
import kotlinx.coroutines.launch
import kotlin.random.Random

/** Default order inside a folder: newest first. */
val DEFAULT_FOLDER_SORT = VideoSort.DATE_ADDED to true

/** A folder's videos in its own order (Folder menu's "Sort this folder", else newest first). */
fun folderOrder(settings: AppSettings, folderKey: String): Pair<VideoSort, Boolean> =
    LibraryRules.folderSortOf(settings.folderSorts, folderKey) ?: DEFAULT_FOLDER_SORT

/**
 * One device folder (Folder board): Back, list/grid and ⋮ in a top row that moves with the title,
 * the folder's videos as a list or a two-column grid, and Play all / Shuffle / Select at the bottom.
 */
@Composable
fun FolderScreen(nav: NavController, route: FolderRoute) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = librarySnapshot()
    val settings = appSettings() ?: AppSettings()
    // Every video in the folder, also when it is hidden (so its menu can show it again).
    val inFolder = remember(lib, route.folderKey) { lib?.videos?.filter { it.folderKey == route.folderKey }.orEmpty() }
    val keys = remember(inFolder) { inFolder.map { it.key } }
    val positions = positionsFor(keys)
    val (sort, desc) = folderOrder(settings, route.folderKey)
    val lastPlayed = remember(positions, sort) { if (sort == VideoSort.LAST_PLAYED) positions.mapValues { it.value.updatedAt } else emptyMap() }
    val sorted = remember(inFolder, sort, desc, lastPlayed) { LibraryRules.sort(inFolder, sort, desc, lastPlayed) }
    val items = remember(sorted, lib) { lib?.playItems(sorted).orEmpty() }
    val now = remember(lib) { System.currentTimeMillis() }
    val first = inFolder.firstOrNull()
    val storage = first?.let { lib?.storageOf(it) } ?: StorageKind.PHONE
    val name = first?.let { LibraryRules.folderName(it) } ?: route.name
    val notWatched = remember(inFolder, positions) {
        inFolder.count { v ->
            val rp = positions[v.key]
            LibraryRules.lookFor(v, LookFor.NOT_WATCHED, rp?.watched == true, rp != null && rp.updatedAt > 0, false)
        }
    }
    val subtitle = if (first == null) (if (lib == null) "Looking for videos" else "No videos here any more") else listOf(
        if (inFolder.size == 1) "1 video" else "${formatCount(inFolder.size)} videos",
        formatBytes(inFolder.sumOf { it.sizeBytes }),
        LibraryRules.pathLabel(storage.label, first.relativePath),
    ).joinToString(" · ")
    val gridView = settings.folderGrid
    val back = dropUnlessResumed { nav.popBackStack() }

    val grid = rememberLazyGridState()
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (gridView) 2 else 1),
            state = grid,
            contentPadding = pagePadding(bottom = 130.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(if (gridView) 14.dp else 6.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                SubPageHeader(name, subtitle, Modifier.parallaxTitle(grid, "header")) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BackButton(back)
                        Spacer(Modifier.weight(1f))
                        RoundIconButton(
                            if (gridView) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                            if (gridView) "Show as a list" else "Show as a grid",
                            { scope.launch { SettingsStore.update(context) { it.copy(folderGrid = !it.folderGrid) } } },
                        )
                        RoundIconButton(Icons.Rounded.MoreVert, "Folder options", { nav.navigate(FolderMenuRoute(route.folderKey, name)) })
                    }
                }
            }
            if (first != null) {
                item(key = "line", span = { GridItemSpan(maxLineSpan) }) {
                    val parts = listOfNotNull(
                        LibraryRules.directionName(sort, desc).takeIf { sort == VideoSort.DATE_ADDED } ?: "${LibraryRules.sortName(sort)}, ${LibraryRules.directionName(sort, desc).lowercase()}",
                        "$notWatched not watched yet".takeIf { notWatched > 0 },
                    )
                    Text(
                        parts.joinToString(" · "), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
                    )
                }
            }
            itemsIndexed(items, key = { _, it -> it.key }) { i, item ->
                val v = sorted[i]
                val rp = positions[item.key]
                val progress = rp?.takeIf { !it.watched }?.fraction ?: 0f
                val menu = { nav.navigate(VideoMenuRoute(item.toJson())) }
                if (gridView) {
                    VideoTile(item, { Playback.play(context, items, i) }, progress = progress, onLongClick = menu)
                } else {
                    val meta = listOfNotNull(
                        formatWhen(v.dateAddedMs, now).ifBlank { null },
                        formatBytes(v.sizeBytes),
                        LibraryRules.resolutionTag(v.width, v.height).takeIf { it == "4K" } ?: if (v.upright) "upright" else null,
                    ).joinToString(" · ")
                    VideoRow(
                        item, meta, { Playback.play(context, items, i) },
                        fresh = LibraryRules.isNew(v, rp != null && (rp.updatedAt > 0 || rp.watched), now),
                        progress = progress, onLongClick = menu, onMore = menu,
                    )
                }
            }
            if (lib != null && first == null) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { EmptyState("This folder has no videos now.") }
            }
        }
        if (items.isNotEmpty()) {
            Box(Modifier.align(Alignment.BottomCenter)) {
                BottomScrim(Modifier.align(Alignment.BottomCenter), height = 140.dp)
                com.iwankurnia.video.core.ui.FitPill(listOf("Play all", "Shuffle", "Select"), iconCount = 2) {
                ActionPill {
                    Segment("Play all", { Playback.play(context, items, 0) }, icon = Icons.Rounded.PlayArrow, selected = true)
                    Segment("Shuffle", { Playback.play(context, items, Random.nextInt(items.size), shuffle = true) }, icon = Icons.Rounded.Shuffle)
                    Segment("Select", { nav.navigate(SelectRoute(route.folderKey)) })
                }
                }
            }
        }
    }
}
