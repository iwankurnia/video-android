package com.iwankurnia.video.feature.network.nas

import android.content.Context
import android.util.Xml
import com.iwankurnia.video.feature.network.NetworkPrefs
import com.iwankurnia.video.feature.network.shares.SharesStatus
import com.iwankurnia.video.feature.network.shares.FilesShares
import com.iwankurnia.video.core.player.Playback
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One live [NasClient] per share, made on demand from Files' current list. A share edited in Files
 * gets a new client; the old one is retired and closed once nothing uses it. Idle connections close
 * after a minute.
 */
object NasClients {
    private val live = ConcurrentHashMap<String, NasClient>()
    private val retired = ConcurrentHashMap.newKeySet<NasClient>()
    @Volatile private var app: Context? = null

    /** The app's one OkHttp client (WebDAV, DLNA servers, downloads, album art), User-Agent set. */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request()
                chain.proceed(if (req.header("User-Agent") == null) req.newBuilder().header("User-Agent", Playback.USER_AGENT).build() else req)
            }
            .build()
    }

    private val reaper by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "nas-idle").apply { isDaemon = true } }.also {
            it.scheduleWithFixedDelay(::sweep, 15, 15, TimeUnit.SECONDS)
        }
    }

    fun init(context: Context) {
        app = context.applicationContext
        reaper
    }

    /** The client for share [id]. Throws a worded error when the share isn't available. */
    fun get(id: String): NasClient {
        // Right after start the list may not be read yet (a video resumed from Continue watching).
        val ctx = app
        if (ctx != null && FilesShares.status.value is SharesStatus.Loading) {
            runCatching { kotlinx.coroutines.runBlocking { FilesShares.refresh(ctx) } }
        }
        val share = FilesShares.find(id) ?: run {
            live.remove(id)?.let(::retire)
            val name = app?.let { NetworkPrefs.name(it, id) } ?: "That network share"
            throw NasException("$name isn't available from Files at the moment.")
        }
        synchronized(this) {
            val current = live[id]
            if (current != null && current.share.connectionKey() == share.connectionKey()) return current
            current?.let(::retire)
            return create(share).also { live[id] = it }
        }
    }

    /** (client, path) for a `nas://` uri. */
    fun resolve(uri: String): Pair<NasClient, String> {
        val (id, path) = NasUri.parse(uri) ?: throw IOException("Not a network share address: $uri")
        return get(id) to path
    }

    private fun create(share: NasShare): NasClient = when (share.protocol) {
        NasProtocol.SMB -> SmbClient(share)
        NasProtocol.SFTP -> SftpClient(
            share,
            ownPin = { app?.let { NetworkPrefs.hostKey(it, share.id) } },
            learnPin = { fp -> app?.let { NetworkPrefs.setHostKey(it, share.id, fp) } },
        )
        NasProtocol.WEBDAV -> WebDavClient(share, http) { Xml.newPullParser() }
    }

    /** Drops shares that left Files' list. */
    fun prune(ids: Set<String>) {
        live.keys.filter { it !in ids }.forEach { id -> live.remove(id)?.let(::retire) }
    }

    private fun retire(c: NasClient) {
        c.retire()
        retired += c
    }

    private fun sweep() {
        val now = System.currentTimeMillis()
        live.values.forEach { runCatching { it.closeIfIdle(now) } }
        retired.toList().forEach { c ->
            runCatching { c.closeIfIdle(now) }
            if (!c.isConnected) retired -= c
        }
    }
}
