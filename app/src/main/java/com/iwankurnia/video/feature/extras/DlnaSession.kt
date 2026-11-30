package com.iwankurnia.video.feature.extras

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import androidx.media3.common.util.UnstableApi
import com.iwankurnia.video.core.model.PlayItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** SOAP over HTTP to one renderer. Blocking; call off the main thread. */
class UpnpClient(private val http: OkHttpClient) {
    class SoapException(message: String) : IOException(message)

    fun call(service: UpnpService, action: String, envelope: String): String {
        val req = Request.Builder()
            .url(service.controlUrl)
            .header("SOAPACTION", Soap.actionHeader(service.type, action))
            .header("User-Agent", UPNP_AGENT)
            .post(envelope.toByteArray(Charsets.UTF_8).toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw SoapException(Soap.fault(body) ?: "$action: HTTP ${r.code}")
            return body
        }
    }

    companion object {
        const val UPNP_AGENT = "Android UPnP/1.1 Video/1.0"

        val shared: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .writeTimeout(6, TimeUnit.SECONDS)
                .build()
        }
    }
}

/**
 * One video playing on one TV: the file is served from the phone by [CastServer], the TV is told
 * where to fetch it, and its position and state are read once a second. Commands run one at a
 * time in the order they were given.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@UnstableApi
class DlnaSession(
    context: Context,
    val renderer: Renderer,
    val item: PlayItem,
    private val server: CastServer,
    /** The TV stopped answering or refused the video: the session ends with [reason]. */
    private val onLost: (DlnaSession, String) -> Unit,
) {
    private val app = context.applicationContext
    private val client = UpnpClient(UpnpClient.shared)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serial = Dispatchers.IO.limitedParallelism(1)
    private val watch = TransportWatch()
    private var poller: Job? = null
    @Volatile private var closed = false
    @Volatile private var commandAt = 0L

    private val _position = MutableStateFlow(0L)
    private val _duration = MutableStateFlow(item.durationMs)
    private val _playing = MutableStateFlow(false)
    private val _volume = MutableStateFlow<Int?>(null)
    private val _subtitles = MutableStateFlow(false)
    private val _ended = MutableStateFlow(false)

    val positionMs: StateFlow<Long> get() = _position
    val durationMs: StateFlow<Long> get() = _duration
    val playing: StateFlow<Boolean> get() = _playing
    /** The TV's own volume (0..100), null until known or when it has no RenderingControl. */
    val volume: StateFlow<Int?> get() = _volume
    /** A subtitle went along with the video. */
    val subtitles: StateFlow<Boolean> get() = _subtitles
    /** The video played to its end on the TV. */
    val ended: StateFlow<Boolean> get() = _ended

    private val wifiLock: WifiManager.WifiLock? = runCatching {
        (app.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "video:cast").apply { setReferenceCounted(false) }
    }.getOrNull()
    private val wakeLock: PowerManager.WakeLock? = runCatching {
        (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "video:cast").apply { setReferenceCounted(false) }
    }.getOrNull()

    private val av get() = renderer.avTransport

    /** Sends the video, starts it at [positionMs] and starts watching the TV. */
    fun start(positionMs: Long) {
        _position.value = positionMs.coerceAtLeast(0)
        setPlaying(true)
        watch.commandedPlay()
        command("play the video") {
            val p = published()
            _subtitles.value = p.subtitleUrl != null
            val meta = Didl.build(DidlItem(item.title, p.url, p.mime, item.durationMs, item.sizeBytes, p.subtitleUrl, p.subtitleType))
            // Some TVs refuse a new URI while playing; a failed Stop is fine.
            runCatching { client.call(av, "Stop", Soap.stop(av.type)) }
            client.call(av, "SetAVTransportURI", Soap.setUri(av.type, p.url, meta))
            client.call(av, "Play", Soap.play(av.type))
            if (positionMs > 1500) {
                // Seeking only works once the TV has the stream open.
                val until = System.currentTimeMillis() + 10_000
                while (System.currentTimeMillis() < until) {
                    val st = runCatching { Soap.value(client.call(av, "GetTransportInfo", Soap.transportInfo(av.type)), "CurrentTransportState") }.getOrNull()
                    if (st.equals("PLAYING", true) || st.equals("PAUSED_PLAYBACK", true)) break
                    Thread.sleep(300)
                }
                runCatching { client.call(av, "Seek", Soap.seek(av.type, positionMs)) }
            }
        }
        scope.launch(serial) {
            val rc = renderer.rendering ?: return@launch
            runCatching { client.call(rc, "GetVolume", Soap.getVolume(rc.type)) }.getOrNull()
                ?.let { Soap.value(it, "CurrentVolume")?.toIntOrNull() }?.let { _volume.value = it.coerceIn(0, 100) }
        }
        poller = scope.launch { poll() }
    }

    /**
     * Where the TV fetches the video: a stream or DLNA server link (http/https) goes to the TV as
     * it is; everything else is served by [CastServer].
     */
    private fun published(): CastServer.Published {
        val uri = item.uri
        val p = server.publish(item)
        if (!uri.startsWith("http://", true) && !uri.startsWith("https://", true)) return p
        if (com.iwankurnia.video.core.player.Hooks.downloads?.localCopy(item.key) != null) return p
        return p.copy(url = uri, mime = Didl.mime(item.mime, uri.substringAfterLast('/')))
    }

    fun togglePlay() {
        if (_ended.value) {
            // Stopped at the end: Play starts it again from the beginning on every TV.
            _ended.value = false
            _position.value = 0
            resume()
            return
        }
        if (_playing.value) pause() else resume()
    }

    fun pause() {
        setPlaying(false)
        watch.commandedHalt()
        command("pause") { client.call(av, "Pause", Soap.pause(av.type)) }
    }

    fun resume() {
        setPlaying(true)
        watch.commandedPlay()
        command("play") { client.call(av, "Play", Soap.play(av.type)) }
    }

    fun seekTo(positionMs: Long) {
        val dur = _duration.value
        val target = if (dur > 0) positionMs.coerceIn(0, dur) else positionMs.coerceAtLeast(0)
        _position.value = target
        command("seek") { client.call(av, "Seek", Soap.seek(av.type, target)) }
    }

    fun skip(deltaMs: Long) = seekTo(_position.value + deltaMs)

    fun setVolume(percent: Int) {
        val v = percent.coerceIn(0, 100)
        _volume.value = v
        val rc = renderer.rendering ?: return
        if (closed) return
        scope.launch(serial) { runCatching { client.call(rc, "SetVolume", Soap.setVolume(rc.type, v)) } }
    }

    private fun command(what: String, block: () -> Unit) {
        if (closed) return
        commandAt = System.currentTimeMillis()
        scope.launch(serial) {
            try {
                block()
            } catch (e: Exception) {
                if (!closed) lose("${renderer.name} didn't $what: ${com.iwankurnia.video.core.ui.plainError(e, "no answer")}")
            }
        }
    }

    private fun setPlaying(on: Boolean) {
        _playing.value = on
        if (on) {
            runCatching { wifiLock?.acquire() }
            runCatching { wakeLock?.acquire(4 * 60 * 60 * 1000L) }
        } else {
            runCatching { wifiLock?.release() }
            runCatching { wakeLock?.release() }
        }
    }

    private suspend fun poll() {
        var failures = 0
        while (scope.isActive && !closed) {
            delay(1000)
            // Don't read stale state straight after a command.
            if (System.currentTimeMillis() - commandAt < 700) continue
            try {
                val t = client.call(av, "GetTransportInfo", Soap.transportInfo(av.type))
                val state = Soap.value(t, "CurrentTransportState").orEmpty()
                val p = client.call(av, "GetPositionInfo", Soap.positionInfo(av.type))
                val rel = UpnpTime.parse(Soap.value(p, "RelTime"))
                val dur = UpnpTime.parse(Soap.value(p, "TrackDuration"))
                failures = 0
                if (closed) return
                if (dur != null && dur > 0) _duration.value = dur
                when (watch.onPoll(state, rel, dur)) {
                    TransportWatch.Verdict.ENDED -> {
                        setPlaying(false)
                        _ended.value = true
                        _position.value = _duration.value
                    }
                    TransportWatch.Verdict.STOPPED_BY_DEVICE -> setPlaying(false)
                    TransportWatch.Verdict.NOTHING -> {
                        // Follow the TV's own remote, but not while our last command settles.
                        val settled = System.currentTimeMillis() - commandAt > 3000
                        when (state.uppercase()) {
                            "PLAYING" -> if (!_playing.value && settled) {
                                setPlaying(true)
                                watch.commandedPlay()
                            }
                            "PAUSED_PLAYBACK" -> if (_playing.value && settled) setPlaying(false)
                        }
                    }
                }
                val settledSeek = System.currentTimeMillis() - commandAt > 1500
                if (settledSeek && rel != null && rel >= 0 && (state.equals("PLAYING", true) || state.equals("PAUSED_PLAYBACK", true))) {
                    _position.value = rel
                }
            } catch (e: Exception) {
                failures++
                if (failures >= 4) {
                    lose("Lost ${renderer.name}. Carry on on this phone.")
                    return
                }
            }
        }
    }

    private fun lose(reason: String) {
        if (closed) return
        onLost(this, reason)
    }

    /** Stops the TV (unless [leavePlaying]) and frees the server and locks. */
    fun close(leavePlaying: Boolean = false) {
        if (closed) return
        closed = true
        poller?.cancel()
        setPlaying(false)
        CoroutineScope(Dispatchers.IO).launch {
            if (!leavePlaying) runCatching { client.call(av, "Stop", Soap.stop(av.type)) }
            runCatching { server.stop() }
        }
        scope.cancel()
    }
}
