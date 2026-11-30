package com.iwankurnia.video.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.data.VideoSort
import com.iwankurnia.video.core.model.LocalVideo
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.ResumePoint
import com.iwankurnia.video.core.model.SourceKind
import com.iwankurnia.video.core.ui.DockPadding
import com.iwankurnia.video.core.ui.PILL_HEIGHT
import com.iwankurnia.video.core.ui.RoundIconButton
import com.iwankurnia.video.core.ui.ScreenTitle
import com.iwankurnia.video.core.ui.VideoThumb
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.formatDuration
import com.iwankurnia.video.core.ui.formatWhen
import com.iwankurnia.video.core.ui.groupShape
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicBoolean

// --- Data helpers --------------------------------------------------------------------------------

private val itemJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

fun PlayItem.toJson(): String = itemJson.encodeToString(PlayItem.serializer(), this)

fun decodePlayItem(json: String): PlayItem? = runCatching { itemJson.decodeFromString(PlayItem.serializer(), json) }.getOrNull()

fun StorageKind.toSource(): SourceKind = when (this) {
    StorageKind.PHONE -> SourceKind.PHONE
    StorageKind.SD -> SourceKind.SD
    StorageKind.USB -> SourceKind.USB
}

/** A phone video as the player sees it. */
fun LocalVideo.toPlayItem(storage: StorageKind): PlayItem = PlayItem(
    key = key,
    uri = uri,
    title = LibraryRules.titleOf(name),
    subtitle = LibraryRules.folderName(this),
    source = storage.toSource(),
    durationMs = durationMs,
    mime = mime,
    folderLabel = LibraryRules.pathLabel(storage.label, relativePath),
    sizeBytes = sizeBytes,
)

fun LibrarySnapshot.playItems(videos: List<LocalVideo>): List<PlayItem> = videos.map { it.toPlayItem(storageOf(it)) }

/** Phone-ish sources: the ones MediaStore can share, rename and trash. */
fun SourceKind.onDevice(): Boolean = this == SourceKind.PHONE || this == SourceKind.SD || this == SourceKind.USB

/** Short badge for a Continue watching tile that is not on the phone. */
fun sourceBadge(item: PlayItem): String? = when (item.source) {
    SourceKind.PHONE -> null
    SourceKind.SD -> "SD card"
    SourceKind.USB -> "USB stick"
    SourceKind.NAS -> item.folderLabel.substringBefore(" › ").ifBlank { "NAS" }
    SourceKind.DLNA -> "DLNA"
    SourceKind.STREAM -> "Live"
    SourceKind.DOWNLOAD -> "Downloaded"
}

/** "Camera · SD card · 26 Nov · 5.8 GB" (storage only when not the phone). */
fun metaFor(v: LocalVideo, storage: StorageKind, now: Long, withFolder: Boolean = true): String = listOfNotNull(
    LibraryRules.folderName(v).takeIf { withFolder },
    storage.label.takeIf { storage != StorageKind.PHONE },
    formatWhen(v.dateAddedMs, now).ifBlank { null },
    formatBytes(v.sizeBytes),
).joinToString(" · ")

// --- State helpers -------------------------------------------------------------------------------

@Composable
fun librarySnapshot(): LibrarySnapshot? = VideoIndex.state.collectAsState().value

@Composable
fun appSettings(): AppSettings? {
    val context = LocalContext.current
    val flow = remember { SettingsStore.flow(context.applicationContext) }
    return flow.collectAsState(initial = null).value
}

/** Resume points for [keys], refreshed whenever the player saves. */
@Composable
fun positionsFor(keys: List<String>): Map<String, ResumePoint> {
    val flow = remember(keys) { Positions.live { Positions.forKeys(keys) } }
    return flow.collectAsState(initial = emptyMap()).value
}

fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

// --- Layout helpers ------------------------------------------------------------------------------

@Composable
fun pagePadding(top: Dp = 8.dp, bottom: Dp = DockPadding + 20.dp): PaddingValues {
    val st = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(start = 12.dp, end = 12.dp, top = st + top, bottom = nav + bottom)
}

/** Tab page header: the big title with Search and Settings round buttons level with it. */
@Composable
fun TabHeader(title: String, subtitle: String, onSearch: () -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier, bottomGap: Dp = 32.dp) {
    Row(
        modifier.fillMaxWidth().padding(bottom = bottomGap),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenTitle(title, subtitle, Modifier.weight(1f), gapBelow = 32.dp, guessTop = 8.dp)
        RoundIconButton(Icons.Rounded.Search, "Search", onSearch)
        RoundIconButton(Icons.Rounded.Settings, "Settings", onSettings)
    }
}

