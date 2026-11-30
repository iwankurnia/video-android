package com.iwankurnia.video.feature.extras

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.core.ui.BackButton
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.ScreenTitle
import com.iwankurnia.video.core.ui.VideoTheme
import com.iwankurnia.video.core.ui.VideoThumb
import com.iwankurnia.video.core.ui.formatDuration

/**
 * The Cast board: "Play on" (this phone, then the TVs on the Wi-Fi) until a TV is picked, then the
 * remote for it. Drawn over the dark player but in the app's own theme, like the canvas.
 */
@UnstableApi
@Composable
internal fun CastScreen(item: PlayItem, positionMs: Long, onClose: () -> Unit, onStop: (Long) -> Unit) {
    val context = LocalContext.current
    val settings by remember { SettingsStore.flow(context) }.collectAsState(initial = AppSettings())
    VideoTheme(settings.theme) {
        val cs = MaterialTheme.colorScheme
        val session by Cast.session.collectAsState()
        val devices by Cast.devices.collectAsState()
        val searching by Cast.searching.collectAsState()
        val connecting by Cast.connecting.collectAsState()
        val message by Cast.message.collectAsState()

        BackHandler(onBack = onClose)
        // A session for another video (the player moved on) is not this page's: pick a TV again.
        LaunchedEffect(item.key) { if (Cast.session.value?.item?.key != item.key) Cast.search(context) }
        // The TV went away: hand the video back to the phone where the TV had it.
        LaunchedEffect(Unit) {
            Cast.lostAt.collect { at ->
                if (at != null) {
                    Cast.lostAt.value = null
                    onStop(at)
                }
            }
        }

        val s = session?.takeIf { it.item.key == item.key }
        val title = if (s != null) "Casting" else "Play on"
        val sub = when {
            s != null -> "On ${s.renderer.name} · control it from here"
            searching && devices.isEmpty() -> "Looking on this Wi-Fi…"
            else -> CastText.found(devices.size)
        }

        val scroll = rememberScrollState()
        Surface(Modifier.fillMaxSize(), color = cs.surface, contentColor = cs.onSurface) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(scroll)
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 60.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Back and the title move as one block.
                Column(Modifier.parallaxTitle(scroll), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        BackButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterStart).semantics { contentDescription = "Back to the player" })
                    }
                    ScreenTitle(title, sub)
                }

                if (s == null) {
                    PickList(item, positionMs, devices, searching, connecting, onClose)
                    message?.let { Text(it, Modifier.padding(horizontal = 8.dp), fontSize = 14.sp, color = cs.error) }
                    if (!searching) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            PillButton("Search again", onClick = { Cast.search(context) }, icon = Icons.Rounded.Refresh)
                        }
                    }
                    Text(
                        "TVs, projectors and boxes on this Wi-Fi that accept DLNA. Video sends the file straight from the phone or the NAS; " +
                            "subtitles go along when the TV can show them.",
                        Modifier.padding(horizontal = 8.dp), fontSize = 13.sp, lineHeight = 18.sp, color = cs.onSurfaceVariant,
                    )
                } else {
                    Remote(s, onStop)
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun PickList(
    item: PlayItem,
    positionMs: Long,
    devices: List<Renderer>,
    searching: Boolean,
    connecting: String?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    Column(Modifier.semantics { contentDescription = "Play on" }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OptionRow(Icons.Rounded.PhoneAndroid, "This phone", "Playing now", selected = true, onClick = onClose)
        devices.forEach { r ->
            OptionRow(
                Icons.Rounded.Tv, r.name, if (connecting == r.id) "Connecting…" else r.kindLabel,
                selected = false, busy = connecting == r.id,
            ) { if (connecting == null) Cast.start(context, r, item, positionMs) }
        }
        if (devices.isEmpty() && searching) OptionRow(null, "Looking for TVs…", "They answer within a few seconds", selected = false, busy = true)
        if (devices.isEmpty() && !searching) OptionRow(Icons.Rounded.Tv, "No TVs found", "Check they're switched on and on this Wi-Fi", selected = false)
    }
}

/** A canvas ".opt" row: a 26 dp-round pill, icon, name, and the kind on the right. */
@Composable
private fun OptionRow(icon: ImageVector?, name: String, detail: String, selected: Boolean, busy: Boolean = false, onClick: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val bg = if (selected) cs.primaryContainer else cs.surfaceContainer
    val fg = if (selected) cs.onPrimaryContainer else cs.onSurface
    val muted = if (selected) cs.onPrimaryContainer.copy(alpha = 0.8f) else cs.onSurfaceVariant
    val content: @Composable () -> Unit = {
        Row(
            Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = if (selected) cs.onPrimaryContainer else cs.primary)
                else if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp))
            }
            Text(name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 13.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
        }
    }
    val mod = Modifier.fillMaxWidth().semantics {
        role = Role.RadioButton
        this.selected = selected
    }
    if (onClick != null) {
        Surface(onClick = onClick, shape = RoundedCornerShape(26.dp), color = bg, contentColor = fg, modifier = mod) { content() }
    } else {
        Surface(shape = RoundedCornerShape(26.dp), color = bg, contentColor = fg, modifier = mod) { content() }
    }
}

