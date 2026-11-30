package com.iwankurnia.video.feature.network.dlna

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Xml
import com.iwankurnia.video.feature.network.nas.NasClients
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Media servers on this Wi-Fi: SSDP discovery (M-SEARCH for MediaServer:1, under a multicast
 * lock), their descriptions, and ContentDirectory browsing with paging. Only the screens start a
 * search, and only while "Find media servers" is on in Settings.
 */
object DlnaServers {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var searchJob: Job? = null

    private val _servers = MutableStateFlow<List<MediaServer>>(emptyList())
    val servers: StateFlow<List<MediaServer>> = _servers

    private val _looking = MutableStateFlow(false)
    val looking: StateFlow<Boolean> = _looking

    /** A calm line when the search can't run ("Connect to Wi-Fi…"), else null. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** Server UDN -> its video-ish top folders ("Videos, TV"), for the Network list. */
    private val _tops = MutableStateFlow<Map<String, String>>(emptyMap())
    val tops: StateFlow<Map<String, String>> = _tops

    /** "<udn>|<container id>" -> (parent id, title): the breadcrumbs of DLNA folders. */
    private val trail = ConcurrentHashMap<String, Pair<String, String>>()

    private val xml = "text/xml; charset=\"utf-8\"".toMediaType()

    fun onWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun find(udn: String): MediaServer? = _servers.value.firstOrNull { it.udn == udn }

    /** Sends M-SEARCH three times and collects answers for about four seconds. */
    fun search(context: Context) {
        if (searchJob?.isActive == true) return
        val app = context.applicationContext
        if (!onWifi(app)) {
            _message.value = "Connect to Wi-Fi to see media servers here."
            return
        }
        _message.value = null
        searchJob = scope.launch {
            _looking.value = true
            val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("video:ssdp")?.apply { setReferenceCounted(false) }
            val seen = HashSet<String>()
            val found = HashSet<String>()
            try {
                lock?.acquire()
                DatagramSocket(null).use { socket ->
                    socket.reuseAddress = true
                    socket.bind(InetSocketAddress(0))
                    socket.soTimeout = 400
                    val msgs = listOf(Ssdp.search(Ssdp.MEDIA_SERVER), Ssdp.search(Ssdp.CONTENT_DIRECTORY)).map { it.toByteArray(Charsets.US_ASCII) }
                    val group = InetAddress.getByName(Ssdp.ADDRESS)
                    val buf = ByteArray(4096)
                    val end = System.currentTimeMillis() + 4500
                    var sent = 0
                    var nextSend = 0L
                    while (System.currentTimeMillis() < end) {
                        if (sent < 3 && System.currentTimeMillis() >= nextSend) {
                            msgs.forEach { m -> runCatching { socket.send(DatagramPacket(m, m.size, group, Ssdp.PORT)) } }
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
                        launch {
                            describe(reply.location)?.let { s ->
                                synchronized(found) { found += s.udn }
                                add(s)
                                loadTops(s)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                _message.value = "Couldn't look on this Wi-Fi: ${com.iwankurnia.video.core.ui.plainError(e, "network error")}"
            } finally {
                runCatching { lock?.release() }
                // Give the last descriptions a moment, then forget servers that didn't answer.
                delay(1500)
                _servers.update { list -> list.filter { it.udn in synchronized(found) { found.toSet() } } }
                _looking.value = false
            }
        }
    }

    private fun add(s: MediaServer) {
        _servers.update { list -> (list.filterNot { it.udn == s.udn } + s).sortedBy { it.name.lowercase(Locale.ROOT) } }
    }

    private fun describe(location: String): MediaServer? = runCatching {
        val req = Request.Builder().url(location).build()
        NasClients.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            ServerDescription.parse(r.body?.string().orEmpty(), location)
        }
    }.getOrNull()

    private fun loadTops(s: MediaServer) {
        val names = runCatching { page(s, ContentDirectory.ROOT, 0, 20).first.containers.map { it.title } }.getOrNull() ?: return
        val video = names.filter { n -> VIDEO_WORDS.any { n.lowercase(Locale.ROOT).contains(it) } }
        if (video.isNotEmpty()) _tops.update { it + (s.udn to video.take(2).joinToString(", ")) }
    }

    private val VIDEO_WORDS = listOf("video", "film", "movie", "tv", "series", "show", "clip", "recording")

    /** The server with [udn], waiting up to [timeoutMs] for a search to find it (after a restart). */
    suspend fun await(context: Context, udn: String, timeoutMs: Long = 7000): MediaServer? {
        find(udn)?.let { return it }
        search(context)
        return withTimeoutOrNull(timeoutMs) { servers.first { list -> list.any { it.udn == udn } }.first { it.udn == udn } }
    }

    /** One Browse page: the result and the total the server reported (-1 = unknown). */
    private fun page(s: MediaServer, objectId: String, start: Int, count: Int = ContentDirectory.PAGE): Triple<DidlResult, Int, Int> {
        val body = ContentDirectory.browse(s.serviceType, objectId, start, count).toRequestBody(xml)
        val req = Request.Builder()
            .url(s.controlUrl)
            .post(body)
            .header("SOAPACTION", ContentDirectory.actionHeader(s.serviceType))
            .build()
        NasClients.http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            ContentDirectory.fault(text)?.let { throw IOException("${s.name} said: $it") }
            if (!r.isSuccessful) throw IOException("${s.name} couldn't list that folder (error ${r.code}).")
            val p = ContentDirectory.parseReply(text) ?: throw IOException("${s.name} sent something Video can't read.")
            val result = Didl.parse(p.didl) { Xml.newPullParser() }
            val returned = if (p.returned >= 0) p.returned else result.containers.size + result.items.size
            return Triple(result, returned, p.total)
        }
    }

    /** Every child of [objectId] (folders and items), page by page. Throws a worded IOException. */
    suspend fun browse(s: MediaServer, objectId: String): DidlResult = withContext(Dispatchers.IO) {
        val containers = mutableListOf<DidlContainer>()
        val items = mutableListOf<DidlItem>()
        var got = 0
        while (true) {
            val (r, returned, total) = try {
                page(s, objectId, got)
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException("Can't reach ${s.name}. Check that you're on the same Wi-Fi.", e)
            }
            containers += r.containers
            items += r.items
            got += returned
            if (!ContentDirectory.more(got, total, returned)) break
        }
        containers.forEach { c -> trail["${s.udn}|${c.id}"] = c.parentId to c.title }
        DidlResult(containers, items)
    }

    /** Breadcrumbs from the server's top to [objectId]: (id, title) pairs, the top first. */
    fun crumbs(udn: String, objectId: String, fallbackTitle: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var id = objectId
        var guard = 0
        while (id.isNotEmpty() && id != ContentDirectory.ROOT && guard++ < 30) {
            val (parent, title) = trail["$udn|$id"] ?: break
            out += id to title
            id = parent
        }
        if (out.isEmpty() && objectId.isNotEmpty() && objectId != ContentDirectory.ROOT) out += objectId to fallbackTitle
        return out.asReversed()
    }

    fun remember(udn: String, id: String, parent: String, title: String) {
        if (id.isNotEmpty()) trail.putIfAbsent("$udn|$id", parent to title)
    }
}
