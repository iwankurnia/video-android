package com.iwankurnia.video.feature.library

import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.ui.BottomScrim
import com.iwankurnia.video.core.ui.Cookie9
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.formatDuration
import com.iwankurnia.video.nav.SelectRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Select mode (Select board): a two-column grid where a tap toggles; picked tiles shrink with an
 * accent ring and a tick. The count sits in a cookie at the top centre between Cancel and Select
 * all; Share, Watched and Trash wait in the centred pill at the bottom.
 */
@Composable
fun SelectScreen(nav: NavController, route: SelectRoute) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val consent = rememberMediaConsent()
    val lib = librarySnapshot()
    val settings = appSettings() ?: AppSettings()
    val videos = remember(lib, settings, route.folderKey) {
        val all = lib?.videos.orEmpty()
        if (route.folderKey != null) {
            val (s, d) = folderOrder(settings, route.folderKey)
            LibraryRules.sort(all.filter { it.folderKey == route.folderKey }, s, d)
        } else {
            LibraryRules.sort(LibraryRules.visible(all, settings.hiddenFolders, settings.showCameraClips), settings.sort, settings.sortDescending)
        }
    }
    val items = remember(videos, lib) { lib?.playItems(videos).orEmpty() }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    val pickedSet = remember(picked, videos) { picked.toSet().intersect(videos.map { it.key }.toSet()) }
    val n = pickedSet.size
    val allPicked = n > 0 && n == videos.size
    val chosen = videos.filter { it.key in pickedSet }
    val cancel = dropUnlessResumed { nav.popBackStack() }

    val cs = MaterialTheme.colorScheme
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = top + 84.dp, bottom = bottomInset + 150.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(items, key = { _, it -> it.key }) { _, item ->
                val on = item.key in pickedSet
                val scale by animateFloatAsState(if (on) 0.9f else 1f, tween(140), label = "pick")
                Column(
                    Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { picked = if (on) picked - item.key else picked + item.key }
                        .semantics { role = Role.Checkbox; selected = on; contentDescription = item.title },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier.scale(scale)
                            .then(if (on) Modifier.border(3.dp, cs.primary, RoundedCornerShape(18.dp)) else Modifier),
                    ) {
                        VideoFrame(item, Modifier.fillMaxWidth(), corner = 18.dp, duration = if (item.durationMs > 0) formatDuration(item.durationMs) else "")
                        Box(
                            Modifier.align(Alignment.TopStart).padding(8.dp).size(28.dp).clip(CircleShape)
                                .background(if (on) cs.primary else Color.Black.copy(alpha = 0.35f))
                                .border(2.dp, Color.White, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(Icons.Rounded.Check, null, tint = cs.onPrimary, modifier = Modifier.size(18.dp)) }
                    }
                    Text(
                        item.title, modifier = Modifier.padding(horizontal = 4.dp),
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Top: a fade, Cancel and Select all on the edges, the count in a cookie in the true centre.
        Box(
            Modifier.fillMaxWidth().height(top + 96.dp)
                .background(Brush.verticalGradient(0f to cs.surface.copy(alpha = 0.94f), 0.6f to cs.surface.copy(alpha = 0.94f), 1f to cs.surface.copy(alpha = 0f))),
        )
        Box(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 12.dp).height(64.dp)) {
            PillButton("Cancel", cancel, Modifier.align(Alignment.CenterStart))
            Box(
                Modifier.align(Alignment.Center).size(64.dp).clip(Cookie9).background(cs.primary)
                    .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$n selected" },
                contentAlignment = Alignment.Center,
            ) { Text(n.toString(), color = cs.onPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold) }
            PillButton(
                if (allPicked) "Select none" else "Select all",
                { picked = if (allPicked) emptyList() else videos.map { it.key } },
                Modifier.align(Alignment.CenterEnd),
            )
        }

        Box(Modifier.align(Alignment.BottomCenter)) {
            BottomScrim(Modifier.align(Alignment.BottomCenter), height = 140.dp)
            com.iwankurnia.video.core.ui.FitPill(listOf("Share", "Watched", "Trash"), iconCount = 3) {
            ActionPill {
                Segment("Share", { shareVideos(context, chosen.map { Uri.parse(it.uri) }) }, icon = Icons.Rounded.Share, enabled = n > 0)
                Segment(
                    "Watched",
                    {
                        val keys = chosen.map { it.key }
                        scope.launch {
                            withContext(Dispatchers.IO) { Positions.setWatched(keys, true) }
                            nav.popBackStack()
                        }
                    },
                    icon = Icons.Rounded.DoneAll, enabled = n > 0,
                )
                Segment(
                    "Trash",
                    {
                        val uris = chosen.map { Uri.parse(it.uri) }
                        scope.launch {
                            if (consent.trash(uris)) {
                                VideoIndex.refresh()
                                nav.popBackStack()
                            }
                        }
                    },
                    icon = Icons.Rounded.Delete, danger = true, enabled = n > 0,
                )
            }
            }
        }
    }
}
