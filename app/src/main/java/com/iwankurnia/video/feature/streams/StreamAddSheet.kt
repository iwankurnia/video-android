package com.iwankurnia.video.feature.streams

import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.navigation.NavController
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.PillStyle
import com.iwankurnia.video.core.ui.RoundIconButton
import com.iwankurnia.video.core.ui.Segmented
import com.iwankurnia.video.core.ui.SwitchRow
import com.iwankurnia.video.core.ui.groupShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private val KINDS = listOf(ListKind.LIST to "M3U list", ListKind.LINKS to "One link", ListKind.FILE to "File")

/**
 * Add to Streams (StreamAdd board), a real bottom sheet over Streams: an M3U list by its link,
 * one stream link, or an M3U file on the phone. [listId] > 0 edits that list instead.
 */
@Composable
fun StreamAddSheet(nav: NavController, listId: Long) {
    val editing = listId > 0
    val scope = rememberCoroutineScope()
    val tick by Streams.ticks.collectAsState()
    val existing by produceState<StreamList?>(null, listId, tick) {
        value = if (editing) withContext(Dispatchers.IO) { Streams.list(listId) } else null
    }
    val links by produceState(emptyList<Channel>(), listId, tick) {
        value = if (editing) withContext(Dispatchers.IO) { Streams.channels(listId) } else emptyList()
    }

    var kindName by rememberSaveable { mutableStateOf(ListKind.LIST.name) }
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var guide by rememberSaveable { mutableStateOf("") }
    var refreshDaily by rememberSaveable { mutableStateOf(true) }
    var fileUri by rememberSaveable { mutableStateOf<String?>(null) }
    var fileLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(existing) {
        val l = existing ?: return@LaunchedEffect
        if (loaded) return@LaunchedEffect
        kindName = l.kind.name; name = l.name; guide = l.guideUrl; refreshDaily = l.refreshDaily
        if (l.kind == ListKind.FILE) {
            fileUri = l.url
            fileLabel = withContext(Dispatchers.IO) { Streams.fileName(Uri.parse(l.url)) } ?: "The file you picked"
        } else url = l.url
        loaded = true
    }
    val kind = ListKind.valueOf(kindName)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            fileUri = uri.toString()
            problem = null
            scope.launch {
                val n = withContext(Dispatchers.IO) { Streams.fileName(uri) }
                fileLabel = n ?: "The file you picked"
                if (name.isBlank()) name = AddRules.defaultName(ListKind.FILE, "", n)
            }
        }
    }

    StreamSheet(onDismiss = { nav.popBackStack() }, label = if (editing) "Edit list" else "Add to Streams") { close ->
        Text(
            if (editing) "Edit ${existing?.name ?: "list"}" else "Add to Streams",
            modifier = Modifier.padding(horizontal = 6.dp),
            fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (!editing) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Segmented(
                    options = KINDS.map { it.second },
                    selected = KINDS.first { it.first == kind }.second,
                    onSelect = { label -> kindName = KINDS.first { it.second == label }.first.name; problem = null },
                    modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                )
            }
        }

        Field("Name", name, { name = it }, placeholder = if (kind == ListKind.LINKS && !editing) "Garden cam" else "Home IPTV", words = true)

        when {
            kind == ListKind.LIST -> Field("Link to the M3U list", url, { url = it; problem = null }, placeholder = "http://192.168.1.20:8080/tv.m3u", link = true)
            kind == ListKind.LINKS && !editing -> Field("Stream link (HLS, DASH, RTSP)", url, { url = it; problem = null }, placeholder = "rtsp://192.168.1.44/stream1", link = true)
            kind == ListKind.FILE -> FileField(fileLabel) { picker.launch(arrayOf("*/*")) }
        }

        if (kind == ListKind.LINKS && editing && links.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                links.forEachIndexed { i, c ->
                    Row(
                        Modifier.fillMaxWidth().clip(groupShape(i, links.size)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c.url, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        RoundIconButton(
                            Icons.Rounded.DeleteOutline, "Remove ${c.name}",
                            { scope.launch(Dispatchers.IO) { Streams.removeLink(c) } },
                            size = 44.dp, content = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        if (kind != ListKind.LINKS) {
            Field("TV guide link (XMLTV), if the list has one", guide, { guide = it; problem = null }, placeholder = "http://192.168.1.20:8080/epg.xml", link = true)
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                SwitchRow("Refresh the list every day", refreshDaily, { refreshDaily = it })
            }
        }

        Text(
            "Only lists and links you add. Video doesn't bring any channels of its own.",
            modifier = Modifier.padding(horizontal = 6.dp),
            fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        problem?.let {
            Text(
                it, modifier = Modifier.padding(horizontal = 6.dp),
                fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.error,
            )
        }

        PillButton(
            text = when {
                busy && kind != ListKind.LINKS -> "Reading the list…"
                busy -> "Adding…"
                editing -> "Save"
                else -> "Add"
            },
            onClick = {
                val p = AddRules.problem(kind, url, guide, fileUri != null)
                if (p != null && !(editing && kind == ListKind.LINKS)) { problem = p; return@PillButton }
                val finalName = name.trim().ifBlank { existing?.name ?: AddRules.defaultName(kind, url, fileLabel) }
                busy = true
                problem = null
                scope.launch {
                    try {
                        val id = when {
                            editing -> {
                                Streams.update(listId, finalName, url, guide, refreshDaily, fileUri?.let(Uri::parse))
                                listId
                            }
                            kind == ListKind.LIST -> Streams.addList(finalName, url, guide, refreshDaily)
                            kind == ListKind.FILE -> Streams.addFile(Uri.parse(fileUri), finalName, guide, refreshDaily)
                            else -> Streams.addLink(finalName, url)
                        }
                        nav.previousBackStackEntry?.savedStateHandle?.set(SELECT_LIST, id)
                        close()
                    } catch (e: Exception) {
                        problem = if (kind == ListKind.LINKS) "Couldn't add that link: ${Streams.reason(e)}" else AddRules.readError(Streams.reason(e))
                    } finally {
                        busy = false
                    }
                }
            },
            style = PillStyle.ACCENT,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A labelled pill text field (56 dp, the board's inputs). */
@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, placeholder: String, link: Boolean = false, words: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, modifier = Modifier.padding(horizontal = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Box(
            Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(cs.surfaceContainerHigh).padding(horizontal = 20.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) Text(placeholder, fontSize = 15.sp, color = cs.onSurfaceVariant.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = cs.onSurface, fontSize = if (link) 15.sp else 16.sp),
                cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(
                    capitalization = if (words) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
                    autoCorrectEnabled = !link,
                    keyboardType = if (link) KeyboardType.Uri else KeyboardType.Text,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The file choice for an M3U file on the phone: a pill that opens the system picker. */
@Composable
private fun FileField(label: String?, onPick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("M3U file on the phone", modifier = Modifier.padding(horizontal = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(cs.surfaceContainerHigh)
                .clickable(onClickLabel = "Choose the M3U file", onClick = onPick).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.FolderOpen, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Text(
                label ?: "Choose a file", fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (label == null) cs.onSurfaceVariant else cs.onSurface,
            )
        }
    }
}

/**
 * A real bottom sheet for a navigation `dialog<Route>` destination, drawn like Files' sheets: a
 * floating card 8 dp from the edges with 34 dp corners and a handle. The dialog window's own dim
 * is turned off so only the sheet's scrim darkens Streams underneath.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StreamSheet(onDismiss: () -> Unit, label: String, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setDimAmount(0f)
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // close() and the sheet's own dismiss can both fire for one closing; onDismiss pops the back
    // stack, so it runs once or it would pop Streams too.
    val dismissed = remember { AtomicBoolean(false) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val dismissOnce: () -> Unit = { if (dismissed.compareAndSet(false, true)) latestDismiss() }
    val close: () -> Unit = { scope.launch { sheet.hide() }.invokeOnCompletion { dismissOnce() } }
    ModalBottomSheet(
        onDismissRequest = dismissOnce,
        sheetState = sheet,
        containerColor = Color.Transparent,
        contentColor = cs.onSurface,
        tonalElevation = 0.dp,
        shape = RectangleShape,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Column(
            Modifier
                .imePadding()
                .navigationBarsPadding()
                .padding(8.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(34.dp))
                .background(cs.surfaceContainerLow)
                .verticalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 18.dp)
                .semantics { paneTitle = label },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(cs.outline.copy(alpha = 0.6f)))
            content(close)
        }
    }
}
