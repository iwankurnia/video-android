package com.iwankurnia.video.feature.player

import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.TypedValue
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Replay30
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.iwankurnia.video.core.player.Hooks
import com.iwankurnia.video.core.ui.PILL_HEIGHT
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

enum class PlayerSheet { NONE, TRACKS, MENU }

private sealed interface Overlay {
    /** Seeking: [target] where it lands, [from] where it started; [fromBar] keeps the controls. */
    data class Seek(val target: Long, val from: Long, val fromBar: Boolean) : Overlay
    data class Level(val brightness: Boolean, val value: Float) : Overlay
}

/** The player screen (Player, LivePlayer, PlayerSeek, PlayerBrightness, PlayerLocked, PlayerPortrait boards). */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(activity: PlayerActivity) {
    val e = PlayerEngine
    val s = e.settings
    val item = e.item
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current

    var chrome by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }
    var locked by remember { mutableStateOf(false) }
    var showUnlock by remember { mutableStateOf(true) }
    var fit by remember { mutableStateOf(FitMode.FIT) }
    var turned by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(PlayerSheet.NONE) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var flash by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var castOpen by remember { mutableStateOf(false) }
    var previewFrame by remember { mutableStateOf<Bitmap?>(null) }
    val previewer = remember { FramePreviewer(activity.applicationContext) }
    val inPip = e.inPip
    val portrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
    val n = s.doubleTapSeconds.coerceIn(5, 60)
    val live = e.live

    fun touch() { poke++ }

    DisposableEffect(Unit) { onDispose { previewer.release() } }

    BackHandler {
        when {
            castOpen -> castOpen = false
            sheet != PlayerSheet.NONE -> sheet = PlayerSheet.NONE
            locked -> showUnlock = true
            else -> activity.closePlayer()
        }
    }

    // Window: screen on while playing or casting, system bars always hidden (a swipe from the edge
    // shows them for a moment), turn with the video, PiP params.
    val castFlow = remember { Hooks.cast?.casting }
    val casting = castFlow?.collectAsState()?.value == true
    LaunchedEffect(e.playing, casting) { activity.keepScreenOn(e.playing || casting) }
    LaunchedEffect(chrome, sheet, inPip, locked, castOpen) { activity.hideSystemBars() }
    val video = e.videoSize
    LaunchedEffect(s.autoRotate, video.width, video.height, turned) {
        activity.applyOrientation(Orientation.choose(s.autoRotate, video.width, video.height, video.pixelWidthHeightRatio, turned, portrait))
    }
    LaunchedEffect(e.playing, video.width, video.height, s.autoPip, castOpen, locked, live) {
        activity.updatePip(s.autoPip && e.playing && !castOpen)
    }
    // The controls fade after a few seconds of playing.
    LaunchedEffect(chrome, e.playing, poke, sheet, overlay == null) {
        if (chrome && e.playing && sheet == PlayerSheet.NONE && overlay == null) {
            delay(3_500)
            chrome = false
        }
    }
    LaunchedEffect(locked, showUnlock, poke) {
        if (locked && showUnlock) { delay(3_000); showUnlock = false }
    }
    LaunchedEffect(flash) { if (flash != null) { delay(650); flash = null } }
    LaunchedEffect(activity.note) { if (activity.note != null) { delay(2_600); activity.note = null } }
    // Seek preview frames, newest request wins.
    LaunchedEffect(item?.uri) {
        snapshotFlow { (overlay as? Overlay.Seek)?.target?.let { (it / 2_000) * 2_000 } }.collectLatest { at ->
            if (at == null) { previewFrame = null; return@collectLatest }
            val uri = PlayerEngine.item?.uri ?: return@collectLatest
            delay(60)
            previewer.frame(uri, at)?.let { previewFrame = it }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // ---- The picture ----
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val box = Box2(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val size = FitMath.size(if (inPip) FitMode.FIT else fit, box, video.width, video.height, video.pixelWidthHeightRatio)
            val player = e.player
            var surface by remember { mutableStateOf<SurfaceView?>(null) }
            LaunchedEffect(player, surface) { activity.bindSurface(surface) }
            AndroidView(
                factory = { ctx -> SurfaceView(ctx).also { surface = it } },
                onRelease = { activity.bindSurface(null) },
                modifier = with(density) { Modifier.requiredSize(size.width.toDp(), size.height.toDp()) },
            )
        }

        // ---- Subtitles (drawn by us, so the sync offset works) ----
        val lifted = s.subtitleLift && chrome && !inPip && !locked && sheet == PlayerSheet.NONE
        val subBottom by animateDpAsState(
            when {
                inPip -> 4.dp
                lifted -> if (portrait) 150.dp else 120.dp
                else -> 28.dp
            },
            label = "subtitle lift",
        )
        AndroidView(
            factory = { ctx -> SubtitleView(ctx).apply { setApplyEmbeddedFontSizes(false); setBottomPaddingFraction(0f) } },
            update = { v ->
                val fg = s.subtitleColour.toInt()
                v.setStyle(
                    CaptionStyleCompat(
                        fg,
                        if (s.subtitleBox) 0xB8000000.toInt() else 0,
                        0,
                        if (s.subtitleBox) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                        0xFF000000.toInt(),
                        null,
                    ),
                )
                val base = when (s.subtitleSize) { 0 -> 15f; 2 -> 22f; 3 -> 27f; else -> 18f }
                v.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, if (inPip) base * 0.55f else base)
                v.setCues(if (overlay is Overlay.Seek && !(overlay as Overlay.Seek).fromBar) emptyList() else e.cues)
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(start = if (inPip) 4.dp else 48.dp, end = if (inPip) 4.dp else 48.dp, bottom = subBottom),
        )

        if (!inPip) {
            // ---- Touches: taps, double taps, swipes, pinch ----
            val gesturesOn = s.gestures && !locked
            val seekable = !live && e.durationMs > 0
            val fitNow by rememberUpdatedState(fit)
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(locked, gesturesOn, live, n) {
                        if (locked) {
                            detectTapGestures(onTap = { showUnlock = !showUnlock; touch() })
                        } else if (gesturesOn && !live) {
                            detectTapGestures(
                                onTap = { chrome = !chrome; touch() },
                                onDoubleTap = { o ->
                                    val side = GestureMath.doubleTapSide(o.x, size.width.toFloat())
                                    if (side == 0) { chrome = !chrome } else {
                                        e.seekBy(side * n * 1000L)
                                        flash = side to n
                                    }
                                    touch()
                                },
                            )
                        } else {
                            detectTapGestures(onTap = { chrome = !chrome; touch() })
                        }
                    }
                    .pointerInput(gesturesOn, seekable) {
                        if (!gesturesOn) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var mode = 0 // 0 undecided, 1 seek, 2 brightness, 3 volume, 4 pinch, -1 ignore
                            var acc = androidx.compose.ui.geometry.Offset.Zero
                            var dx = 0f
                            var dy = 0f
                            var zoom = 1f
                            var startLevel = 0f
                            val startPos = e.positionMs
                            val dur = e.durationMs
                            var target = startPos
                            val slop = viewConfiguration.touchSlop
                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2 && (mode == 0 || mode == 4)) {
                                    mode = 4
                                    zoom *= ev.calculateZoom()
                                    ev.changes.forEach { it.consume() }
                                    continue
                                }
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: pressed.first()
                                val d = c.positionChange()
                                if (mode == 0) {
                                    acc += d
                                    if (acc.getDistance() > slop) {
                                        mode = when {
                                            abs(acc.x) > abs(acc.y) -> if (seekable) 1 else -1
                                            down.position.x < size.width / 2f -> 2
                                            else -> 3
                                        }
                                        dx = acc.x
                                        dy = acc.y
                                        startLevel = when (mode) { 2 -> activity.brightness(); 3 -> activity.volume(); else -> 0f }
                                    }
                                } else {
                                    dx += d.x
                                    dy += d.y
                                }
                                when (mode) {
                                    1 -> {
                                        c.consume()
                                        target = GestureMath.seekTarget(startPos, dx / size.width, dur)
                                        overlay = Overlay.Seek(target, startPos, fromBar = false)
                                    }
                                    2, 3 -> {
                                        c.consume()
                                        val v = GestureMath.level(startLevel, dy, size.height.toFloat())
                                        if (mode == 2) activity.setBrightness(v) else activity.setVolume(v)
                                        overlay = Overlay.Level(mode == 2, v)
                                    }
                                }
                            }
                            when (mode) {
                                1 -> e.seekTo(target)
                                4 -> fit = FitMath.afterPinch(fitNow, zoom)
                            }
                            if (mode != 0) overlay = null
                        }
                    },
            )

            // ---- Controls ----
            val o0 = overlay
            val showChrome = chrome && !locked && (o0 == null || (o0 is Overlay.Seek && o0.fromBar))
            AnimatedVisibility(showChrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.55f), 0.28f to Color.Transparent,
                                0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f),
                            ),
                        ),
                    )
                    if (portrait) {
                        PortraitChrome(activity, onMenu = { sheet = PlayerSheet.MENU; touch() }, onTouch = ::touch, onScrub = { overlay = it?.let { t -> Overlay.Seek(t, e.positionMs, true) } })
                    } else {
                        LandscapeChrome(
                            activity = activity,
                            n = n,
                            fit = fit,
                            onFit = { fit = fit.next(); touch() },
                            onLock = { locked = true; showUnlock = true; chrome = false },
                            onTurn = { turned = !turned; touch() },
                            onSheet = { sheet = it; touch() },
                            onCast = { e.pause(); castOpen = true },
                            onTouch = ::touch,
                            onScrub = { overlay = it?.let { t -> Overlay.Seek(t, e.positionMs, true) } },
                        )
                    }
                }
            }

            // ---- Overlays ----
            when (val o = overlay) {
                is Overlay.Seek -> SeekOverlay(o, previewFrame, previewer.supports(item?.uri), e.durationMs, e.bufferedMs)
                is Overlay.Level -> LevelOverlay(o, n, portrait)
                null -> {}
            }
            flash?.let { (side, secs) ->
                Box(Modifier.fillMaxSize().padding(horizontal = 64.dp), contentAlignment = if (side < 0) Alignment.CenterStart else Alignment.CenterEnd) {
                    Surface(shape = CircleShape, color = PlayerColours.glass, contentColor = PlayerColours.text, modifier = Modifier.size(88.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(if (side < 0) "−$secs s" else "+$secs s", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            if (e.waiting && !chrome && e.error == null) {
                CircularProgressIndicator(color = cs.primary, modifier = Modifier.align(Alignment.Center).size(48.dp))
            }
            e.error?.let { msg -> ErrorCard(msg, Modifier.align(Alignment.Center)) }

            // ---- Locked ----
            if (locked) {
                AnimatedVisibility(showUnlock, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Text(
                            "Touches and gestures are off",
                            fontSize = 13.sp, color = PlayerColours.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp).clip(RoundedCornerShape(16.dp)).background(PlayerColours.glass).padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                        Surface(
                            shape = CircleShape, color = PlayerColours.glass, contentColor = PlayerColours.text,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 34.dp)
                                .height(PILL_HEIGHT)
                                .clip(CircleShape)
                                .combinedClickable(onClick = { touch() }, onLongClick = { locked = false; chrome = true; touch() })
                                .semantics { role = Role.Button; contentDescription = "Screen locked. Press and hold to unlock." },
                        ) {
                            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.Lock, null, Modifier.size(20.dp))
                                Text("Hold to unlock", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // ---- Side sheets ----
            PlayerSheets(
                activity = activity,
                sheet = sheet,
                portrait = portrait,
                onSheet = { sheet = it },
            )

            activity.note?.let { msg ->
                Text(
                    msg, fontSize = 14.sp, color = PlayerColours.text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 24.dp, end = 24.dp, top = 24.dp)
                        .clip(CircleShape).background(PlayerColours.glass).padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }

            // ---- Cast ----
            val cast = Hooks.cast
            if (castOpen && cast != null && item != null) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    cast.screen(
                        item,
                        e.positionMs,
                        { castOpen = false },
                        { pos -> castOpen = false; e.seekTo(pos); e.play() },
                    )
                }
            }
        }
    }
}

// ---- Landscape (Player board) ----

@Composable
private fun LandscapeChrome(
    activity: PlayerActivity,
    n: Int,
    fit: FitMode,
    onFit: () -> Unit,
    onLock: () -> Unit,
    onTurn: () -> Unit,
    onSheet: (PlayerSheet) -> Unit,
    onCast: () -> Unit,
    onTouch: () -> Unit,
    onScrub: (Long?) -> Unit,
) {
    val e = PlayerEngine
    val item = e.item ?: return
    val live = item.isLive
    val (source, guide) = LiveLine.split(item.subtitle)
    val sourceLine = if (live) listOf(source, LiveLine.position(e.index, e.items.size)).filter { it.isNotEmpty() }.joinToString(" · ") else item.subtitle.ifBlank { item.folderLabel }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        // Top row: Back, title, Subtitles and audio, Cast, PiP, more.
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassCircle(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Close player", { activity.closePlayer() })
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(item.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PlayerColours.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (sourceLine.isNotBlank()) Text(sourceLine, fontSize = 12.sp, color = PlayerColours.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GlassCircle(Icons.Rounded.Subtitles, "Subtitles and audio", { onSheet(PlayerSheet.TRACKS) }, on = e.textOn)
            if (Hooks.cast != null) GlassCircle(Icons.Rounded.Cast, "Cast to a TV", onCast)
            GlassCircle(Icons.Rounded.PictureInPictureAlt, "Picture in picture", { activity.enterPip() })
            GlassCircle(Icons.Rounded.MoreVert, "More player options", { onSheet(PlayerSheet.MENU) })
        }

        // Centre row.
        Row(
            Modifier.align(Alignment.Center).offset(y = (-18).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            GlassCircle(Icons.Rounded.SkipPrevious, if (live) "Previous channel" else "Previous video", { e.previous(); onTouch() }, size = 64.dp, enabled = e.items.size > 1 || !live)
            if (!live) GlassCircle(backIcon(n), "Back $n seconds", { e.seekBy(-n * 1000L); onTouch() }, size = 64.dp)
            PlayButton(80.dp) { e.togglePlay(); onTouch() }
            if (!live) GlassCircle(forwardIcon(n), "Forward $n seconds", { e.seekBy(n * 1000L); onTouch() }, size = 64.dp)
            GlassCircle(Icons.Rounded.SkipNext, if (live) "Next channel" else "Next video", { e.next(); onTouch() }, size = 64.dp, enabled = e.hasNext)
        }

        // Bottom: position, then Lock · centred pill · Turn the screen.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!live) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(PlayerTime.clock(e.positionMs), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PlayerColours.text, style = TabularNums)
                    BarFor(Modifier.weight(1f), onScrub, onTouch)
                    Text(PlayerTime.left(e.positionMs, e.durationMs), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PlayerColours.muted, style = TabularNums)
                }
            } else {
                Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LiveBadge()
                    if (guide != null) Text(guide, fontSize = 13.sp, color = PlayerColours.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.fillMaxWidth().height(PILL_HEIGHT)) {
                GlassCircle(Icons.Rounded.Lock, "Lock the screen", onLock, Modifier.align(Alignment.CenterStart))
                GlassPill(Modifier.align(Alignment.Center)) {
                    if (!live) PillItem(Speeds.label(e.speed), { e.changeSpeed(Speeds.next(e.speed)); onTouch() }, icon = Icons.Rounded.Speed, description = "Speed ${Speeds.label(e.speed)}")
                    PillItem(fit.label, onFit, icon = Icons.Rounded.AspectRatio, description = "Picture: ${fit.label}")
                    if (live) PillItem("Channels", { activity.backToApp() }, description = "Channels")
                }
                GlassCircle(Icons.Rounded.ScreenRotation, "Turn the screen", onTurn, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
private fun BarFor(modifier: Modifier, onScrub: (Long?) -> Unit, onTouch: () -> Unit, thick: Boolean = false) {
    val e = PlayerEngine
    val abMode = e.repeat == RepeatChoice.AB
    SeekBar(
        positionMs = e.positionMs,
        durationMs = e.durationMs,
        bufferedMs = e.bufferedMs,
        modifier = modifier,
        a = if (abMode) e.ab.a else null,
        b = if (abMode) e.ab.b else null,
        thick = thick,
        onTap = { at -> if (abMode && !e.ab.complete) e.abTap(at) else e.seekTo(at); onTouch() },
        onScrub = { onScrub(it); onTouch() },
        onSeek = { e.seekTo(it); onTouch() },
    )
}

@Composable
private fun PlayButton(size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val e = PlayerEngine
    val showPause = e.wantsPlay && !e.ended
    Surface(
        onClick = onClick, shape = CircleShape, color = cs.primary, contentColor = cs.onPrimary,
        modifier = Modifier.size(size).semantics { contentDescription = if (showPause) "Pause" else "Play" },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (e.waiting && showPause) CircularProgressIndicator(color = cs.onPrimary, strokeWidth = 3.dp, modifier = Modifier.size(size * 0.45f))
            else Icon(if (showPause) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(size * 0.42f))
        }
    }
}

@Composable
private fun LiveBadge() {
    Row(
        Modifier.height(28.dp).clip(CircleShape).background(PlayerColours.live).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
        Text("LIVE", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, letterSpacing = 0.6.sp)
    }
}

// ---- Upright (PlayerPortrait board) ----

@Composable
private fun PortraitChrome(activity: PlayerActivity, onMenu: () -> Unit, onTouch: () -> Unit, onScrub: (Long?) -> Unit) {
    val e = PlayerEngine
    val item = e.item ?: return
    val live = item.isLive
    val n = e.settings.doubleTapSeconds.coerceIn(5, 60)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        BoxWithConstraints(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp).heightIn(min = PILL_HEIGHT)) {
            GlassCircle(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Close player", { activity.closePlayer() }, Modifier.align(Alignment.CenterStart))
            // The title pill sits in the TRUE centre, Back and ⋮ on the edges: it may only use the
            // width between them (the same on both sides), so a long name never runs under them.
            // It grows with the phone's font size instead of squeezing two lines into a fixed height.
            val room = (maxWidth - (PILL_HEIGHT + 8.dp) * 2).coerceAtLeast(0.dp)
            Column(
                Modifier.align(Alignment.Center).widthIn(max = room).heightIn(min = PILL_HEIGHT).clip(CircleShape).background(PlayerColours.glass)
                    .padding(horizontal = 20.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // A long name keeps both ends, so the extension still shows.
                Text(
                    item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PlayerColours.text,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                val sub = item.subtitle.ifBlank { item.folderLabel }
                if (sub.isNotBlank()) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = PlayerColours.text.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            GlassCircle(Icons.Rounded.MoreVert, "More player options", onMenu, Modifier.align(Alignment.CenterEnd))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!live) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(PlayerTime.clock(e.positionMs), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PlayerColours.text, style = TabularNums)
                    BarFor(Modifier.weight(1f), onScrub, onTouch)
                    Text(PlayerTime.clock(e.durationMs), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PlayerColours.muted, style = TabularNums)
                }
            } else {
                Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) { LiveBadge() }
            }
            Box(Modifier.fillMaxWidth().height(64.dp)) {
                GlassCircle(
                    if (e.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    if (e.muted) "Sound on" else "Mute",
                    { e.toggleMute(); onTouch() },
                    Modifier.align(Alignment.CenterStart),
                )
                Surface(shape = CircleShape, color = PlayerColours.glass, contentColor = PlayerColours.text, modifier = Modifier.align(Alignment.Center).height(64.dp)) {
                    Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (live) GlassCircle(Icons.Rounded.SkipPrevious, "Previous channel", { e.previous(); onTouch() }, container = Color.Transparent)
                        else GlassCircle(backIcon(n), "Back $n seconds", { e.seekBy(-n * 1000L); onTouch() }, container = Color.Transparent)
                        PlayButton(PILL_HEIGHT) { e.togglePlay(); onTouch() }
                        if (live) GlassCircle(Icons.Rounded.SkipNext, "Next channel", { e.next(); onTouch() }, container = Color.Transparent)
                        else GlassCircle(forwardIcon(n), "Forward $n seconds", { e.seekBy(n * 1000L); onTouch() }, container = Color.Transparent)
                    }
                }
                GlassCircle(Icons.Rounded.PictureInPictureAlt, "Picture in picture", { activity.enterPip() }, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

// ---- Overlays ----

@Composable
private fun SeekOverlay(o: Overlay.Seek, frame: Bitmap?, framesPossible: Boolean, durationMs: Long, bufferedMs: Long) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = if (o.fromBar) 80.dp else 70.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (framesPossible) {
                Box(
                    Modifier.size(192.dp, 108.dp).border(3.dp, cs.primary, RoundedCornerShape(16.dp)).padding(3.dp).clip(RoundedCornerShape(13.dp)).background(PlayerColours.chip),
                ) {
                    frame?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
            }
            Text(
                buildAnnotatedString {
                    append(PlayerTime.clock(o.target))
                    append(" ")
                    withStyle(SpanStyle(color = cs.primary)) { append(PlayerTime.delta(o.target - o.from)) }
                },
                fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = PlayerColours.text, style = TabularNums,
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).background(PlayerColours.glass).padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }
        if (!o.fromBar) {
            SeekBar(o.target, durationMs, bufferedMs, thick = true, modifier = Modifier.align(Alignment.BottomCenter).padding(start = 24.dp, end = 24.dp, bottom = 20.dp))
        }
    }
}

@Composable
private fun LevelOverlay(o: Overlay.Level, n: Int, portrait: Boolean) {
    val left = o.brightness
    // The hint is one short line beside the level, never wrapping onto the black band around the
    // picture; upright there is only room for the other side's gesture.
    val other = if (left) "Right side: volume." else "Left side: brightness."
    val hint = if (portrait) other else "$other Double-tap a side: $n s."
    Row(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = if (portrait) 20.dp else 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (left) {
            LevelBar(o)
            LevelText(o.value)
            LevelHint(hint, Modifier.weight(1f), TextAlign.End)
        } else {
            LevelHint(hint, Modifier.weight(1f), TextAlign.Start)
            LevelText(o.value)
            LevelBar(o)
        }
    }
}

@Composable
private fun LevelBar(o: Overlay.Level) {
    val cs = MaterialTheme.colorScheme
    val left = o.brightness
    Box(
        Modifier.size(64.dp, 240.dp).clip(RoundedCornerShape(32.dp)).background(PlayerColours.glass)
            .semantics { contentDescription = (if (left) "Brightness " else "Volume ") + "${(o.value * 100).toInt()} percent" },
    ) {
        Box(
            Modifier.align(Alignment.BottomCenter).padding(6.dp).fillMaxWidth()
                .height(((240 - 12) * o.value).dp.coerceAtLeast(52.dp))
                .clip(RoundedCornerShape(26.dp)).background(cs.primary),
        )
        Icon(
            if (left) Icons.Rounded.WbSunny else if (o.value <= 0.001f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
            null, tint = cs.onPrimary,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 19.dp).size(26.dp),
        )
    }
}

@Composable
private fun LevelHint(text: String, modifier: Modifier, align: TextAlign) {
    Text(
        text, modifier, fontSize = 13.sp, color = PlayerColours.muted, textAlign = align,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun LevelText(v: Float) {
    Text("${(v * 100).toInt()} %", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = PlayerColours.text, style = TabularNums)
}

@Composable
private fun ErrorCard(message: String, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.padding(32.dp).clip(RoundedCornerShape(28.dp)).background(PlayerColours.glass).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(message, fontSize = 15.sp, color = PlayerColours.text, textAlign = TextAlign.Center)
        Surface(onClick = { PlayerEngine.retry() }, shape = CircleShape, color = cs.primary, contentColor = cs.onPrimary, modifier = Modifier.height(PILL_HEIGHT)) {
            Box(Modifier.padding(horizontal = 22.dp), contentAlignment = Alignment.Center) { Text("Try again", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

private fun backIcon(n: Int): ImageVector = when (n) { 5 -> Icons.Rounded.Replay5; 10 -> Icons.Rounded.Replay10; 30 -> Icons.Rounded.Replay30; else -> Icons.Rounded.FastRewind }
private fun forwardIcon(n: Int): ImageVector = when (n) { 5 -> Icons.Rounded.Forward5; 10 -> Icons.Rounded.Forward10; 30 -> Icons.Rounded.Forward30; else -> Icons.Rounded.FastForward }


