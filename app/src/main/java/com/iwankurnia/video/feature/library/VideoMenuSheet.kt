package com.iwankurnia.video.feature.library

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.player.Hooks
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.PillStyle
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.formatDuration
import com.iwankurnia.video.nav.FolderRoute
import com.iwankurnia.video.nav.InfoRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Video menu board as a real sheet. Phone videos get everything (Share, Rename, Open its
 * folder, Move to Trash); NAS, DLNA and downloaded items only what applies, plus "Download for
 * offline" when the network track can fetch them.
 */
@Composable
fun VideoMenuSheet(nav: NavController, itemJson: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val consent = rememberMediaConsent()
    val given = remember(itemJson) { decodePlayItem(itemJson) }
    val lib = librarySnapshot()
    val local = given?.let { lib?.byKey(it.key) }
    val item = local?.let { it.toPlayItem(lib!!.storageOf(it)) } ?: given
    val positions = positionsFor(listOfNotNull(item?.key))
    val rp = item?.let { positions[it.key] }
    var renaming by remember { mutableStateOf(false) }
    var renameFailed by remember { mutableStateOf(false) }

    LibrarySheet(onDismiss = { nav.popBackStack() }, label = item?.title ?: "Video") { close ->
        if (item == null) {
            Text("This video is not here any more.", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
            return@LibrarySheet
        }
        val cs = MaterialTheme.colorScheme
        val durationMs = item.durationMs.takeIf { it > 0 } ?: rp?.durationMs ?: 0
        Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            VideoFrame(
                item, Modifier.width(120.dp), corner = 14.dp,
                duration = if (durationMs > 0) formatDuration(durationMs) else "",
                progress = rp?.takeIf { !it.watched }?.fraction ?: 0f,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = if (local != null) {
                    listOfNotNull(LibraryRules.folderName(local), lib!!.storageOf(local).label.takeIf { lib.storageOf(local) != StorageKind.PHONE }, formatBytes(local.sizeBytes)).joinToString(" · ")
                } else listOfNotNull(item.subtitle.ifBlank { item.folderLabel }.ifBlank { null }, item.sizeBytes.takeIf { it > 0 }?.let(::formatBytes)).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val stopped = when {
                    rp == null -> null
                    rp.watched -> "Watched"
                    rp.positionMs > 0 -> "Stopped at ${formatDuration(rp.positionMs)}"
                    else -> null
                }
                if (stopped != null) Text(stopped, fontSize = 13.sp, color = cs.onSurfaceVariant)
            }
        }

        if (renaming && local != null) {
            RenameBox(
                initial = LibraryRules.titleOf(local.name),
                failed = renameFailed,
                onCancel = { renaming = false; renameFailed = false },
                onRename = { typed ->
                    val newName = LibraryRules.renamed(typed, local.name)
                    if (newName == null || newName == local.name) {
                        renaming = false
                    } else {
                        scope.launch {
                            if (consent.rename(Uri.parse(local.uri), newName)) close() else renameFailed = true
                        }
                    }
                },
            )
            return@LibrarySheet
        }

        val started = rp != null && !rp.watched && rp.positionMs > 0
        if (started) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Carry on", { Playback.play(context, listOf(item)); close() }, Modifier.weight(1f), style = PillStyle.ACCENT, icon = Icons.Rounded.PlayArrow)
                PillButton("From the start", { Playback.play(context, listOf(item), fromStart = true); close() }, Modifier.weight(1f), icon = Icons.Rounded.Replay)
            }
        } else {
            PillButton("Play", { Playback.play(context, listOf(item), fromStart = true); close() }, Modifier.fillMaxWidth(), style = PillStyle.ACCENT, icon = Icons.Rounded.PlayArrow)
        }

        val watched = rp?.watched == true
        val rows = mutableListOf<@Composable () -> Unit>()
        rows += {
            SheetRow(
                if (watched) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                if (watched) "Mark as not watched" else "Mark as watched",
                { scope.launch { withContext(Dispatchers.IO) { Positions.setWatched(listOf(item.key), !watched) } } },
            )
        }
        if (local != null) {
            rows += { SheetRow(Icons.Rounded.Share, "Share", { shareVideos(context, listOf(Uri.parse(local.uri)), local.mime); close() }) }
            rows += { SheetRow(Icons.Rounded.DriveFileRenameOutline, "Rename", { renaming = true }) }
            rows += {
                SheetRow(
                    Icons.AutoMirrored.Rounded.DriveFileMove, "Open its folder",
                    {
                        nav.popBackStack()
                        nav.navigate(FolderRoute(local.folderKey, LibraryRules.folderName(local)))
                    },
                    subtitle = item.folderLabel,
                )
            }
        }
        val downloads = Hooks.downloads
        if (local == null && downloads != null && downloads.canDownload(item)) {
            rows += { SheetRow(Icons.Rounded.CloudDownload, "Download for offline", { downloads.enqueue(context, listOf(item)); close() }) }
        }
        rows += {
            SheetRow(Icons.Rounded.Info, "Details", {
                nav.popBackStack()
                nav.navigate(InfoRoute(item.toJson()))
            })
        }
        if (local != null) {
            rows += {
                SheetRow(
                    Icons.Rounded.Delete, "Move to Trash",
                    {
                        scope.launch {
                            if (consent.trash(listOf(Uri.parse(local.uri)))) {
                                VideoIndex.refresh()
                                close()
                            }
                        }
                    },
                    subtitle = "Kept 30 days, also shown in Gallery and Files",
                    danger = true,
                )
            }
        }
        SheetGroup(rows)
    }
}

@Composable
private fun RenameBox(initial: String, failed: Boolean, onCancel: () -> Unit, onRename: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Caption("New name")
        Box(
            Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(cs.surfaceContainerHigh).padding(horizontal = 20.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value, onValueChange = { value = it }, singleLine = true,
                textStyle = TextStyle(fontSize = 17.sp, color = cs.onSurface),
                cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onRename(value.text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        if (failed) Text("Android did not allow the new name.", fontSize = 13.sp, color = cs.error, modifier = Modifier.padding(horizontal = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Cancel", onCancel, Modifier.weight(1f))
            PillButton("Rename", { onRename(value.text) }, Modifier.weight(1f), style = PillStyle.ACCENT, enabled = value.text.isNotBlank())
        }
    }
}
