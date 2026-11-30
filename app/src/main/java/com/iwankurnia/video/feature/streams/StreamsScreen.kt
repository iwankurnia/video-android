package com.iwankurnia.video.feature.streams

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.ChoicePill
import com.iwankurnia.video.core.ui.DockPadding
import com.iwankurnia.video.core.ui.DockPaddingWithMini
import com.iwankurnia.video.core.ui.EmptyState
import com.iwankurnia.video.core.ui.ListRow
import com.iwankurnia.video.core.ui.MainTab
import com.iwankurnia.video.core.ui.NoteCard
import com.iwankurnia.video.core.ui.PILL_HEIGHT
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.PillStyle
import com.iwankurnia.video.core.ui.RoundIconButton
import com.iwankurnia.video.core.ui.ScreenTitle
import com.iwankurnia.video.core.ui.SectionTitle
import com.iwankurnia.video.core.ui.TitleSpace
import com.iwankurnia.video.core.ui.VideoDock
import com.iwankurnia.video.core.ui.formatCount
import com.iwankurnia.video.core.ui.groupShape
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.nav.SearchRoute
import com.iwankurnia.video.nav.SettingsRoute
import com.iwankurnia.video.nav.StreamAddRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Key the Add sheet sets on this page's back stack entry to show the list it just added. */
internal const val SELECT_LIST = "streams.select"

private const val ALL = "All"

