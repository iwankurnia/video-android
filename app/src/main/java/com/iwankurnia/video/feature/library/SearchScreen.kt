package com.iwankurnia.video.feature.library

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.BottomScrim
import com.iwankurnia.video.core.ui.ChoicePill
import com.iwankurnia.video.core.ui.formatCount
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.nav.VideoMenuRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

private val Context.searchStore by preferencesDataStore(name = "library_search")

/** The last few searches, newest first (kept only on this phone). */
object RecentSearches {
    private val KEY = stringPreferencesKey("recent")

    fun flow(context: Context): Flow<List<String>> =
        context.searchStore.data.map { p -> p[KEY]?.split('\n')?.filter { it.isNotBlank() }.orEmpty() }

    suspend fun add(context: Context, query: String) {
        context.searchStore.edit { p ->
            val now = p[KEY]?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
            p[KEY] = LibraryRules.addRecent(now, query.replace('\n', ' ')).joinToString("\n")
        }
    }
}

/**
 * Search (Search board): the field is pinned at the bottom beside a round Back, within thumb
 * reach. Before typing: recent searches and "Look for" tiles. Results are the phone's videos
 * ("On the phone") and channels from the stream lists ("Channels"); NAS folders are browsed, not
 * searched, in v1.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = librarySnapshot()
    val settings = appSettings() ?: AppSettings()
    val recentFlow = remember { RecentSearches.flow(context.applicationContext) }
    val recent by recentFlow.collectAsState(initial = emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var lookFor by rememberSaveable { mutableStateOf<String?>(null) }

    val visible = remember(lib, settings.hiddenFolders, settings.showCameraClips) {
        lib?.let { LibraryRules.visible(it.videos, settings.hiddenFolders, settings.showCameraClips) }.orEmpty()
    }
    val keys = remember(visible) { visible.map { it.key } }
    val positions = positionsFor(keys)
    val hdr = lib?.hdr.orEmpty()
    fun test(what: LookFor) = { v: com.iwankurnia.video.core.model.LocalVideo ->
        val rp = positions[v.key]
        LibraryRules.lookFor(v, what, rp?.watched == true, rp != null && rp.updatedAt > 0, v.id in hdr)
    }
    val counts = remember(visible, positions, hdr) { LookFor.entries.associateWith { w -> visible.count(test(w)) } }

    val q = query.trim()
    val look = lookFor?.let { runCatching { LookFor.valueOf(it) }.getOrNull() }
    val hits = remember(visible, q, look, positions) {
        val base = if (look != null) visible.filter(test(look)) else visible
        val matched = if (q.isEmpty()) (if (look != null) base else emptyList()) else base.filter { LibraryRules.matches(it, q) }
        LibraryRules.sort(matched, settings.sort, settings.sortDescending)
    }
    val items = remember(hits, lib) { lib?.playItems(hits).orEmpty() }
    val now = remember(lib) { System.currentTimeMillis() }
    val searching = q.isNotEmpty() || look != null
    // Channels from the user's own stream lists (streams track), only for typed searches.
    val channels by produceState(emptyList<com.iwankurnia.video.core.model.PlayItem>(), q, look) {
        value = if (q.isEmpty() || look != null) emptyList()
        else withContext(Dispatchers.IO) { runCatching { com.iwankurnia.video.feature.streams.Streams.search(q, 30) }.getOrDefault(emptyList()) }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty() && lookFor == null) runCatching { focus.requestFocus() } }

    fun keep(text: String) { scope.launch { RecentSearches.add(context, text) } }
    val back = {
        when {
            lookFor != null -> lookFor = null
            query.isNotEmpty() -> query = ""
            else -> nav.popBackStack()
        }
        Unit
    }

    BackHandler(enabled = lookFor != null) { lookFor = null }

    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(state = list, contentPadding = pagePadding(bottom = 140.dp), modifier = Modifier.fillMaxSize()) {
            item(key = "header") {
                Box(Modifier.parallaxTitle(list, "header").padding(bottom = 16.dp)) {
                    com.iwankurnia.video.core.ui.ScreenTitle("Search", look?.label ?: "Names, folders and channels", guessTop = 8.dp)
                }
            }
            if (!searching) {
                if (recent.isNotEmpty()) {
                    item(key = "recent") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 22.dp)) {
                            H2("Recent")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
                                recent.forEach { r -> ChoicePill(r, false, { query = r }) }
                            }
                        }
                    }
                }
                item(key = "look") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        H2("Look for")
                        LookFor.entries.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { w -> LookTile(w.label, counts[w] ?: 0, Modifier.weight(1f)) { lookFor = w.name } }
                                if (row.size == 1) Box(Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else if (items.isNotEmpty() || channels.isNotEmpty()) {
                if (items.isNotEmpty()) item(key = "phone") { H2("On the phone", Modifier.padding(bottom = 8.dp)) }
                itemsIndexed(items, key = { _, it -> it.key }) { i, item ->
                    val v = hits[i]
                    VideoRow(
                        item, metaFor(v, lib!!.storageOf(v), now).substringBeforeLast(" · "),
                        onClick = {
                            if (q.isNotEmpty()) keep(q)
                            Playback.play(context, items, i)
                        },
                        thumbWidth = 120.dp,
                        progress = positions[item.key]?.takeIf { !it.watched }?.fraction ?: 0f,
                        onLongClick = { nav.navigate(VideoMenuRoute(item.toJson())) },
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                if (channels.isNotEmpty()) {
                    item(key = "channels") { H2("Channels", Modifier.padding(top = if (items.isNotEmpty()) 16.dp else 0.dp, bottom = 8.dp)) }
                    itemsIndexed(channels, key = { _, it -> "ch-" + it.key }) { i, ch ->
                        VideoRow(
                            ch, ch.folderLabel,
                            onClick = {
                                keep(q)
                                Playback.play(context, channels, i)
                            },
                            thumbWidth = 120.dp,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                }
            } else {
                item(key = "none") {
                    Text(
                        if (q.isNotEmpty()) "Nothing called “$q” on the phone or in your stream lists." else "Nothing like that on the phone.",
                        fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }

        // The field, pinned at the bottom with a round Back (thumb reach).
        Box(Modifier.align(Alignment.BottomCenter)) {
            BottomScrim(Modifier.align(Alignment.BottomCenter), height = 130.dp)
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 28.dp).height(64.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val cs = MaterialTheme.colorScheme
                Surface(
                    onClick = back, shape = CircleShape, color = cs.surfaceContainerHigh, contentColor = cs.onSurface, shadowElevation = 8.dp,
                    modifier = Modifier.size(64.dp).semantics { contentDescription = "Back" },
                ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null) } }
                Row(
                    Modifier.weight(1f).height(64.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(cs.surfaceContainerHigh).padding(start = 20.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Search, null, tint = cs.onSurfaceVariant)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Search videos", fontSize = 17.sp, color = cs.onSurfaceVariant)
                        BasicTextField(
                            value = query, onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 17.sp, color = cs.onSurface),
                            cursorBrush = SolidColor(cs.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { if (q.isNotEmpty()) keep(q) }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Search videos" },
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear", tint = cs.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LookTile(label: String, count: Int, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.height(88.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer).clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        Text(formatCount(count), fontSize = 14.sp, color = cs.onSurfaceVariant)
    }
}
