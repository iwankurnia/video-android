package com.iwankurnia.video.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.player.Hooks
import com.iwankurnia.video.core.ui.PILL_HEIGHT
import com.iwankurnia.video.core.ui.formatBytes
import kotlinx.coroutines.launch

/** The side sheets over the player: Subtitles and audio, the player menu. */
@Composable
fun PlayerSheets(activity: PlayerActivity, sheet: PlayerSheet, portrait: Boolean, onSheet: (PlayerSheet) -> Unit) {
    val open = sheet != PlayerSheet.NONE
    AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.fillMaxSize().background(PlayerColours.scrim)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSheet(PlayerSheet.NONE) }
                .semantics { contentDescription = "Close" },
        )
    }
    // Keeps drawing the last sheet while it slides away.
    var shownSheet by remember { mutableStateOf(PlayerSheet.TRACKS) }
    LaunchedEffect(sheet) { if (sheet != PlayerSheet.NONE) shownSheet = sheet }
    val lastSheet = if (open) sheet else shownSheet
    val width = if (lastSheet == PlayerSheet.MENU) 460.dp else 380.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = !portrait
        AnimatedVisibility(
            open,
            enter = if (side) slideInHorizontally { it } + fadeIn() else slideInVertically { it } + fadeIn(),
            exit = if (side) slideOutHorizontally { it } + fadeOut() else slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(if (side) Alignment.CenterEnd else Alignment.BottomCenter),
        ) {
            val shape = if (side) RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp) else RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
            Surface(
                shape = shape,
                color = PlayerColours.sheet,
                contentColor = PlayerColours.text,
                modifier = if (side) Modifier.fillMaxHeight().width(minOf(width, maxWidth)) else Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.82f),
            ) {
                Column(
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 22.dp, end = 20.dp, top = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (lastSheet) {
                        PlayerSheet.TRACKS -> TracksSheet(activity)
                        PlayerSheet.MENU -> MenuSheet(activity, portrait, onSheet)
                        PlayerSheet.NONE -> {}
                    }
                }
            }
        }
    }
}

// ---- Tracks (Subtitles / Audio / Style) ----

@Composable
private fun ColumnScope.TracksSheet(activity: PlayerActivity) {
    val e = PlayerEngine
    val s = e.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(0) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassPill(color = PlayerColours.chip) {
            listOf("Subtitles", "Audio", "Style").forEachIndexed { i, t -> PillItem(t, { tab = i }, on = tab == i) }
        }
    }
    when (tab) {
        0 -> {
            val choices = e.textChoices()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OptRow("Off", "", !e.textOn) { e.subtitlesOff() }
                choices.forEach { c -> OptRow(c.label, c.note, c.selected) { e.selectTrack(c) } }
            }
            SheetPill("Load a file", Icons.Rounded.FileOpen, Modifier.fillMaxWidth()) { activity.pickSubtitleFile() }
            PanelLabel("In sync with the picture")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val earlierOk = e.offsetCanGoEarlier || e.offsetMs > 0
                SheetCircle(Icons.Rounded.Remove, "Subtitles earlier by 0.1 seconds", enabled = earlierOk) { e.nudgeOffset(later = false) }
                Text(PlayerTime.offset(e.offsetMs), fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, style = TabularNums, modifier = Modifier.weight(1f))
                SheetCircle(Icons.Rounded.Add, "Subtitles later by 0.1 seconds") { e.nudgeOffset(later = true) }
            }
            if (e.textOn && !e.offsetCanGoEarlier) {
                Text("Subtitles inside the video can only be moved later.", fontSize = 12.sp, color = PlayerColours.muted, modifier = Modifier.padding(horizontal = 6.dp))
            }
        }
        1 -> {
            val audio = e.audioChoices()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (audio.isEmpty()) OptRow("No sound in this video", "", false) {}
                audio.forEach { c -> OptRow(c.label, c.note, c.selected) { e.selectTrack(c) } }
            }
            SwitchOpt("Boost quiet speech", e.boost) { e.changeBoost(it) }
        }
        else -> {
            PanelLabel("Text size")
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                GlassPill(color = PlayerColours.chip) {
                    listOf("Small", "Normal", "Large", "Huge").forEachIndexed { i, t ->
                        PillItem(t, { scope.launch { SettingsStore.update(context) { it.copy(subtitleSize = i) } } }, on = s.subtitleSize == i)
                    }
                }
            }
            PanelLabel("Colour")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                SUBTITLE_COLOURS.forEach { (name, argb) ->
                    val on = s.subtitleColour == argb
                    Box(
                        Modifier
                            .size(44.dp)
                            .then(if (on) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape).padding(5.dp) else Modifier)
                            .clip(CircleShape)
                            .background(Color(argb.toInt()))
                            .clickable { scope.launch { SettingsStore.update(context) { it.copy(subtitleColour = argb) } } }
                            .semantics { contentDescription = name; role = Role.RadioButton; selected = on },
                    )
                }
            }
            SwitchOpt("Dark box behind the text", s.subtitleBox) { v -> scope.launch { SettingsStore.update(context) { it.copy(subtitleBox = v) } } }
            SwitchOpt("Lift above the controls", s.subtitleLift) { v -> scope.launch { SettingsStore.update(context) { it.copy(subtitleLift = v) } } }
        }
    }
}

