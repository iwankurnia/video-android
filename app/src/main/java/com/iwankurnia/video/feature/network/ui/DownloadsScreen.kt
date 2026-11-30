package com.iwankurnia.video.feature.network.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.BackButton
import com.iwankurnia.video.core.ui.EmptyState
import com.iwankurnia.video.core.ui.PILL_HEIGHT
import com.iwankurnia.video.core.ui.RoundIconButton
import com.iwankurnia.video.core.ui.ScreenTitle
import com.iwankurnia.video.core.ui.ThinBar
import com.iwankurnia.video.core.ui.VideoThumb
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.feature.network.downloads.DlState
import com.iwankurnia.video.feature.network.downloads.DownloadMachine
import com.iwankurnia.video.feature.network.downloads.DownloadRow
import com.iwankurnia.video.feature.network.downloads.NetworkWatch
import com.iwankurnia.video.feature.network.downloads.VideoDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Downloaded (Downloads board): storage, what is still copying, what plays offline. */
@Composable
fun DownloadsScreen(nav: NavController) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val ticks by VideoDownloads.ticks.collectAsState()
    val live by VideoDownloads.live.collectAsState()
    val speed by VideoDownloads.speed.collectAsState()
    val waiting by VideoDownloads.waiting.collectAsState()
    val net by NetworkWatch.state.collectAsState()
    val data by produceState<Pair<List<DownloadRow>, Pair<Long, Long>>?>(null, ticks) {
        value = withContext(Dispatchers.IO) { VideoDownloads.rows() to VideoDownloads.storage(context) }
    }
    val rows = data?.first.orEmpty()
    val ready = rows.filter { it.state == DlState.DONE }
    val busy = rows.filter { it.state != DlState.DONE }
    val keys = remember(ready) { ready.map { it.key } }
    val resume by remember(keys) { Positions.live { Positions.forKeys(keys) } }.collectAsState(initial = emptyMap())
    var cancel by remember { mutableStateOf<DownloadRow?>(null) }

    val subtitle = listOfNotNull(
        "${ready.size} ready",
        busy.size.takeIf { it > 0 }?.let { "$it downloading" },
    ).joinToString(" · ")

    val list = rememberLazyListState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().background(cs.surface),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = top, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item(key = "header") {
            Column(Modifier.parallaxTitle(list, "header")) {
                Box(Modifier.fillMaxWidth().height(PILL_HEIGHT)) {
                    BackButton({ nav.popBackStack() }, Modifier.align(Alignment.CenterStart))
                }
                ScreenTitle("Downloaded", subtitle)
            }
        }
        item(key = "storage") {
            val (used, free) = data?.second ?: (0L to 0L)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer).padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Phone storage", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                    Text("${formatBytes(used)} of ${formatBytes(free)} free used by Video", fontSize = 14.sp, color = cs.onSurfaceVariant)
                }
                ThinBar(if (used + free > 0) used.toFloat() / (used + free) else 0f, height = 10.dp)
            }
        }
        if (busy.isNotEmpty()) item(key = "busy") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeading("Downloading")
                busy.forEach { r ->
                    val bytes = live[r.key] ?: r.bytes
                    val running = r.state == DlState.RUNNING || r.state == DlState.QUEUED
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainer).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        VideoThumb(null, r.key, Modifier.width(120.dp).aspectRatio(16f / 9f), shape = RoundedCornerShape(14.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(r.item.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                            Text(
                                DownloadMachine.line(r.state, bytes, r.total, speed, wifi = !net.metered, waiting = waiting, error = r.error),
                                fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = if (r.state == DlState.FAILED) cs.error else cs.onSurfaceVariant,
                            )
                            ThinBar(if (r.total > 0) bytes.toFloat() / r.total else 0f, Modifier.padding(top = 6.dp), height = 6.dp)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            when {
                                running -> RoundIconButton(Icons.Rounded.Pause, "Pause the download", { VideoDownloads.pause(listOf(r.key)) }, size = 44.dp)
                                r.state == DlState.FAILED -> RoundIconButton(Icons.Rounded.Refresh, "Try the download again", { VideoDownloads.resume(context, listOf(r.key)) }, size = 44.dp)
                                else -> RoundIconButton(Icons.Rounded.PlayArrow, "Carry on downloading", { VideoDownloads.resume(context, listOf(r.key)) }, size = 44.dp)
                            }
                            RoundIconButton(Icons.Rounded.Close, "Cancel the download of ${r.item.title}", { cancel = r }, size = 44.dp)
                        }
                    }
                }
            }
        }
        item(key = "ready") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeading("Ready offline")
                if (data != null && ready.isEmpty()) {
                    EmptyState("Nothing downloaded yet. Tap the arrow beside a video on your NAS or a media server to keep a copy here.")
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ready.forEachIndexed { i, r ->
                        val item = VideoDownloads.playable(r)
                        val point = resume[r.key]
                        val meta = listOfNotNull(
                            VideoDownloads.sourceName(r.item).takeIf { it.isNotBlank() },
                            formatBytes(item.sizeBytes).takeIf { item.sizeBytes > 0 },
                            "with subtitles".takeIf { r.subtitlePaths.isNotEmpty() },
                        ).joinToString(" · ")
                        VideoRow(
                            item = item,
                            meta = meta,
                            durationMs = item.durationMs.takeIf { it > 0 } ?: point?.durationMs ?: 0,
                            resume = if (point != null && !point.watched) point.fraction else 0f,
                            thumbWidth = 120.dp,
                            onClick = { Playback.play(context, ready.map(VideoDownloads::playable), i) },
                            trailing = {
                                RoundIconButton(Icons.Rounded.Close, "Remove the download of ${r.item.title}", { VideoDownloads.remove(context, listOf(r.key)) }, size = 44.dp)
                            },
                        )
                    }
                }
                Text(
                    "Downloads keep their subtitles and where you stopped. Removing one leaves the copy on the NAS.",
                    Modifier.padding(horizontal = 8.dp), fontSize = 13.sp, lineHeight = 18.sp, color = cs.onSurfaceVariant,
                )
            }
        }
    }

    cancel?.let { r ->
        AlertDialog(
            onDismissRequest = { cancel = null },
            title = { Text("Cancel this download?") },
            text = { Text("${r.item.title} stops downloading and what has come in so far is deleted. The copy on the server stays.") },
            confirmButton = {
                TextButton({ VideoDownloads.remove(context, listOf(r.key)); cancel = null }) { Text("Cancel download", color = cs.error) }
            },
            dismissButton = { TextButton({ cancel = null }) { Text("Keep it") } },
            containerColor = cs.surfaceContainerHigh,
            titleContentColor = cs.onSurface,
            textContentColor = cs.onSurfaceVariant,
        )
    }
}