@UnstableApi
@Composable
private fun Remote(s: DlnaSession, onStop: (Long) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val pos by s.positionMs.collectAsState()
    val dur by s.durationMs.collectAsState()
    val playing by s.playing.collectAsState()
    val volume by s.volume.collectAsState()
    val subs by s.subtitles.collectAsState()
    var dragging by remember { mutableStateOf<Float?>(null) }

    VideoThumb(s.item, Modifier.fillMaxWidth().aspectRatio(16f / 9f), shape = RoundedCornerShape(28.dp)) {
        Row(
            Modifier.align(Alignment.TopStart).padding(12.dp).clip(CircleShape).background(Color(0x99000000)).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(Icons.Rounded.Cast, null, tint = Color.White, modifier = Modifier.size(13.dp))
            Text("On ${s.renderer.name}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(s.item.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(CastText.source(s.item, subs), fontSize = 14.sp, color = cs.onSurfaceVariant)
    }

    val shown = dragging?.toLong() ?: pos
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(formatDuration(shown), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        Slider(
            value = if (dur > 0) shown.coerceIn(0, dur).toFloat() else 0f,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { s.seekTo(it.toLong()) }
                dragging = null
            },
            valueRange = 0f..(dur.coerceAtLeast(1)).toFloat(),
            enabled = dur > 0,
            colors = SliderDefaults.colors(thumbColor = cs.primary, activeTrackColor = cs.primary, inactiveTrackColor = cs.surfaceContainerHighest),
            modifier = Modifier.weight(1f).semantics { contentDescription = "Position on the TV" },
        )
        Text(if (dur > 0) "-" + formatDuration((dur - shown).coerceAtLeast(0)) else "--:--", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
    }

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            CircleButton(Icons.Rounded.Replay10, "Back 10 seconds", 64, cs.surfaceContainerHigh, cs.onSurface) { s.skip(-10_000) }
            CircleButton(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (playing) "Pause on the TV" else "Play on the TV", 80, cs.primary, cs.onPrimary,
            ) { s.togglePlay() }
            CircleButton(Icons.Rounded.Forward10, "Forward 10 seconds", 64, cs.surfaceContainerHigh, cs.onSurface) { s.skip(10_000) }
        }
    }

    if (s.renderer.rendering != null) {
        val v = volume
        Row(
            Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(26.dp)).background(cs.surfaceContainer).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = cs.onSurface, modifier = Modifier.size(20.dp))
            Slider(
                value = (v ?: 0).toFloat(),
                onValueChange = { s.setVolume(it.toInt()) },
                valueRange = 0f..100f,
                enabled = v != null,
                colors = SliderDefaults.colors(thumbColor = cs.primary, activeTrackColor = cs.primary, inactiveTrackColor = cs.surfaceContainerHighest),
                modifier = Modifier.weight(1f).semantics { contentDescription = "TV volume" },
            )
            Text(v?.toString() ?: "–", fontSize = 14.sp, color = cs.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 28.dp))
        }
    }

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        PillButton("Stop casting", onClick = { onStop(Cast.stopAt()) })
    }
}

@Composable
private fun CircleButton(icon: ImageVector, label: String, size: Int, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        modifier = Modifier.size(size.dp).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(if (size >= 80) 32.dp else 26.dp))
        }
    }
}