/** Streams tab (Streams board): your lists, group chips, favourites, channels and list management. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StreamsScreen(nav: NavController, entry: NavBackStackEntry) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick by Streams.ticks.collectAsState()
    val refreshing by Streams.refreshing.collectAsState()
    val nowPlaying by Playback.nowPlaying.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        Streams.refreshDue()
        while (true) { delay(30_000); now = System.currentTimeMillis() }
    }

    val lists by produceState<List<StreamList>?>(null, tick) { value = withContext(Dispatchers.IO) { Streams.lists() } }
    var selected by rememberSaveable { mutableLongStateOf(0L) }
    var group by rememberSaveable { mutableStateOf(ALL) }
    val picked by entry.savedStateHandle.getStateFlow(SELECT_LIST, 0L).collectAsState()
    LaunchedEffect(picked) {
        if (picked > 0) { selected = picked; group = ALL; entry.savedStateHandle[SELECT_LIST] = 0L }
    }
    val all = lists.orEmpty()
    val current = all.firstOrNull { it.id == selected } ?: all.firstOrNull()

    val channels by produceState(emptyList<Channel>(), current?.id, tick) {
        value = current?.let { l -> withContext(Dispatchers.IO) { Streams.channels(l.id) } } ?: emptyList()
    }
    val favourites by produceState(emptyList<Channel>(), tick) { value = withContext(Dispatchers.IO) { Streams.favourites() } }
    val nowMap by produceState(emptyMap<String, NowOn>(), tick, now / 60_000, all.size) {
        value = withContext(Dispatchers.IO) { Streams.nowOn(all.map { it.id }, now) }
    }
    val favKeys = favourites.mapTo(HashSet()) { it.listId to it.key }

    val groups = remember(channels) { channels.map { it.group }.filter { it.isNotBlank() }.distinct() }
    val shownGroup = if (group in groups) group else ALL
    val shown = remember(channels, shownGroup) { if (shownGroup == ALL) channels else channels.filter { it.group == shownGroup } }
    var removing by remember { mutableStateOf<StreamList?>(null) }

    fun play(chans: List<Channel>, index: Int) {
        scope.launch {
            val items = withContext(Dispatchers.IO) { Streams.playItems(chans) }
            if (items.isNotEmpty()) Playback.play(context, items, index.coerceIn(0, items.lastIndex))
        }
    }
    fun flip(ch: Channel) {
        val on = (ch.listId to ch.key) !in favKeys
        scope.launch(Dispatchers.IO) { Streams.setFavourite(ch, on) }
    }

    val listState = rememberLazyListState()
    val gap = TitleSpace.GAP
    val total = all.sumOf { it.count }
    val subtitle = when {
        lists == null -> " "
        all.isEmpty() -> "Only lists and links you add"
        else -> "${channelsLabel(total)} from ${if (all.size == 1) "1 list" else "${all.size} lists"} you added"
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = if (nowPlaying?.soundOnly == true) DockPaddingWithMini else DockPadding),
                    ) {
            // No list-wide spacing: grouped rows sit 2 dp apart, sections 16 dp (TitleSpace.GAP).
            item(key = "head") {
                Row(
                    Modifier.parallaxTitle(listState, "head").statusBarsPadding().padding(top = 12.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ScreenTitle("Streams", subtitle, Modifier.weight(1f))
                    // Level with the title block's bottom line (the board's head aligns to the end).
                    Row(Modifier.padding(bottom = TitleSpace.AFTER), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RoundIconButton(Icons.Rounded.Search, "Search", { nav.navigate(SearchRoute) })
                        RoundIconButton(Icons.Rounded.Settings, "Settings", { nav.navigate(SettingsRoute) })
                    }
                }
            }

            if (lists != null && all.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.padding(top = gap), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        NoteCard(
                            title = "Only lists and links you add",
                            text = "Video doesn't bring any channels of its own. Add an M3U list by its link, one stream link, or an M3U file from your phone.",
                            accent = false,
                        )
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            PillButton("Add a list or a link", { nav.navigate(StreamAddRoute()) }, style = PillStyle.ACCENT, icon = Icons.Rounded.Add)
                        }
                    }
                }
            }

            if (all.isNotEmpty()) {
                item(key = "lists") {
                    LazyRow(Modifier.padding(top = gap), contentPadding = PaddingValues(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(all, key = { it.id }) { l ->
                            ListPill(l.name, l.count, l.id == current?.id) { selected = l.id; group = ALL }
                        }
                        item(key = "add") {
                            PillButton("Add", { nav.navigate(StreamAddRoute()) }, icon = Icons.Rounded.Add)
                        }
                    }
                }
                if (groups.isNotEmpty()) {
                    item(key = "groups") {
                        LazyRow(Modifier.padding(top = gap), contentPadding = PaddingValues(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf(ALL) + groups, key = { it }) { g ->
                                ChoicePill(g, g == shownGroup, { group = g })
                            }
                        }
                    }
                }

                item(key = "favs") {
                    Column(Modifier.padding(top = gap + 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionTitle("Favourites")
                        if (favourites.isEmpty()) {
                            Text(
                                "Tap the star on a channel, or press and hold it, to keep it here.",
                                modifier = Modifier.padding(horizontal = 8.dp),
                                fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LazyRow(contentPadding = PaddingValues(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                itemsIndexed(favourites, key = { _, c -> "${c.listId}/${c.key}" }) { i, c ->
                                    Column(
                                        Modifier
                                            .width(104.dp)
                                            .clip(MaterialTheme.shapes.large)
                                            .combinedClickable(
                                                role = Role.Button,
                                                onClickLabel = "Play",
                                                onLongClickLabel = "Remove from favourites",
                                                onLongClick = { flip(c) },
                                                onClick = { play(favourites, i) },
                                            ),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        ChannelLogo(c.name, c.logo, 88.dp)
                                        Text(
                                            c.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "chanTitle") {
                    Column(Modifier.padding(top = gap + 6.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(if (shownGroup == ALL) "All channels" else shownGroup)
                        if (current?.error?.isNotBlank() == true) {
                            NoteCard("Couldn't refresh this list: ${current.error}. The channels below are from the last time it was read.", accent = false)
                        }
                        if (shown.isEmpty() && current != null) EmptyState("No channels in this list yet.")
                    }
                }
                val hasGuide = current?.effectiveGuide?.isNotBlank() == true
                itemsIndexed(shown, key = { _, c -> "c/${c.listId}/${c.key}" }) { i, c ->
                    val fav = (c.listId to c.key) in favKeys
                    val on = Streams.nowFor(c, nowMap)
                    ListRow(
                        title = c.name,
                        subtitle = when {
                            on != null -> "Now: ${on.title} · until ${hhmm(on.untilMs)}"
                            hasGuide -> "Not in the guide"
                            current?.kind == ListKind.LINKS -> c.url
                            else -> "No guide in this list"
                        },
                        modifier = Modifier.padding(top = if (i == 0) 0.dp else 2.dp).clip(groupShape(i, shown.size)).background(MaterialTheme.colorScheme.surfaceContainer),
                        leading = { ChannelLogo(c.name, c.logo, 48.dp) },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(c.shownNumber.toString(), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                IconButton(
                                    onClick = { flip(c) },
                                    colors = IconButtonDefaults.iconButtonColors(contentColor = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
                                ) {
                                    Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarOutline, if (fav) "Remove ${c.name} from favourites" else "Add ${c.name} to favourites")
                                }
                            }
                        },
                        onClick = { play(shown, i) },
                        onLongClick = { flip(c) },
                        contentPadding = PaddingValues(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    )
                }
                item(key = "yoursTitle") { SectionTitle("Your lists", Modifier.padding(top = gap + 6.dp, bottom = 10.dp)) }
                itemsIndexed(all, key = { _, l -> "l/${l.id}" }) { i, l ->
                    ManageRow(
                        list = l, now = now, busy = l.id in refreshing,
                        modifier = Modifier.padding(top = if (i == 0) 0.dp else 2.dp).clip(groupShape(i, all.size)).background(MaterialTheme.colorScheme.surfaceContainer),
                        onRefresh = { Streams.refreshInBackground(l.id) },
                        onEdit = { nav.navigate(StreamAddRoute(l.id)) },
                        onRemove = { removing = l },
                    )
                }
            }
        }
        VideoDock(nav, MainTab.STREAMS, Modifier.align(Alignment.BottomCenter))
    }

    removing?.let { l ->
        val cs = MaterialTheme.colorScheme
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = cs.surfaceContainerHigh,
            titleContentColor = cs.onSurface,
            textContentColor = cs.onSurfaceVariant,
            title = { Text("Remove “${l.name}”?") },
            text = {
                Text(
                    "Its ${channelsLabel(l.count)} and your favourites from it leave Streams." +
                        if (l.kind == ListKind.FILE) " The file stays on your phone." else " You can add it again any time.",
                )
            },
            confirmButton = {
                PillButton("Remove", {
                    removing = null
                    scope.launch(Dispatchers.IO) { Streams.remove(l.id) }
                }, style = PillStyle.DANGER)
            },
            dismissButton = { PillButton("Cancel", { removing = null }) },
        )
    }
}

private fun channelsLabel(n: Int) = if (n == 1) "1 channel" else "${formatCount(n)} channels"

private fun hhmm(ms: Long): String = SimpleDateFormat("HH:mm", Locale.UK).format(Date(ms))

/** A list's pill: tonal when selected, its channel count dimmed after the name (board's .pill.tn). */
@Composable
private fun ListPill(name: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) cs.primaryContainer else cs.surfaceContainerHigh,
        contentColor = if (selected) cs.onPrimaryContainer else cs.onSurface,
        modifier = Modifier.height(PILL_HEIGHT),
    ) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
            Text(formatCount(count), fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, color = (if (selected) cs.onPrimaryContainer else cs.onSurface).copy(alpha = 0.7f))
        }
    }
}

/** One row of Your lists: name, count and when it was read, then Refresh, Edit and Remove. */
@Composable
private fun ManageRow(
    list: StreamList,
    now: Long,
    busy: Boolean,
    modifier: Modifier,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(list.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (busy) "${channelsLabel(list.count)} · reading it now" else RefreshRules.note(list, now),
                fontSize = 13.sp, lineHeight = 17.sp, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (list.kind != ListKind.LINKS) {
            if (busy) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = cs.primary, strokeWidth = 2.5.dp)
                }
            } else {
                RoundIconButton(Icons.Rounded.Refresh, "Refresh ${list.name}", onRefresh, size = 44.dp)
            }
        }
        RoundIconButton(Icons.Rounded.Edit, "Edit ${list.name}", onEdit, size = 44.dp)
        RoundIconButton(Icons.Rounded.DeleteOutline, "Remove ${list.name}", onRemove, size = 44.dp, content = cs.error)
    }
}