/** Sub-page header: the top row (Back and actions) above the tall title; they move together. */
@Composable
fun SubPageHeader(title: String, subtitle: String?, modifier: Modifier = Modifier, topRow: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            topRow()
            ScreenTitle(title, subtitle)
        }
    }
}

/** One row of a grouped list inside a lazy list: its own corners, 2 dp under it unless last. */
fun Modifier.groupItem(index: Int, count: Int, color: Color): Modifier =
    this.padding(bottom = if (index < count - 1) 2.dp else 0.dp).clip(groupShape(index, count)).background(color)

/** Section heading inside a page ("Continue watching", "All videos"). */
@Composable
fun H2(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier.padding(horizontal = 8.dp),
        fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** Small grey caption above a settings group ("Playing", "File"). */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier.padding(horizontal = 6.dp),
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// --- Thumbnails ----------------------------------------------------------------------------------

/** The dark badge bottom right of a frame ("42:05"). */
@Composable
fun BoxScope.DurationBadge(text: String) {
    if (text.isBlank()) return
    Box(
        Modifier.align(Alignment.BottomEnd).padding(8.dp).heightIn(min = 22.dp).clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.66f)).padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = com.iwankurnia.video.core.ui.badgeTextSize(12f), lineHeight = com.iwankurnia.video.core.ui.badgeTextSize(14f), fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

/** The dark badge top left of a frame ("Home NAS"). */
@Composable
fun BoxScope.CornerBadge(text: String) {
    Box(
        Modifier.align(Alignment.TopStart).padding(8.dp).heightIn(min = 22.dp).clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.66f)).padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = com.iwankurnia.video.core.ui.badgeTextSize(11f), lineHeight = com.iwankurnia.video.core.ui.badgeTextSize(13f), fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** The watched bar along the bottom of a frame. */
@Composable
fun BoxScope.ThumbProgress(fraction: Float) {
    if (fraction <= 0f) return
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 4.dp)
            .height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f)),
    ) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(cs.primary))
    }
}

/** A 16:9 frame with its duration and watched bar. */
@Composable
fun VideoFrame(item: PlayItem, modifier: Modifier = Modifier, corner: Dp = 16.dp, duration: String = "", progress: Float = 0f, badge: String? = null) {
    VideoThumb(item, modifier.aspectRatio(16f / 9f), shape = RoundedCornerShape(corner)) {
        if (badge != null) CornerBadge(badge)
        DurationBadge(duration)
        ThumbProgress(progress)
    }
}

/**
 * A list row (vrow): frame, two-line name, one meta line with "New" in the accent, and an
 * optional ⋮ for the Video menu.
 */
@Composable
fun VideoRow(
    item: PlayItem,
    meta: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fresh: Boolean = false,
    progress: Float = 0f,
    duration: String = if (item.durationMs > 0) formatDuration(item.durationMs) else "",
    thumbWidth: Dp = 150.dp,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
    val frameWidth = com.iwankurnia.video.core.ui.thumbWidthFor(maxWidth, thumbWidth)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        VideoFrame(item, Modifier.width(frameWidth), corner = if (frameWidth < 140.dp) 14.dp else 16.dp, duration = duration, progress = progress)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row {
                if (fresh) Text("New · ", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.primary, maxLines = 1)
                Text(meta, fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onMore != null) {
            IconButton(
                onClick = onMore, modifier = Modifier.size(44.dp),
                colors = IconButtonDefaults.iconButtonColors(contentColor = cs.onSurfaceVariant),
            ) { Icon(Icons.Rounded.MoreVert, "More for ${item.title}") }
        }
    }
    }
}

