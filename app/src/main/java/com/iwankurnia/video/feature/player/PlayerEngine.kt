package com.iwankurnia.video.feature.player

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.PlayRequest
import com.iwankurnia.video.core.player.Hooks
import com.iwankurnia.video.core.player.NowPlaying
import com.iwankurnia.video.core.player.Playback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One text or audio track as the Tracks sheet lists it. */
data class TrackChoice(
    val group: Tracks.Group?,
    val trackIndex: Int,
    val label: String,
    val note: String,
    val selected: Boolean,
    /** The subtitle file behind it (null for tracks inside the video). */
    val fileUri: String? = null,
)

/**
 * The one ExoPlayer of the app, shared by [PlayerActivity] (picture, controls) and
 * [PlaybackService] (media session, notification, sound only). Process-wide; every member is
 * touched on the main thread only. State the screens draw is Compose state, so they recompose on
 * their own.
 */
@OptIn(UnstableApi::class)
object PlayerEngine {
    private lateinit var app: Application
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The request handed over by [Playback.launcher] (no Intent extra size limit). */
    var pending: PlayRequest? = null

    var player by mutableStateOf<ExoPlayer?>(null)
        private set

    // ---- What plays ----
    var items by mutableStateOf<List<PlayItem>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    val item: PlayItem? get() = items.getOrNull(index)
    val live: Boolean get() = item?.isLive == true

    // ---- Playback state (ticked) ----
    var playing by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(false)
        private set
    /** Play was asked for (it may still be loading). */
    var wantsPlay by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var bufferedMs by mutableLongStateOf(0L)
        private set
    var videoSize by mutableStateOf(VideoSize.UNKNOWN)
        private set
    var tracks by mutableStateOf(Tracks.EMPTY)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    // ---- Choices ----
    var settings by mutableStateOf(AppSettings())
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var repeat by mutableStateOf(RepeatChoice.OFF)
        private set
    var ab by mutableStateOf(AbLoop())
        private set
    var sleep by mutableStateOf(SleepChoice.OFF)
        private set
    private var sleepEndsAt = 0L
    var sleepMinutesLeft by mutableStateOf<Int?>(null)
        private set
    var boost by mutableStateOf(false)
        private set
    var muted by mutableStateOf(false)
        private set

    // ---- Subtitles ----
    var subFiles by mutableStateOf<List<SubFile>>(emptyList())
        private set
    var offsetMs by mutableLongStateOf(0L)
        private set
    var cues by mutableStateOf<List<Cue>>(emptyList())
        private set
    private var onCuesLast: List<Cue> = emptyList()
    private val delayBuffer = CueDelayBuffer<Cue>()
    private var timeline: CueTimeline<Cue>? = null
    private var timelineUri: String? = null
    private var timelineJob: Job? = null
    private var pendingSelectUri: String? = null

    // ---- Presence ----
    /** The player screen is started (on screen, full or picture in picture). */
    var visible = false
        private set
    var inPip by mutableStateOf(false)
    var soundOnly by mutableStateOf(false)
        private set
    internal var service: PlaybackService? = null

    private var loudness: LoudnessEnhancer? = null
    private var tickJob: Job? = null
    private var lastSave = 0L
    private var lastKey: String? = null
    /** The item the per-item state belongs to (its position is the one being saved). */
    private var entered: PlayItem? = null
    private var lastPosition = 0L
    private var lastDuration = 0L

    fun install(application: Application) {
        app = application
        scope.launch { SettingsStore.flow(app).collect { applySettings(it) } }
    }

    private fun applySettings(s: AppSettings) {
        val old = settings
        settings = s
        player?.let { p ->
            if (old.subtitleLanguages != s.subtitleLanguages) applyPreferredLanguages(p)
        }
    }

