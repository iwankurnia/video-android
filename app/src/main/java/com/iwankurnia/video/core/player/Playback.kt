package com.iwankurnia.video.core.player

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.PlayRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The seams between tracks. Core declares them; one track sets each in its Module.install(app);
 * anyone may call them. A hook left null means "that feature is not there" and callers hide the
 * button or show the calm empty state.
 */
object Playback {
    /** Opens the player for [request] (player track: starts PlayerActivity). */
    var launcher: ((Context, PlayRequest) -> Unit)? = null

    fun play(context: Context, request: PlayRequest) { launcher?.invoke(context, request) }
    fun play(context: Context, items: List<PlayItem>, start: Int = 0, fromStart: Boolean = false, shuffle: Boolean = false) =
        play(context, PlayRequest(items, start, if (fromStart) 0 else -1, shuffle))

    /**
     * Builds the DataSource the player reads with. The network track installs one that serves
     * nas://<locationId>/<path> and delegates every other scheme to [defaultFactory].
     */
    var dataSourceFactory: ((Context) -> DataSource.Factory)? = null

    fun defaultFactory(context: Context): DataSource.Factory =
        DefaultDataSource.Factory(
            context,
            DefaultHttpDataSource.Factory().setUserAgent(USER_AGENT).setAllowCrossProtocolRedirects(true),
        )

    fun factory(context: Context): DataSource.Factory = dataSourceFactory?.invoke(context) ?: defaultFactory(context)

    /** What plays in the background (sound only, or PiP), for the mini player in the dock. Set by the player. */
    val nowPlaying: StateFlow<NowPlaying?> get() = _nowPlaying
    internal val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    fun publish(state: NowPlaying?) { _nowPlaying.value = state }

    /** Mini player controls (player track). */
    var togglePause: (() -> Unit)? = null
    /** Brings the playing video back full screen (player track). */
    var reopen: ((Context) -> Unit)? = null

    const val USER_AGENT = "Video/1.0 (Android; personal player)"
}

data class NowPlaying(
    val item: PlayItem,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    /** True while only the sound plays (app left, screen off). */
    val soundOnly: Boolean,
    /** Minutes left on the sleep timer, or null. */
    val sleepMinutesLeft: Int? = null,
)

/** Downloads from the NAS and DLNA servers for offline play (network track). */
interface Downloads {
    fun canDownload(item: PlayItem): Boolean
    fun enqueue(context: Context, items: List<PlayItem>)
    /** The downloaded copy of [key] as a file:// uri, or null. */
    fun localCopy(key: String): String?
    /** key -> 0..1 progress, 1 = done; for the download buttons in lists. */
    val progress: StateFlow<Map<String, Float>>
}

/** One subtitle search result (extras track, Podnapisi, keyless). */
data class SubtitleHit(val id: String, val name: String, val language: String, val detail: String, val fitsLength: Boolean)

/** Keyless online subtitle search (extras track). Never sends anything but the query text. */
interface SubtitleFinder {
    suspend fun search(query: String, language: String, durationMs: Long): List<SubtitleHit>
    /** Downloads [hit] next to the video (or into the app's storage) and returns its file:// uri. */
    suspend fun fetch(context: Context, hit: SubtitleHit, forItem: PlayItem): String
}

/**
 * "Play on" a TV over DLNA (extras track). The player shows [screen] full size when the Cast button
 * is tapped; it hands over the item and where it stands, and gets told when the user stops casting
 * (so local playback can carry on from [onStop]'s position).
 */
interface CastProvider {
    val casting: StateFlow<Boolean>
    @Composable
    fun screen(item: PlayItem, positionMs: Long, onClose: () -> Unit, onStop: (positionMs: Long) -> Unit)
}

object Hooks {
    var downloads: Downloads? = null
    var subtitles: SubtitleFinder? = null
    var cast: CastProvider? = null
}