private val SUBTITLE_COLOURS = listOf(
    "White" to 0xFFFFFFFFL,
    "Yellow" to 0xFFFFE066L,
    "Sky" to 0xFF9FD0FFL,
    "Rose" to 0xFFFFB3CFL,
)

// ---- Player menu (PlayerMenu board) ----

@Composable
private fun ColumnScope.MenuSheet(activity: PlayerActivity, portrait: Boolean, onSheet: (PlayerSheet) -> Unit) {
    val e = PlayerEngine
    val item = e.item ?: return
    val live = item.isLive
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads = Hooks.downloads?.takeIf { runCatching { it.canDownload(item) }.getOrDefault(false) }

    if (portrait) {
        MenuGroup {
            MenuRow(Icons.Rounded.Subtitles, "Subtitles and audio", "Tracks, sync and style", onClick = { onSheet(PlayerSheet.TRACKS) })
        }
    }
    if (!live) {
        PanelLabel("Speed · ${Speeds.label(e.speed)}")
        GlassPill(Modifier.fillMaxWidth(), color = PlayerColours.chip) {
            Speeds.menu.forEach { sp ->
                PillItem(Speeds.label(sp), { e.changeSpeed(sp) }, Modifier.weight(1f), on = kotlin.math.abs(e.speed - sp) < 0.001f, horizontalPadding = 0.dp)
            }
        }
    }
    PanelLabel(e.sleepMinutesLeft?.let { "Sleep timer · $it min left" } ?: "Sleep timer")
    // Centred while it fits; scrolls sideways when it doesn't.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SleepChoice.entries.forEach { c ->
                if (c == SleepChoice.END && live) return@forEach
                SheetChip(c.label, e.sleep == c) { e.changeSleep(c) }
            }
        }
    }
    if (!live) {
        PanelLabel("Repeat")
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            GlassPill(color = PlayerColours.chip) {
                RepeatChoice.entries.forEach { r ->
                    if (r == RepeatChoice.ALL && e.items.size <= 1) return@forEach
                    PillItem(r.label, { e.changeRepeat(r) }, on = e.repeat == r)
                }
            }
        }
        if (e.repeat == RepeatChoice.AB) {
            val ab = e.ab
            val (title, hint) = when {
                ab.a == null -> "Tap the bar where it starts" to "Tap A and B on the bar"
                ab.b == null -> "From ${PlayerTime.clock(ab.a)}: now tap where it ends" to "Tap A and B on the bar"
                else -> "From ${PlayerTime.clock(ab.a)} to ${PlayerTime.clock(ab.b)}" to "Tap A and B on the bar"
            }
            OptRow(title, hint, false) {}
        }
    }
    MenuGroup {
        MenuRow(
            Icons.AutoMirrored.Rounded.VolumeUp, "Keep playing sound", "When you leave Video or turn the screen off",
            onClick = { scope.launch { SettingsStore.update(context) { it.copy(backgroundSound = !it.backgroundSound) } } },
            trailing = { PlayerSwitch(e.settings.backgroundSound, null) },
            role = Role.Switch,
        )
        if (!live) {
            MenuRow(Icons.Rounded.Theaters, "Frame by frame", "Pauses; tap to step", onClick = null) {
                SheetCircle(Icons.Rounded.ChevronLeft, "One frame back", size = 44.dp) { e.stepFrame(false) }
                SheetCircle(Icons.Rounded.ChevronRight, "One frame forward", size = 44.dp) { e.stepFrame(true) }
            }
        }
        MenuRow(Icons.Rounded.CameraAlt, "Save this frame", "As a photo in Pictures/Video frames", onClick = { activity.saveFrame(); onSheet(PlayerSheet.NONE) })
        if (downloads != null) {
            val from = item.folderLabel.ifBlank { item.subtitle.substringBefore(" · ") }
            val sub = if (item.sizeBytes > 0) listOf(formatBytes(item.sizeBytes), from.takeIf { it.isNotBlank() }?.let { "from $it" }).filterNotNull().joinToString(" ") else "Keep a copy on the phone"
            MenuRow(Icons.Rounded.Download, "Download for offline", sub, onClick = {
                runCatching { downloads.enqueue(context, listOf(item)) }
                activity.note = "Downloading. It'll be in Downloaded."
                onSheet(PlayerSheet.NONE)
            })
        }
        MenuRow(Icons.Rounded.Info, "Details", e.techLine().ifBlank { item.title }, onClick = { activity.openDetails(item) })
    }
}

