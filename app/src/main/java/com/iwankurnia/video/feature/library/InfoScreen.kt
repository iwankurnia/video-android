package com.iwankurnia.video.feature.library

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.ui.BackButton
import com.iwankurnia.video.core.ui.EmptyState
import com.iwankurnia.video.core.ui.ListRow
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.formatDateTime
import com.iwankurnia.video.core.ui.formatDuration
import com.iwankurnia.video.core.ui.formatWhen
import com.iwankurnia.video.core.ui.parallaxTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Details (Info board): the file, the picture (resolution, codec, frame rate, bit rate, whether the
 * phone's chip plays it), and the sound and subtitle tracks the file carries. Picture and tracks
 * are read for files on the phone and downloaded copies; network items show what their source told.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InfoScreen(nav: NavController, itemJson: String) {
    val context = LocalContext.current
    val given = remember(itemJson) { decodePlayItem(itemJson) }
    val lib = librarySnapshot()
    val settings = appSettings() ?: AppSettings()
    val local = given?.let { lib?.byKey(it.key) }
    val item: PlayItem? = local?.let { it.toPlayItem(lib!!.storageOf(it)) } ?: given
    val rp = positionsFor(listOfNotNull(item?.key))[item?.key]
    val readable = item != null && (item.uri.startsWith("content://") || item.uri.startsWith("file://"))
    val details by produceState<MediaDetails?>(null, item?.uri) {
        value = if (readable) withContext(Dispatchers.IO) { MediaInfo.read(context, Uri.parse(item!!.uri)) } else null
    }
    val back = dropUnlessResumed { nav.popBackStack() }
    val scroll = rememberScrollState()

    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(pagePadding(bottom = 40.dp)),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (item == null) {
            Row { BackButton(back) }
            EmptyState("This video is not here any more.")
            return@Column
        }
        val durationMs = item.durationMs.takeIf { it > 0 } ?: rp?.durationMs ?: 0
        val where = if (local != null) LibraryRules.pathLabel(lib!!.storageOf(local).label, local.relativePath) else item.folderLabel.ifBlank { item.subtitle }
        val size = local?.sizeBytes ?: item.sizeBytes
        val sub = listOfNotNull(
            durationMs.takeIf { it > 0 }?.let(::formatDuration),
            size.takeIf { it > 0 }?.let(::formatBytes),
            where.substringBefore(" › ").ifBlank { null },
        ).joinToString(" · ")
        SubPageHeader(item.title, sub.ifBlank { null }, Modifier.parallaxTitle(scroll)) { Row { BackButton(back) } }

        VideoFrame(item, Modifier.fillMaxWidth(), corner = 24.dp, progress = rp?.takeIf { !it.watched }?.fraction ?: 0f)

        // File
        val fileRows = buildList {
            add("Name" to (local?.name ?: item.title))
            if (where.isNotBlank()) add("Where" to where)
            val added = local?.dateAddedMs?.takeIf { it > 0 }?.let { SimpleDateFormat("d MMM yyyy", Locale.UK).format(Date(it)) }
            val played = rp?.updatedAt?.takeIf { it > 0 }?.let { "last played ${lastPlayed(it)}" }
            val line = listOfNotNull(added, played).joinToString(" · ")
            if (line.isNotBlank()) add((if (added != null) "Added" else "Played") to line)
            if (local != null && local.dateTakenMs > 0) add("Recorded" to formatDateTime(local.dateTakenMs))
        }
        Section("File") { InfoRows(fileRows.map { it.first to it.second }) }

        val d = details
        if (readable) {
            if (d == null) {
                Section("Picture") { EmptyState("Reading the file") }
            } else {
                val w = d.width.takeIf { it > 0 } ?: local?.width ?: 0
                val h = d.height.takeIf { it > 0 } ?: local?.height ?: 0
                val chips = listOfNotNull(
                    if (w > 0 && h > 0) "$w × $h" else null,
                    d.codec.ifBlank { null },
                    if (d.hdr || (local != null && local.id in lib!!.hdr)) "HDR" else null,
                    MediaWords.fps(d.fps).ifBlank { null },
                    MediaWords.bitrate(d.bitrate).ifBlank { null },
                    when (d.hardware) {
                        true -> if (settings.hardwareDecoding) "Played by the phone's chip" else "Played in software"
                        false -> "Played in software"
                        null -> null
                    },
                )
                if (chips.isNotEmpty()) {
                    Section("Picture") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
                            chips.forEach { InfoChip(it) }
                        }
                    }
                }
                if (d.sound.isNotEmpty()) Section("Sound") { InfoRows(d.sound.map { it.title to it.detail }) }
                Section("Subtitles") {
                    if (d.subtitles.isNotEmpty()) InfoRows(d.subtitles.map { it.title to it.detail })
                    else InfoRows(listOf("None inside the file" to "Subtitle files beside it, and online ones, are picked in the player"))
                }
            }
        } else {
            Section("Picture and sound") {
                InfoRows(listOf("Read while it plays" to "Tracks of network videos show in the player's Subtitles and audio"))
            }
        }
    }
}

private fun lastPlayed(millis: Long): String {
    val day = formatWhen(millis)
    val time = SimpleDateFormat("HH:mm", Locale.UK).format(Date(millis))
    return if (day == "Today" || day == "Yesterday") "${day.lowercase()}, $time" else day
}

@Composable
private fun Section(caption: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Caption(caption)
        content()
    }
}

@Composable
private fun InfoRows(rows: List<Pair<String, String>>) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { i, (title, sub) ->
            ListRow(title, subtitle = sub.ifBlank { null }, modifier = Modifier.groupItem(i, rows.size, cs.surfaceContainer))
        }
    }
}
