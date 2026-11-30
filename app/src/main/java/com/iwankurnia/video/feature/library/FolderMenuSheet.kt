package com.iwankurnia.video.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.data.VideoSort
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.formatCount
import com.iwankurnia.video.nav.FolderMenuRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Folder menu board: watched marks for the whole folder, its own sort, hide or show it. */
@Composable
fun FolderMenuSheet(nav: NavController, route: FolderMenuRoute) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = librarySnapshot()
    val settings = appSettings() ?: AppSettings()
    val inFolder = remember(lib, route.folderKey) { lib?.videos?.filter { it.folderKey == route.folderKey }.orEmpty() }
    val keys = remember(inFolder) { inFolder.map { it.key } }
    val positions = positionsFor(keys)
    val allWatched = keys.isNotEmpty() && keys.all { positions[it]?.watched == true }
    val hidden = route.folderKey in settings.hiddenFolders
    val (sort, desc) = folderOrder(settings, route.folderKey)
    var sorting by remember { mutableStateOf(false) }
    val first = inFolder.firstOrNull()
    val line = if (first == null) null else listOf(
        if (inFolder.size == 1) "1 video" else "${formatCount(inFolder.size)} videos",
        formatBytes(inFolder.sumOf { it.sizeBytes }),
        LibraryRules.pathLabel((lib?.storageOf(first) ?: StorageKind.PHONE).label, first.relativePath),
    ).joinToString(" · ")

    fun setSort(s: VideoSort, d: Boolean) {
        scope.launch { SettingsStore.update(context) { it.copy(folderSorts = LibraryRules.withFolderSort(it.folderSorts, route.folderKey, s, d)) } }
    }

    LibrarySheet(onDismiss = { nav.popBackStack() }, label = "${route.name} folder") { close ->
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(route.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            if (line != null) Text(line, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val sortLine = LibraryRules.directionName(sort, desc).let { if (sort == VideoSort.DATE_ADDED) it else "${LibraryRules.sortName(sort)}, ${it.lowercase()}" }
        SheetGroup(
            listOf(
                {
                    SheetRow(
                        if (allWatched) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                        if (allWatched) "Mark all as not watched" else "Mark all as watched",
                        {
                            scope.launch {
                                withContext(Dispatchers.IO) { Positions.setWatched(keys, !allWatched) }
                                close()
                            }
                        },
                    )
                },
                {
                    SheetRow(Icons.AutoMirrored.Rounded.Sort, "Sort this folder", { sorting = !sorting }, subtitle = "$sortLine; other folders keep theirs")
                },
                {
                    SheetRow(
                        if (hidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        if (hidden) "Show this folder again" else "Hide this folder",
                        {
                            scope.launch {
                                SettingsStore.update(context) {
                                    it.copy(hiddenFolders = if (hidden) it.hiddenFolders - route.folderKey else it.hiddenFolders + route.folderKey)
                                }
                                close()
                            }
                        },
                        subtitle = if (hidden) "Hidden from Videos, Folders and Search" else "Its videos leave Videos and Search; files stay where they are",
                    )
                },
            ),
        )
        if (sorting) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Caption("Sort by", Modifier.padding(bottom = 4.dp))
                VideoSort.entries.forEach { k -> MenuOption(LibraryRules.sortName(k), selected = k == sort) { setSort(k, desc) } }
                MenuOption(LibraryRules.directionName(sort, desc), selected = false, icon = Icons.Rounded.SwapVert) { setSort(sort, !desc) }
            }
        }
    }
}