// ---- Sheet parts ----

@Composable
private fun PanelLabel(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PlayerColours.muted, letterSpacing = 0.2.sp, modifier = Modifier.padding(horizontal = 6.dp))
}

/** `.opt`: a 52 dp option row; the chosen one in the accent container. */
@Composable
private fun OptRow(label: String, note: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val fg = if (on) cs.onPrimaryContainer else PlayerColours.text
    Row(
        Modifier.fillMaxWidth().heightIn(min = PILL_HEIGHT).clip(RoundedCornerShape(26.dp))
            .background(if (on) cs.primaryContainer else PlayerColours.card)
            .clickable(onClick = onClick)
            .semantics { role = Role.RadioButton; selected = on }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (note.isNotEmpty()) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Text(note, fontSize = 13.sp, color = if (on) fg.copy(alpha = 0.8f) else PlayerColours.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun SwitchOpt(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = PILL_HEIGHT).clip(RoundedCornerShape(26.dp)).background(PlayerColours.card)
            .clickable { onChange(!checked) }
            .semantics { role = Role.Switch }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = PlayerColours.text, modifier = Modifier.weight(1f))
        PlayerSwitch(checked, onChange)
    }
}

@Composable
private fun PlayerSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedTrackColor = cs.primary, checkedThumbColor = cs.onPrimary,
            uncheckedTrackColor = PlayerColours.chip, uncheckedThumbColor = PlayerColours.outline, uncheckedBorderColor = PlayerColours.outline,
        ),
    )
}

@Composable
private fun SheetPill(text: String, icon: ImageVector, modifier: Modifier = Modifier, tonal: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = CircleShape,
        color = if (tonal) cs.primaryContainer else PlayerColours.chip,
        contentColor = if (tonal) cs.onPrimaryContainer else PlayerColours.text,
        modifier = modifier.height(PILL_HEIGHT),
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun SheetCircle(icon: ImageVector, description: String, size: Dp = PILL_HEIGHT, enabled: Boolean = true, onClick: () -> Unit) {
    GlassCircle(icon, description, onClick, size = size, enabled = enabled, container = PlayerColours.chip)
}

@Composable
private fun SheetChip(text: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = CircleShape,
        color = if (on) cs.primaryContainer else PlayerColours.chip,
        contentColor = if (on) cs.onPrimaryContainer else PlayerColours.text,
        modifier = Modifier.height(40.dp).semantics { selected = on },
    ) {
        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
    }
}

/** `.grp`: rows 2 dp apart, the ends rounded 24 dp (the group's clip), the joins 6 dp. */
@Composable
private fun MenuGroup(content: @Composable MenuGroupBuilder.() -> Unit) {
    val b = remember { MenuGroupBuilder() }
    Column(Modifier.clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) { b.content() }
}

/** Builder marker: rows in a group take their shape from their place. */
class MenuGroupBuilder

@Composable
private fun MenuGroupBuilder.MenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)?,
    role: Role = Role.Button,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(6.dp)).background(PlayerColours.card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick).semantics { this.role = role } else Modifier)
            .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val cs = MaterialTheme.colorScheme
        Box(Modifier.size(44.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PlayerColours.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, fontSize = 13.sp, color = PlayerColours.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke(this)
    }
}

