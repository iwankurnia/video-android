package com.iwankurnia.video.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.ui.ChoicePill
import com.iwankurnia.video.core.ui.Cookie9
import com.iwankurnia.video.core.ui.EmptyState
import com.iwankurnia.video.core.ui.ListRow
import com.iwankurnia.video.core.ui.MainTab
import com.iwankurnia.video.core.ui.VideoDock
import com.iwankurnia.video.core.ui.VideoThumb
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.formatCount
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.nav.DownloadsRoute
import com.iwankurnia.video.nav.FolderRoute
import com.iwankurnia.video.nav.SearchRoute
import com.iwankurnia.video.nav.SettingsRoute

/**
 * The Folders tab (Folders board): storage chips, a three-column grid of cookie covers with the
 * newest video's frame, then rows to the hidden folders and to network downloads.
 */
@Composable
fun FoldersScreen(nav: NavController) {
    val lib = librarySnapshot()
    val settings = appSettings() ?: AppSettings()
    val visible = remember(lib, settings.hiddenFolders, settings.showCameraClips) {
        lib?.let { LibraryRules.visible(it.videos, settings.hiddenFolders, settings.showCameraClips) }.orEmpty()
    }
    val keys = remember(visible) { visible.map { it.key } }
    val positions = positionsFor(keys)
    val now = remember(lib) { System.currentTimeMillis() }
    val folders = remember(visible, positions) {
        LibraryRules.folders(visible, { k -> positions[k]?.let { it.updatedAt > 0 || it.watched } == true }, now)
    }
    val storages = remember(folders, lib) { folders.mapNotNull { f -> lib?.volumes?.get(f.volume)?.kind ?: StorageKind.PHONE }.toSet() }
    var place by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = remember(folders, place, lib) {
        if (place == null) folders else folders.filter { (lib?.volumes?.get(it.volume)?.kind ?: StorageKind.PHONE).name == place }
    }
    val hidden = settings.hiddenFolders
    val hiddenNames = remember(hidden, lib) {
        hidden.map { key ->
            lib?.videos?.firstOrNull { it.folderKey == key }?.let { LibraryRules.folderName(it) }
                ?: key.substringAfter(':').trimEnd('/').substringAfterLast('/').ifBlank { key }
        }.sortedBy { it.lowercase() }
    }

    val placeText = place?.let { p -> StorageKind.valueOf(p).label } ?: LibraryRules.storagesLabel(storages)
    val subtitle = "${if (shown.size == 1) "1 folder" else "${formatCount(shown.size)} folders"} · $placeText"
    val grid = rememberLazyGridState()
    val bottom = tabBottomPadding()
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = grid,
            contentPadding = pagePadding(bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                TabHeader("Folders", subtitle, { nav.navigate(SearchRoute) }, { nav.navigate(SettingsRoute) }, Modifier.parallaxTitle(grid, "header"), bottomGap = 14.dp)
            }
            if (storages.size > 1) {
                item(key = "places", span = { GridItemSpan(maxLineSpan) }) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                        item { ChoicePill("Everywhere", place == null, { place = null }) }
                        items(StorageKind.entries.filter { it in storages }, key = { it.name }) { k ->
                            ChoicePill(k.label, place == k.name, { place = k.name })
                        }
                    }
                }
            }
            items(shown, key = { it.key }) { f ->
                FolderCover(f) { nav.navigate(FolderRoute(f.key, f.name)) }
            }
            if (lib != null && shown.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState(if (!lib.permitted) "Allow Videos on the Videos tab to see your folders." else "No folders with videos here.")
                }
            }
            item(key = "rows", span = { GridItemSpan(maxLineSpan) }) {
                val cs = MaterialTheme.colorScheme
                Column(Modifier.padding(top = 4.dp)) {
                    ListRow(
                        "Folders you hid",
                        subtitle = hiddenNames.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "Hide one from its ⋮ menu",
                        leading = { RowIcon(Icons.Rounded.VisibilityOff) },
                        trailing = { Text(hidden.size.toString(), fontSize = 14.sp, color = cs.onSurfaceVariant) },
                        onClick = { nav.navigate(SettingsRoute) },
                        modifier = Modifier.groupItem(0, 2, cs.surfaceContainer),
                    )
                    ListRow(
                        "Downloaded from the network",
                        subtitle = "Kept in Video's own folder",
                        leading = { RowIcon(Icons.Rounded.CloudDownload) },
                        onClick = { nav.navigate(DownloadsRoute) },
                        modifier = Modifier.groupItem(1, 2, cs.surfaceContainer),
                    )
                }
            }
        }
        VideoDock(nav, MainTab.FOLDERS, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
fun RowIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(44.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun FolderCover(f: FolderInfo, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val storageHint = f.newest
    Column(
        Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            VideoThumb(storageHint.uri, storageHint.key, Modifier.fillMaxSize(), shape = Cookie9)
            if (f.newCount > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(end = 2.dp, top = 6.dp).heightIn(min = 26.dp).widthIn(min = 26.dp)
                        .clip(CircleShape).background(cs.primary).padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(f.newCount.toString(), color = cs.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Text(f.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${formatCount(f.count)} · ${formatBytes(f.sizeBytes)}",
            fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1,
            modifier = Modifier.padding(bottom = 2.dp).height(16.dp),
        )
    }
}