/** A grid tile: frame and one line of name. */
@Composable
fun VideoTile(
    item: PlayItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    onLongClick: (() -> Unit)? = null,
) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        VideoFrame(item, Modifier.fillMaxWidth(), corner = 18.dp, duration = if (item.durationMs > 0) formatDuration(item.durationMs) else "", progress = progress)
        Text(
            item.title, modifier = Modifier.padding(horizontal = 4.dp),
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

// --- Sort ------------------------------------------------------------------------------------

/**
 * The one round sort button and its menu: the sort keys, then the direction. Tonal
 * (primaryContainer) whenever the order is not the usual one.
 */
@Composable
fun SortButton(
    sort: VideoSort,
    descending: Boolean,
    isDefault: Boolean,
    onSort: (VideoSort) -> Unit,
    onDirection: (Boolean) -> Unit,
    keys: List<VideoSort> = VideoSort.entries,
) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        RoundIconButton(
            Icons.AutoMirrored.Rounded.Sort,
            "Sort: ${LibraryRules.sortName(sort)}, ${LibraryRules.directionName(sort, descending)}",
            { open = true },
            container = if (isDefault) cs.surfaceContainerHigh else cs.primaryContainer,
            content = if (isDefault) cs.onSurface else cs.onPrimaryContainer,
        )
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false },
            shape = RoundedCornerShape(28.dp), containerColor = cs.surfaceContainerHigh,
            modifier = Modifier.width(236.dp),
        ) {
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Caption("Sort by", Modifier.padding(start = 6.dp, top = 4.dp, bottom = 4.dp))
                keys.forEach { k ->
                    MenuOption(LibraryRules.sortName(k), selected = k == sort) { onSort(k); open = false }
                }
                MenuOption(LibraryRules.directionName(sort, descending), selected = false, icon = Icons.Rounded.SwapVert) { onDirection(!descending) }
            }
        }
    }
}

@Composable
fun MenuOption(text: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = CircleShape,
        color = if (selected) cs.primaryContainer else Color.Transparent,
        contentColor = if (selected) cs.onPrimaryContainer else cs.onSurface,
        modifier = Modifier.fillMaxWidth().height(PILL_HEIGHT),
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(20.dp))
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1)
            if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp))
        }
    }
}

// --- Bottom action pill (Play all / Shuffle / Select; Share / Watched / Trash) ----------------

/** The centred glass pill of segments at the bottom of Folder and Select. */
@Composable
fun ActionPill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 28.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 8.dp,
        ) {
            Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}

@Composable
fun Segment(text: String, onClick: () -> Unit, icon: ImageVector? = null, selected: Boolean = false, danger: Boolean = false, enabled: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    val fg = when {
        selected -> cs.onPrimaryContainer
        danger -> cs.error
        else -> cs.onSurfaceVariant
    }
    Surface(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        color = if (selected) cs.primaryContainer else Color.Transparent,
        contentColor = if (enabled) fg else fg.copy(alpha = 0.4f),
        modifier = Modifier.height(PILL_HEIGHT),
    ) {
        val fit = com.iwankurnia.video.core.ui.LocalPillFit.current
        Row(Modifier.padding(horizontal = fit.padding), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null && fit.icons) Icon(icon, null, Modifier.size(20.dp))
            Text(text, fontSize = fit.size(), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

// --- Sheets --------------------------------------------------------------------------------------

/**
 * A real bottom sheet for a navigation `dialog<Route>` destination, like Files' and Music's: a
 * floating card 8 dp from the edges with 34 dp corners and a handle. The dialog window's own dim
 * is turned off so only the sheet's scrim darkens the page underneath.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrarySheet(onDismiss: () -> Unit, label: String, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setDimAmount(0f)
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // close() and the sheet's own dismiss can both fire for one closing; onDismiss pops the back
    // stack, so it must run once or it would pop the page underneath too.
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
                .navigationBarsPadding()
                .padding(8.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(34.dp))
                .background(cs.surfaceContainerLow)
                .verticalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 18.dp)
                .semantics { paneTitle = label },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(cs.outline.copy(alpha = 0.6f)))
            content(close)
        }
    }
}

/** A sheet row: a 44 dp tonal circle with the icon, a title and an optional line under it. */
@Composable
fun SheetRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    danger: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().combinedClickable(onClick = onClick, role = Role.Button).heightIn(min = 64.dp)
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (danger) cs.errorContainer else cs.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = if (danger) cs.onErrorContainer else cs.onPrimaryContainer, modifier = Modifier.size(22.dp)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (danger) cs.error else cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Rows of a sheet group, with the family's grouped corners. */
@Composable
fun SheetGroup(rows: List<@Composable () -> Unit>) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { i, row -> Box(Modifier.fillMaxWidth().groupItem(i, rows.size, cs.surfaceContainerHigh)) { row() } }
    }
}

/** A chip that only shows a value (Details' Picture line). */
@Composable
fun InfoChip(text: String) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.height(40.dp).clip(CircleShape).background(cs.surfaceContainerHigh).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant, maxLines = 1) }
}
