package com.iwankurnia.video.feature.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.iwankurnia.video.MainActivity
import com.iwankurnia.video.core.data.ThemeMode
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.ui.VideoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The player window: its own task, picture in picture, turns with the video. Always dark; only
 * the accent follows the wallpaper. The picture and the sound belong to [PlayerEngine]; this
 * activity draws [PlayerScreen] and does the window things (orientation, brightness, PiP,
 * pickers, saving a frame).
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private var surfaceView: SurfaceView? = null
    /** A short note shown over the video ("Saved to Pictures/Video frames"). */
    var note by mutableStateOf<String?>(null)
    private var wasInPip = false

    private val pickSubtitle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { onSubtitlePicked(it) } }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(EXTRA_PIP, 0)) {
                PIP_BACK -> PlayerEngine.seekBy(-10_000)
                PIP_TOGGLE -> PlayerEngine.togglePlay()
                PIP_FORWARD -> PlayerEngine.seekBy(10_000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        hideSystemBars()
        ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(ACTION_PIP), ContextCompat.RECEIVER_NOT_EXPORTED)
        handle(intent)
        setContent {
            // Always dark; dynamic colour gives the accent from the wallpaper.
            VideoTheme(ThemeMode.DARK) { PlayerScreen(this) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN -> {
                val request = PlayerEngine.pending
                PlayerEngine.pending = null
                if (request != null) PlayerEngine.open(this, request)
                else if (PlayerEngine.player == null) finish()
            }
            else -> if (PlayerEngine.player == null) finish()
        }
    }

    override fun onStart() {
        super.onStart()
        PlayerEngine.onScreenStarted()
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations || isFinishing) return
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive != false
        val pipClosed = (wasInPip || isInPictureInPictureMode) && interactive
        if (pipClosed && !PlayerEngine.settings.backgroundSound) {
            // The small window was closed and the sound shouldn't carry on: stop.
            closePlayer()
            return
        }
        PlayerEngine.onScreenStopped(this)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipReceiver) }
        surfaceView?.let { PlayerEngine.player?.clearVideoSurfaceView(it) }
        surfaceView = null
        super.onDestroy()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        wasInPip = isInPictureInPictureMode
        PlayerEngine.inPip = isInPictureInPictureMode
    }

    // ---- Called by the screen ----

    fun closePlayer() {
        PlayerEngine.close()
        finishAndRemoveTask()
    }

    /** Channels (live): back to the app's Streams, the player stays out of the way. */
    fun backToApp() {
        closePlayer()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun bindSurface(view: SurfaceView?) {
        val old = surfaceView
        if (old != null && old !== view) PlayerEngine.player?.clearVideoSurfaceView(old)
        surfaceView = view
        if (view != null) PlayerEngine.player?.setVideoSurfaceView(view)
    }

    fun enterPip() {
        runCatching { enterPictureInPictureMode(pipParams(PlayerEngine.settings.autoPip && PlayerEngine.playing)) }
    }

    fun updatePip(autoEnter: Boolean) {
        runCatching { setPictureInPictureParams(pipParams(autoEnter)) }
    }

    private fun pipParams(autoEnter: Boolean): PictureInPictureParams {
        val v = PlayerEngine.videoSize
        val (w, h) = Orientation.pipRatio(v.width, v.height, v.pixelWidthHeightRatio)
        val live = PlayerEngine.live
        val actions = buildList {
            if (!live) add(pipAction(PIP_BACK, androidx.media3.session.R.drawable.media3_icon_skip_back_10, "Back 10 seconds"))
            if (PlayerEngine.playing) add(pipAction(PIP_TOGGLE, androidx.media3.session.R.drawable.media3_icon_pause, "Pause"))
            else add(pipAction(PIP_TOGGLE, androidx.media3.session.R.drawable.media3_icon_play, "Play"))
            if (!live) add(pipAction(PIP_FORWARD, androidx.media3.session.R.drawable.media3_icon_skip_forward_10, "Forward 10 seconds"))
        }
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(w, h))
            .setActions(actions)
            .setAutoEnterEnabled(autoEnter)
            .setSeamlessResizeEnabled(true)
            .build()
    }

    private fun pipAction(cmd: Int, icon: Int, title: String): RemoteAction {
        val pi = PendingIntent.getBroadcast(
            this, cmd,
            Intent(ACTION_PIP).setPackage(packageName).putExtra(EXTRA_PIP, cmd),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return RemoteAction(Icon.createWithResource(this, icon), title, title, pi)
    }

    fun applyOrientation(turn: ScreenTurn) {
        val want = when (turn) {
            ScreenTurn.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
            ScreenTurn.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            ScreenTurn.FOLLOW_PHONE -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
        if (requestedOrientation != want) requestedOrientation = want
    }

    val isPortrait: Boolean get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /**
     * The player is a full-screen picture: the status and navigation bars stay hidden all the time.
     * A swipe from the edge shows them for a moment over the video; the controls and sheets keep
     * clear of the camera cutout through the safe-drawing insets.
     */
    fun hideSystemBars() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Back from a picker, a dialog or the notification shade: hide the bars again.
        if (hasFocus) hideSystemBars()
    }

    /** This window's brightness, 0..1 (the phone's own until the player changes it). */
    fun brightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0f) return b
        return runCatching { Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
    }

    fun setBrightness(v: Float) {
        window.attributes = window.attributes.apply { screenBrightness = v.coerceIn(0.01f, 1f) }
    }

    fun volume(): Float {
        val am = getSystemService(AudioManager::class.java) ?: return 0.5f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    fun setVolume(v: Float) {
        val am = getSystemService(AudioManager::class.java) ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v * max).coerceIn(0, max), 0) }
    }

    // ---- Subtitles from a file ----

    fun pickSubtitleFile() {
        runCatching { pickSubtitle.launch(arrayOf("application/x-subrip", "text/*", "application/octet-stream", "*/*")) }
    }

    private fun onSubtitlePicked(uri: Uri) {
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""
        if (SubtitleNames.mimeFor(name) == null) {
            note = "Pick an SRT, ASS or VTT file."
            return
        }
        PlayerEngine.addSubtitle(SubFile(uri.toString(), name, SubOrigin.LOADED, SubtitleNames.languageFromName(name)))
    }

    // ---- Save this frame ----

    fun saveFrame() {
        val sv = surfaceView
        val v = PlayerEngine.videoSize
        if (sv == null || sv.width <= 0 || sv.height <= 0) { note = "Couldn't save this frame."; return }
        val scale = if (v.width > 0 && v.height > 0) minOf(1f, 3840f / maxOf(v.width, v.height)) else 1f
        val w = if (v.width > 0) (v.width * scale).toInt() else sv.width
        val h = if (v.height > 0) (v.height * scale).toInt() else sv.height
        val bmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: run { note = "Couldn't save this frame."; return }
        val title = PlayerEngine.item?.title.orEmpty()
        val at = PlayerEngine.positionMs
        runCatching {
            PixelCopy.request(sv, bmp, { result ->
                if (result != PixelCopy.SUCCESS) { note = "Couldn't save this frame."; return@request }
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { writeFrame(bmp, title, at) }
                    note = if (ok) "Saved to Pictures/Video frames" else "Couldn't save this frame."
                }
            }, Handler(Looper.getMainLooper()))
        }.onFailure { note = "Couldn't save this frame." }
    }

    private fun writeFrame(bmp: Bitmap, title: String, atMs: Long): Boolean = runCatching {
        val base = title.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { "Video" }.take(60)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.UK).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$base ${PlayerTime.clock(atMs).replace(':', '.')} $stamp.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Video frames")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return@runCatching false
        contentResolver.openOutputStream(uri)?.use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, out) }
        contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    }.getOrDefault(false)

    // ---- Details ----

    fun openDetails(item: PlayItem) {
        PlayerEngine.pause()
        val json = Json.encodeToString(PlayItem.serializer(), item)
        startActivity(MainActivity.infoIntent(this, json).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        const val ACTION_OPEN = "com.iwankurnia.video.player.OPEN"
        const val ACTION_REOPEN = "com.iwankurnia.video.player.REOPEN"
        private const val ACTION_PIP = "com.iwankurnia.video.player.PIP"
        private const val EXTRA_PIP = "cmd"
        private const val PIP_BACK = 1
        private const val PIP_TOGGLE = 2
        private const val PIP_FORWARD = 3
    }
}
