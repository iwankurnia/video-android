package com.iwankurnia.video.feature.extras

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.media3.common.util.UnstableApi
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.player.CastProvider
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * "Play on" a TV over DLNA: finds MediaRenderers on the Wi-Fi (SSDP), starts a [DlnaSession] on
 * the one picked, and is the player's [CastProvider] ([Cast.screen] is the full-size page).
 */
@UnstableApi
object Cast : CastProvider {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var searchJob: Job? = null
    internal lateinit var app: Context
        private set

    fun init(context: Context) { app = context.applicationContext }

    /** Renderers found on this Wi-Fi, in the order they answered. */
    val devices = MutableStateFlow<List<Renderer>>(emptyList())
    val searching = MutableStateFlow(false)
    /** Renderer id being connected to, for a spinner on its row. */
    val connecting = MutableStateFlow<String?>(null)
    /** A short message for the page ("Connect to Wi-Fi…", "Lost the TV…"). */
    val message = MutableStateFlow<String?>(null)
    /** The video on a TV right now, or null. */
    val session = MutableStateFlow<DlnaSession?>(null)
    /** Where the video stood when the TV was lost; the open Cast page hands it back to the player. */
    val lostAt = MutableStateFlow<Long?>(null)

    override val casting: StateFlow<Boolean> = session.map { it != null }.stateIn(scope, SharingStarted.Eagerly, false)

    @Composable
    override fun screen(item: PlayItem, positionMs: Long, onClose: () -> Unit, onStop: (positionMs: Long) -> Unit) =
        CastScreen(item, positionMs, onClose, onStop)

    fun onWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** Sends M-SEARCH three times and collects answers for about four seconds. */
    fun search(context: Context) {
        if (searchJob?.isActive == true) return
        val app = context.applicationContext
        searchJob = scope.launch {
            if (!SettingsStore.get(app).dlnaDiscovery) {
                message.value = "Looking for TVs is off in Settings."
                return@launch
            }
            if (!onWifi(app)) {
                message.value = "Connect to Wi-Fi to see TVs."
                return@launch
            }
            message.value = null
            searching.value = true
            val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("video:ssdp").apply { setReferenceCounted(false) }
            val seen = HashSet<String>()
            try {
                lock.acquire()
                DatagramSocket(null).use { socket ->
                    socket.reuseAddress = true
                    socket.bind(InetSocketAddress(0))
                    socket.soTimeout = 400
                    val msg = Ssdp.search().toByteArray(Charsets.US_ASCII)
                    val group = InetAddress.getByName(Ssdp.ADDRESS)
                    val buf = ByteArray(4096)
                    val end = System.currentTimeMillis() + 4500
                    var sent = 0
                    var nextSend = 0L
                    while (System.currentTimeMillis() < end) {
                        if (sent < 3 && System.currentTimeMillis() >= nextSend) {
                            runCatching { socket.send(DatagramPacket(msg, msg.size, group, Ssdp.PORT)) }
                            sent++
                            nextSend = System.currentTimeMillis() + 700
                        }
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        val reply = Ssdp.parse(String(packet.data, 0, packet.length, Charsets.UTF_8)) ?: continue
                        if (!seen.add(reply.location)) continue
                        launch { describe(reply.location)?.let(::addDevice) }
                    }
                }
            } catch (e: Exception) {
                message.value = "Couldn't search this Wi-Fi: ${com.iwankurnia.video.core.ui.plainError(e, "network error")}"
            } finally {
                runCatching { lock.release() }
                // Give the last descriptions a moment.
                delay(1200)
                searching.value = false
            }
        }
    }

    private fun addDevice(r: Renderer) {
        devices.update { list -> list.filterNot { it.id == r.id } + r }
    }

    private fun describe(location: String): Renderer? = runCatching {
        val req = Request.Builder().url(location).header("User-Agent", UpnpClient.UPNP_AGENT).build()
        UpnpClient.shared.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            DeviceDescription.parse(r.body?.string().orEmpty(), location)
        }
    }.getOrNull()

    /** Plays [item] on [renderer] from [positionMs]; a session on another TV hands over. */
    fun start(context: Context, renderer: Renderer, item: PlayItem, positionMs: Long) {
        val app = context.applicationContext
        connecting.value = renderer.id
        message.value = null
        lostAt.value = null
        val generation = ++startGeneration
        scope.launch {
            try {
                val host = localAddressFor(renderer.host) ?: error("not on the same network")
                val server = CastServer(app, host).apply { start(NanoHTTPD.SOCKET_READ_TIMEOUT, true) }
                if (generation != startGeneration) {
                    // Stopped (the player closed) while connecting.
                    runCatching { server.stop() }
                    return@launch
                }
                val s = DlnaSession(app, renderer, item, server) { lost, reason -> lost(lost, reason) }
                val old = session.value
                old?.close(leavePlaying = old.renderer.id == renderer.id)
                s.start(positionMs)
                session.value = s
                // Keeps the process alive (and the TV fed) while the phone is put away.
                CastService.start(app)
            } catch (e: Exception) {
                if (generation == startGeneration) message.value = "Couldn't connect to ${renderer.name}: ${com.iwankurnia.video.core.ui.plainError(e, "no answer")}"
            } finally {
                if (generation == startGeneration) connecting.value = null
            }
        }
    }

    @Volatile private var startGeneration = 0

    /** Ends the session (the TV stops) and returns where the video stood on the TV. */
    fun stopAt(): Long {
        // A connection still being made is dropped too.
        startGeneration++
        connecting.value = null
        val s = session.value ?: return 0
        session.value = null
        val pos = if (s.ended.value) 0L else s.positionMs.value
        s.close(leavePlaying = false)
        return pos
    }

    /** The player closed: the TV stops, the server and the locks are let go. */
    override fun stop() { stopAt() }

    private fun lost(s: DlnaSession, reason: String) {
        if (session.value !== s) return
        session.value = null
        lostAt.value = if (s.ended.value) 0L else s.positionMs.value
        s.close(leavePlaying = false)
        message.value = reason
        Handler(Looper.getMainLooper()).post { Toast.makeText(app, reason, Toast.LENGTH_LONG).show() }
    }

    /** The phone's own address on the network that reaches [host] (no packet is sent). */
    private fun localAddressFor(host: String): String? = runCatching {
        DatagramSocket().use { s ->
            s.connect(InetAddress.getByName(host), Ssdp.PORT)
            (s.localAddress as? Inet4Address)?.takeIf { !it.isAnyLocalAddress && !it.isLoopbackAddress }?.hostAddress
        }
    }.getOrNull()
}