    // ---- Opening and closing ----

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        // The notification's and picture in picture's buttons say 10 s; the screen's use the setting.
        val n = 10_000L
        val p = ExoPlayer.Builder(app, PlayerSources.renderers(app, settings.hardwareDecoding))
            .setMediaSourceFactory(HeaderAwareSourceFactory(Playback.factory(app)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(n)
            .setSeekForwardIncrementMs(n)
            .build()
        p.addListener(listener)
        player = p
        applyPreferredLanguages(p)
        attachLoudness(p.audioSessionId)
        startTicking()
        return p
    }

    private fun applyPreferredLanguages(p: ExoPlayer) {
        val langs = SubtitleNames.preferred(settings.subtitleLanguages)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredTextLanguages(*langs.toTypedArray())
            .build()
    }

    /** Starts [request]: resume point, subtitle files, start speed; plays at once. */
    fun open(context: Context, request: PlayRequest) {
        if (request.items.isEmpty()) return
        scope.launch {
            val s = withContext(Dispatchers.IO) { SettingsStore.get(app) }
            settings = s
            saveNow()
            val p = ensurePlayer()
            val list = request.items
            val start = request.startIndex.coerceIn(0, list.lastIndex)
            val first = list[start]
            val preferred = SubtitleNames.preferred(s.subtitleLanguages)
            val (mediaItems, startMs) = withContext(Dispatchers.IO) {
                val resume = if (request.startMs >= 0) request.startMs
                else if (s.resume && !first.isLive) Positions.get(first.key)?.takeIf { !it.watched }?.positionMs ?: 0L
                else 0L
                list.map { PlayerSources.mediaItem(it, PlayerSources.subFiles(app, it), preferred) } to resume
            }
            items = list
            index = start
            error = null
            ended = false
            ab = AbLoop()
            repeat = RepeatChoice.OFF
            changeSleep(SleepChoice.OFF)
            p.repeatMode = Player.REPEAT_MODE_OFF
            p.shuffleModeEnabled = request.shuffle
            p.setMediaItems(mediaItems, start, if (first.isLive) C.TIME_UNSET else startMs)
            cancelLiveRetry()
            applyPauseAtEnd()
            changeSpeed(if (first.isLive) 1f else s.startSpeed)
            p.prepare()
            p.playWhenReady = true
            enterItem(first)
            startService(context)
            publish()
        }
    }

    /** Stops everything: the Back button, or the picture-in-picture window closed without sound. */
    fun close() {
        saveNow()
        // A video on a TV goes with the player: the TV stops, the server and locks are let go.
        runCatching { Hooks.cast?.stop() }
        cancelLiveRetry()
        Playback.publish(null)
        service?.shutDown()
        service = null
        timelineJob?.cancel()
        tickJob?.cancel()
        tickJob = null
        loudness?.runCatching { release() }
        loudness = null
        player?.let { p ->
            p.removeListener(listener)
            p.release()
        }
        player = null
        items = emptyList()
        index = 0
        playing = false
        wantsPlay = false
        soundOnly = false
        cues = emptyList()
        tracks = Tracks.EMPTY
        videoSize = VideoSize.UNKNOWN
        lastKey = null
        entered = null
        boost = false
        muted = false
    }

    private fun startService(context: Context) {
        if (service != null) return
        runCatching { context.startService(Intent(context, PlaybackService::class.java)) }
    }

    // ---- The screen comes and goes ----

    fun onScreenStarted() {
        visible = true
        soundOnly = false
        service?.setBackground(false)
        publish()
    }

    /** The screen went away (home, another app, screen off, picture in picture closed). */
    fun onScreenStopped(context: Context) {
        visible = false
        val p = player ?: return
        if (p.playWhenReady && settings.backgroundSound && !ended) {
            soundOnly = true
            if (service == null) startService(context)
            service?.setBackground(true)
        } else {
            p.pause()
            saveNow()
        }
        publish()
    }

    // ---- Controls ----

    fun togglePlay() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) { p.seekToDefaultPosition(p.currentMediaItemIndex); p.play(); return }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (p.playWhenReady) p.pause() else p.play()
    }

    fun play() { player?.play() }
    fun pause() { player?.pause() }

    fun seekTo(ms: Long) {
        val p = player ?: return
        if (live) return
        p.seekTo(ms.coerceAtLeast(0))
        positionMs = ms.coerceAtLeast(0)
    }

    fun seekBy(deltaMs: Long) {
        val p = player ?: return
        if (live) return
        val d = p.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        seekTo((p.currentPosition + deltaMs).coerceIn(0, d))
    }

    fun next() {
        val p = player ?: return
        val n = p.mediaItemCount
        if (n <= 1) return
        val i = p.currentMediaItemIndex
        when {
            p.hasNextMediaItem() -> p.seekToNextMediaItem()
            live || repeat == RepeatChoice.ALL -> p.seekToDefaultPosition(0)
            else -> p.seekToDefaultPosition((i + 1).coerceAtMost(n - 1))
        }
    }

    fun previous() {
        val p = player ?: return
        val n = p.mediaItemCount
        // Like every player: a few seconds in, Previous goes back to the start of this one.
        if (!live && p.currentPosition > 5_000) { p.seekTo(0); return }
        when {
            p.hasPreviousMediaItem() -> p.seekToPreviousMediaItem()
            live && n > 1 -> p.seekToDefaultPosition(n - 1)
            else -> p.seekTo(0)
        }
    }

    val hasNext: Boolean get() = items.size > 1 && (live || repeat == RepeatChoice.ALL || index < items.lastIndex)
    val hasPrevious: Boolean get() = items.size > 1 || !live

    fun changeSpeed(s: Float) {
        val v = Speeds.clamp(s)
        speed = v
        player?.setPlaybackSpeed(v)
    }

    fun changeRepeat(r: RepeatChoice) {
        repeat = r
        ab = AbLoop()
        player?.repeatMode = when (r) {
            RepeatChoice.ONE -> Player.REPEAT_MODE_ONE
            RepeatChoice.ALL -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /** A tap on the seek bar while repeating A to B sets A, then B. */
    fun abTap(ms: Long) { ab = ab.tap(ms) }

    fun changeSleep(c: SleepChoice) {
        sleep = c
        sleepEndsAt = if (c.minutes > 0) SystemClock.elapsedRealtime() + c.minutes * 60_000L else 0L
        applyPauseAtEnd()
        sleepMinutesLeft = if (c.minutes > 0) c.minutes else null
        publish()
    }

    fun changeBoost(on: Boolean) {
        boost = on
        val l = loudness ?: player?.let { attachLoudness(it.audioSessionId); loudness }
        l?.runCatching { enabled = on }
    }

    private fun attachLoudness(session: Int) {
        loudness?.runCatching { release() }
        loudness = null
        if (session == C.AUDIO_SESSION_ID_UNSET || session == 0) return
        loudness = runCatching {
            LoudnessEnhancer(session).apply {
                setTargetGain(BOOST_MB)
                enabled = boost
            }
        }.getOrNull()
    }

    fun toggleMute() {
        val p = player ?: return
        muted = !muted
        p.volume = if (muted) 0f else 1f
    }

    /** Frame by frame: pauses and moves one frame (the video's frame rate, else 30 a second). */
    fun stepFrame(forward: Boolean) {
        val p = player ?: return
        if (live) return
        p.pause()
        val fps = p.videoFormat?.frameRate?.takeIf { it > 1f } ?: 30f
        val step = (1000f / fps).toLong().coerceAtLeast(1)
        seekTo((p.currentPosition + if (forward) step else -step).coerceAtLeast(0))
    }

    // ---- Tracks ----

    fun textChoices(): List<TrackChoice> {
        val out = ArrayList<TrackChoice>()
        val files = subFiles.associateBy { it.uri }
        for (g in tracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                val fileUri = f.id?.let { id -> id.indexOf(PlayerSources.SUB_ID).takeIf { it >= 0 }?.let { id.substring(it + PlayerSources.SUB_ID.length) } }
                val file = fileUri?.let { files[it] }
                val lang = SubtitleNames.languageName(f.language)
                val label = when {
                    lang.isNotEmpty() && file == null && !f.label.isNullOrBlank() && f.label != lang -> "$lang, ${f.label}"
                    lang.isNotEmpty() -> lang
                    !f.label.isNullOrBlank() && file == null -> f.label!!
                    file != null -> SubtitleNames.query(file.name).ifBlank { file.name }
                    else -> "Subtitles ${out.size + 1}"
                }
                val note = when (file?.origin) {
                    SubOrigin.BESIDE, SubOrigin.LOADED -> file.name
                    null -> {
                        val fmt = SubtitleNames.formatName(if (f.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) f.codecs else f.sampleMimeType)
                        if (fmt.isEmpty()) "In the video" else "In the video · $fmt"
                    }
                }
                out += TrackChoice(g, i, label, note, g.isTrackSelected(i), fileUri)
            }
        }
        return out
    }

    fun audioChoices(): List<TrackChoice> {
        val out = ArrayList<TrackChoice>()
        for (g in tracks.groups) {
            if (g.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                val lang = SubtitleNames.languageName(f.language)
                val label = f.label?.takeIf { it.isNotBlank() } ?: lang.ifEmpty { "Sound ${out.size + 1}" }
                val note = listOf(AudioNames.channels(f.channelCount), AudioNames.codec(f.sampleMimeType)).filter { it.isNotEmpty() }.joinToString(" · ")
                out += TrackChoice(g, i, label, note, g.isTrackSelected(i))
            }
        }
        return out
    }

    val textOn: Boolean get() = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }

    fun selectTrack(c: TrackChoice) {
        val p = player ?: return
        val g = c.group ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(g.type, false)
            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, c.trackIndex))
            .build()
    }

    fun subtitlesOff() {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        cues = emptyList()
    }

    /** The selected subtitle is a file Video could read whole: both offset directions work. */
    val offsetCanGoEarlier: Boolean get() = timeline != null && timelineUri != null && timelineUri == selectedFileUri()

    fun nudgeOffset(later: Boolean) {
        val k = item?.key ?: return
        offsetMs = SubtitleSync.step(offsetMs, later, offsetCanGoEarlier)
        SubtitleStore.setOffset(app, k, offsetMs)
        delayBuffer.clear()
        delayBuffer.add(player?.currentPosition ?: 0L, onCuesLast)
        renderCues()
    }

    /** Adds a subtitle file to the playing video (Load a file) and turns it on. */
    fun addSubtitle(file: SubFile) {
        val p = player ?: return
        val it0 = item ?: return
        SubtitleStore.add(app, it0.key, file)
        subFiles = (subFiles.filterNot { it.uri == file.uri } + file)
        val i = p.currentMediaItemIndex
        val pos = p.currentPosition
        val pwr = p.playWhenReady
        val mi = PlayerSources.mediaItem(it0, subFiles, SubtitleNames.preferred(settings.subtitleLanguages))
        pendingSelectUri = file.uri
        p.replaceMediaItem(i, mi)
        if (p.currentMediaItemIndex != i || kotlin.math.abs(p.currentPosition - pos) > 1_000) p.seekTo(i, pos)
        p.playWhenReady = pwr
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
    }

    private fun selectedFileUri(): String? {
        for (g in tracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT || !g.isSelected) continue
            for (i in 0 until g.length) if (g.isTrackSelected(i)) {
                val id = g.getTrackFormat(i).id ?: continue
                val at = id.indexOf(PlayerSources.SUB_ID)
                if (at >= 0) return id.substring(at + PlayerSources.SUB_ID.length)
            }
        }
        return null
    }

    /** "HEVC 1080p · 5.1 AC-3" for the Details row. */
    fun techLine(): String {
        val p = player
        val v = p?.videoFormat
        val a = p?.audioFormat
        val video = listOf(AudioNames.videoCodec(v?.sampleMimeType), AudioNames.resolution(v?.width ?: 0, v?.height ?: 0)).filter { it.isNotEmpty() }.joinToString(" ")
        val audio = listOf(AudioNames.channels(a?.channelCount ?: 0), AudioNames.codec(a?.sampleMimeType)).filter { it.isNotEmpty() }.joinToString(" ")
        return listOf(video, audio).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    // ---- Per item ----

    private fun enterItem(it: PlayItem) {
        if (lastKey == it.key) return
        lastKey = it.key
        entered = it
        ab = AbLoop()
        delayBuffer.clear()
        onCuesLast = emptyList()
        cues = emptyList()
        timeline = null
        timelineUri = null
        timelineJob?.cancel()
        offsetMs = SubtitleStore.offset(app, it.key)
        subFiles = PlayerSources.subFiles(app, it)
        lastPosition = 0
        lastDuration = it.durationMs
    }

    // ---- Subtitle drawing ----

    private fun renderCues() {
        val p = player ?: return
        if (!textOn) { if (cues.isNotEmpty()) cues = emptyList(); return }
        val tl = timeline
        val next = when {
            tl != null && timelineUri == selectedFileUri() -> tl.at(p.currentPosition * 1000, offsetMs * 1000)
            offsetMs > 0 -> delayBuffer.at(p.currentPosition, offsetMs)
            else -> onCuesLast
        }
        if (next != cues) cues = next
    }

    /** Reads the selected subtitle file whole, so offsets work both ways. */
    private fun refreshTimeline() {
        val uri = selectedFileUri()
        if (uri == timelineUri) return
        timelineJob?.cancel()
        timeline = null
        timelineUri = null
        if (uri == null) {
            offsetMs = SubtitleSync.clampFor(offsetMs, false)
            return
        }
        val file = subFiles.firstOrNull { it.uri == uri }
        val mime = SubtitleNames.mimeFor(file?.name ?: uri) ?: return
        timelineJob = scope.launch {
            val tl = withContext(Dispatchers.IO) { runCatching { PlayerSources.parseTimeline(PlayerSources.readAll(app, uri), mime) }.getOrNull() }
            if (tl != null && tl.size > 0 && selectedFileUri() == uri) {
                timeline = tl
                timelineUri = uri
                renderCues()
            }
        }
    }

    // ---- Listener ----

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying
            if (isPlaying) livePlayingSince = SystemClock.elapsedRealtime()
            if (!isPlaying) saveNow()
            publish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            wantsPlay = playWhenReady
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                if (sleep == SleepChoice.END) changeSleep(SleepChoice.OFF)
                // A live channel stopped (paused at its end instead of moving on): try it again.
                else if (live && !playWhenReady) retryLive()
            }
            publish()
        }

        override fun onPlaybackStateChanged(state: Int) {
            waiting = state == Player.STATE_BUFFERING
            ended = state == Player.STATE_ENDED
            if (state == Player.STATE_READY) error = null
            if (ended) {
                item?.let { save(it, durationMs, durationMs) }
                if (sleep == SleepChoice.END) changeSleep(SleepChoice.OFF)
                else if (live) retryLive()
            }
            publish()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = player ?: return
            val newIndex = p.currentMediaItemIndex
            val previous = entered
            val newItem = items.getOrNull(newIndex)
            if (previous != null && newItem != null && previous.key != newItem.key) {
                save(previous, if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) lastDuration else lastPosition, lastDuration)
            }
            index = newIndex
            newItem ?: return
            val changed = lastKey != newItem.key
            enterItem(newItem)
            if (changed && !newItem.isLive && settings.resume &&
                (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK || reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            ) {
                scope.launch {
                    val at = withContext(Dispatchers.IO) { Positions.get(newItem.key) }?.takeIf { !it.watched && it.positionMs > 0 }?.positionMs
                    if (at != null && item?.key == newItem.key && (player?.currentPosition ?: 0) < 3_000) player?.seekTo(at)
                }
            }
            if (changed) {
                cancelLiveRetry()
                applyPauseAtEnd()
                changeSpeed(if (newItem.isLive) 1f else speed)
            }
            publish()
        }

        override fun onTracksChanged(t: Tracks) {
            tracks = t
            pendingSelectUri?.let { uri ->
                val c = textChoices().firstOrNull { it.fileUri == uri }
                if (c != null) {
                    pendingSelectUri = null
                    selectTrack(c)
                }
            }
            refreshTimeline()
            renderCues()
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.width > 0 && size.height > 0) videoSize = size
        }

        override fun onCues(cueGroup: CueGroup) {
            val p = player ?: return
            onCuesLast = cueGroup.cues
            delayBuffer.add(p.currentPosition, cueGroup.cues)
            renderCues()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                delayBuffer.clear()
                renderCues()
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            attachLoudness(audioSessionId)
        }

        override fun onPlayerError(e: PlaybackException) {
            val p = player ?: return
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                p.seekToDefaultPosition()
                p.prepare()
                return
            }
            // A live channel that drops out is tried again (never another channel on its own).
            if (live && LiveRetry.recoverable(e.errorCode) && retryLive()) { publish(); return }
            error = when (e.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                -> "Can't reach this video. Check the connection and try again."
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "This video isn't there any more."
                PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Video isn't allowed to open this file."
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                -> "This video's format can't be played on this phone."
                else -> "This video can't be played."
            }
            publish()
        }
    }

    /** Tries again after an error (the Try again pill). */
    fun retry() {
        val p = player ?: return
        error = null
        if (live) {
            cancelLiveRetry()
            restartLive(p)
            return
        }
        p.prepare()
        p.play()
    }

    // ---- Live channels: a channel that ends or drops out is tried again, never skipped ----

    private var liveRetries = 0
    private var liveRetryJob: Job? = null
    private var livePlayingSince = 0L

    /** Live items pause at their end instead of moving on to the next channel; so does Sleep "end of video". */
    private fun applyPauseAtEnd() {
        player?.pauseAtEndOfMediaItems = sleep == SleepChoice.END || live
    }

    private fun cancelLiveRetry() {
        liveRetryJob?.cancel()
        liveRetryJob = null
        liveRetries = 0
    }

    /**
     * The live channel ended or failed: the same channel again after [LiveRetry.DELAY_MS], at most
     * [LiveRetry.MAX] times in a row, then the calm error card with Try again. False when no retry
     * is left (the caller shows the error).
     */
    private fun retryLive(): Boolean {
        val p = player ?: return false
        if (liveRetryJob?.isActive == true) return true
        if (!LiveRetry.canRetry(liveRetries)) {
            if (error == null) error = "This channel stopped. Check the connection and try again."
            p.pause()
            publish()
            return false
        }
        liveRetries++
        val key = item?.key
        waiting = true
        liveRetryJob = scope.launch {
            delay(LiveRetry.DELAY_MS)
            val q = player ?: return@launch
            if (item?.key != key) return@launch
            restartLive(q)
        }
        return true
    }

    /** Loads the live channel afresh (its playlist again) and plays it from the live edge. */
    private fun restartLive(p: ExoPlayer) {
        val i = p.currentMediaItemIndex
        p.stop()
        p.seekToDefaultPosition(i)
        p.prepare()
        p.play()
    }

    // ---- Ticking: position, A-B, sleep, subtitles, saving, mini player ----

    private fun startTicking() {
        tickJob?.cancel()
        tickJob = scope.launch {
            var lastPublish = 0L
            while (isActive) {
                val p = player ?: break
                val now = SystemClock.elapsedRealtime()
                positionMs = p.currentPosition.coerceAtLeast(0)
                durationMs = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: (item?.durationMs ?: 0L)
                bufferedMs = p.bufferedPosition.coerceAtLeast(0)
                // A live channel that has played for a while again earns its retries back.
                if (liveRetries > 0 && p.isPlaying && liveRetryJob?.isActive != true && now - livePlayingSince >= LiveRetry.SETTLED_MS) liveRetries = 0
                if (item != null && item?.key == lastKey) {
                    lastPosition = positionMs
                    if (durationMs > 0) lastDuration = durationMs
                }
                // A to B.
                if (repeat == RepeatChoice.AB && p.isPlaying) ab.jumpAt(positionMs)?.let { p.seekTo(it) }
                // Sleep timer.
                if (sleepEndsAt > 0) {
                    val left = sleepEndsAt - now
                    if (left <= 0) {
                        p.pause()
                        changeSleep(SleepChoice.OFF)
                    } else sleepMinutesLeft = PlayerTime.minutesLeft(left)
                }
                renderCues()
                if (p.isPlaying && now - lastSave >= SAVE_EVERY_MS) saveNow()
                if (now - lastPublish >= 1_000) { publish(); lastPublish = now }
                val custom = textOn && (offsetMs != 0L || timeline != null)
                delay(if (visible && custom) 50 else if (visible) 200 else 500)
            }
        }
    }

    private fun saveNow() {
        val p = player ?: return
        val it0 = item ?: return
        if (it0.key != lastKey) return
        lastSave = SystemClock.elapsedRealtime()
        val pos = p.currentPosition
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: it0.durationMs
        if (pos <= 0 && dur <= 0) return
        save(it0, pos, dur)
    }

    private fun save(it0: PlayItem, pos: Long, dur: Long) {
        // "Open with Video" from another app hands a content:// uri with a grant that ends with the
        // player: it could never be opened again, so it stays out of Continue watching and the widget.
        if (it0.isLive || it0.key.startsWith("uri:content:")) return
        scope.launch(Dispatchers.IO) { runCatching { Positions.save(it0, pos, dur) } }
    }

    fun publish() {
        val it0 = item
        val p = player
        if (it0 == null || p == null) { Playback.publish(null); return }
        Playback.publish(
            NowPlaying(
                item = it0,
                playing = p.playWhenReady && !ended,
                positionMs = p.currentPosition.coerceAtLeast(0),
                durationMs = durationMs,
                soundOnly = soundOnly,
                sleepMinutesLeft = sleepMinutesLeft,
            ),
        )
    }

    /** Video's frame-rate–independent "a frame of [Format]" helper for the menu. */
    fun videoFormat(): Format? = player?.videoFormat

    private const val SAVE_EVERY_MS = 5_000L
    /** "Boost quiet speech": +8 dB through the platform loudness enhancer. */
    private const val BOOST_MB = 800
}
