package com.iwankurnia.video.feature.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iwankurnia.video.core.ui.PILL_HEIGHT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The player's own dark glass palette (video.css `.pl`); the accent comes from the theme. */
object PlayerColours {
    val text = Color(0xFFF2F3F4)
    val muted = Color(0xFFC3C9CD)
    val glass = Color(0xD11E2123)
    val chip = Color(0xEB2E3235)
    val sheet = Color(0xF7181B1D)
    val card = Color(0x0FFFFFFF)
    val track = Color(0x47FFFFFF)
    val buffered = Color(0x59FFFFFF)
    val outline = Color(0xFF8A9297)
    val live = Color(0xFFD93025)
    val scrim = Color(0x59000000)
}

val TabularNums = TextStyle(fontFeatureSettings = "tnum")

/** A round glass button ([PILL_HEIGHT], or 64 dp for the centre row). */
@Composable
fun GlassCircle(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = PILL_HEIGHT,
    on: Boolean = false,
    enabled: Boolean = true,
    container: Color = PlayerColours.glass,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (on) cs.primaryContainer else container,
        contentColor = (if (on) cs.onPrimaryContainer else PlayerColours.text).copy(alpha = if (enabled) 1f else 0.4f),
        modifier = modifier.size(size).semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(if (size > 60.dp) 28.dp else 22.dp)) }
    }
}

/** The glass pill holding a group (`.ppill`): 52 dp, 40 dp items inside. */
@Composable
fun GlassPill(modifier: Modifier = Modifier, color: Color = PlayerColours.glass, content: @Composable RowScope.() -> Unit) {
    Surface(shape = CircleShape, color = color, contentColor = PlayerColours.text, modifier = modifier.height(PILL_HEIGHT)) {
        Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

/** One item in a [GlassPill]: 40 dp, icon + words, accent container when on. */
@Composable
fun PillItem(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, on: Boolean = false, description: String? = null, horizontalPadding: Dp = 12.dp) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (on) cs.primaryContainer else Color.Transparent,
        contentColor = if (on) cs.onPrimaryContainer else PlayerColours.text,
        modifier = modifier.height(40.dp).then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
    ) {
        Row(Modifier.padding(horizontal = horizontalPadding), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
            if (icon != null) Icon(icon, null, Modifier.size(18.dp))
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/**
 * The seek bar (`.bar`): track, buffered part, played part, chapter marks, A and B marks and the
 * knob. Tap to jump (or to set A and B), drag to scrub; [onScrub] reports the place while dragging.
 */
@Composable
fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    modifier: Modifier = Modifier,
    chapters: List<Long> = emptyList(),
    a: Long? = null,
    b: Long? = null,
    thick: Boolean = false,
    onTap: (Long) -> Unit = {},
    onScrub: (Long?) -> Unit = {},
    onSeek: (Long) -> Unit = {},
) {
    val accent = MaterialTheme.colorScheme.primary
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val dur by rememberUpdatedState(durationMs)
    val tap by rememberUpdatedState(onTap)
    val scrub by rememberUpdatedState(onScrub)
    val seek by rememberUpdatedState(onSeek)
    val shown = dragFraction ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val buffered = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Canvas(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            .semantics { contentDescription = "Position ${PlayerTime.clock(positionMs)} of ${PlayerTime.clock(durationMs)}" }
            .pointerInput(Unit) {
                detectTapGestures { o -> if (dur > 0) tap((o.x / size.width).coerceIn(0f, 1f).times(dur).toLong()) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragFraction = (o.x / size.width).coerceIn(0f, 1f); scrub((dragFraction!! * dur).toLong()) },
                    onDragEnd = { dragFraction?.let { seek((it * dur).toLong()) }; dragFraction = null; scrub(null) },
                    onDragCancel = { dragFraction = null; scrub(null) },
                    onHorizontalDrag = { change, dx ->
                        change.consume()
                        dragFraction = ((dragFraction ?: 0f) + dx / size.width).coerceIn(0f, 1f)
                        scrub((dragFraction!! * dur).toLong())
                    },
                )
            },
    ) {
        val h = (if (thick) 8.dp else 6.dp).toPx()
        val y = (size.height - h) / 2
        val r = CornerRadius(h / 2, h / 2)
        drawRoundRect(PlayerColours.track, Offset(0f, y), Size(size.width, h), r)
        if (buffered > 0f) drawRoundRect(PlayerColours.buffered, Offset(0f, y), Size(size.width * buffered, h), r)
        drawRoundRect(accent, Offset(0f, y), Size(size.width * shown, h), r)
        if (durationMs > 0) {
            for (c in chapters) {
                val x = size.width * (c.toFloat() / durationMs)
                drawRect(Color.Black, Offset(x - 1.5.dp.toPx(), y - 1.dp.toPx()), Size(3.dp.toPx(), h + 2.dp.toPx()))
            }
            for (m in listOfNotNull(a, b)) {
                val x = size.width * (m.toFloat() / durationMs)
                drawRoundRect(accent, Offset(x - 2.dp.toPx(), size.height / 2 - 9.dp.toPx()), Size(4.dp.toPx(), 18.dp.toPx()), CornerRadius(2.dp.toPx()))
            }
        }
        val knob = (if (thick) 12.dp else 9.dp).toPx()
        drawCircle(accent, knob, Offset(size.width * shown, size.height / 2))
    }
}

/**
 * Seek previews (PlayerSeek board): frames from MediaMetadataRetriever for phone videos and
 * downloads (content:// and file://); other sources show the time only.
 */
class FramePreviewer(private val context: Context) {
    private val lock = Mutex()
    private var retriever: MediaMetadataRetriever? = null
    private var forUri: String? = null

    fun supports(uri: String?): Boolean = uri != null && (uri.startsWith("content://") || uri.startsWith("file://"))

    /** Set by [release]; a frame asked for after it gets nothing (and opens nothing). */
    @Volatile private var released = false

    suspend fun frame(uri: String, atMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        if (!supports(uri)) return@withContext null
        lock.withLock {
            if (released) return@withLock null
            runCatching {
                if (forUri != uri) {
                    retriever?.release()
                    retriever = MediaMetadataRetriever().apply { setDataSource(context, Uri.parse(uri)) }
                    forUri = uri
                }
                retriever?.getScaledFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 384, 216)
            }.getOrNull()
        }
    }

    /**
     * Lets go of the retriever under the same lock as [frame], off the main thread, so it never
     * runs while a frame is being grabbed.
     */
    fun release() {
        released = true
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) {
            lock.withLock {
                runCatching { retriever?.release() }
                retriever = null
                forUri = null
            }
        }
    }
}
