package com.iwankurnia.video.feature.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.iwankurnia.video.MainActivity
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.feature.network.browse.VideoFiles
import com.iwankurnia.video.feature.network.downloads.DlEvent
import com.iwankurnia.video.feature.network.downloads.DlState
import com.iwankurnia.video.feature.network.downloads.DownloadMachine
import com.iwankurnia.video.feature.network.downloads.DownloadPolicy
import com.iwankurnia.video.feature.network.downloads.DownloadRow
import com.iwankurnia.video.feature.network.downloads.NetworkWatch
import com.iwankurnia.video.feature.network.downloads.VideoDownloads
import com.iwankurnia.video.feature.network.nas.NasClients
import com.iwankurnia.video.feature.network.nas.NasPaths
import com.iwankurnia.video.feature.network.nas.NasUri
import com.iwankurnia.video.feature.network.shares.FilesShares
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Copies NAS and DLNA videos to the phone for offline play, one at a time, in the foreground with a
 * progress notification. Transfers carry on where a part file left off (positioned reads on SMB and
 * SFTP, an HTTP range on WebDAV and DLNA); subtitles beside a video come along. With "Only on
 * Wi-Fi" on it stops on a metered network and starts again when Wi-Fi is back.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    @Volatile private var current: DownloadRow? = null

    /** Android stopped the dataSync time allowance: the loop takes no new video. */
    @Volatile private var timedOut = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        val first = notification("Video", "Getting ready to download", 0, 0)
        runCatching { startForeground(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) }
            .onFailure {
                stopSelf()
                return START_NOT_STICKY
            }
        if (intent?.action == ACTION_PAUSE_ALL) {
            scope.launch {
                val keys = VideoDownloads.rows().filter { it.state == DlState.QUEUED || it.state == DlState.RUNNING }.map { it.key }
                VideoDownloads.pause(keys).join()
            }
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_NOT_STICKY
    }

    private suspend fun run() {
        try {
            if (FilesShares.current().isEmpty()) runCatching { FilesShares.refresh(this) }
            while (!timedOut) {
                val net = NetworkWatch.now(this)
                val wifiOnly = SettingsStore.get(this).downloadsWifiOnly
                val verdict = DownloadPolicy.verdict(net.connected, net.metered, wifiOnly)
                if (verdict != DownloadPolicy.Verdict.GO) {
                    VideoDownloads.waiting.value = DownloadPolicy.label(verdict)
                    break
                }
                VideoDownloads.waiting.value = null
                val row = VideoDownloads.nextQueued() ?: break
                transfer(row, wifiOnly)
            }
        } finally {
            current = null
            VideoDownloads.speed.value = 0.0
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** A positioned source for one video: (length or -1, open at a position). */
    private interface Source : java.io.Closeable {
        val length: Long
        fun read(position: Long, buffer: ByteArray, len: Int): Int
    }

    private fun open(uri: String, knownSize: Long): Source {
        if (NasUri.isNas(uri)) {
            val (client, path) = NasClients.resolve(uri)
            val r = client.openRandom(path, knownSize.takeIf { it > 0 } ?: -1)
            return object : Source {
                override val length = r.length
                override fun read(position: Long, buffer: ByteArray, len: Int) = r.read(position, buffer, 0, len)
                override fun close() = r.close()
            }
        }
        return HttpSource(uri, knownSize)
    }

    /** Plain HTTP (DLNA servers): one ranged GET read forward; a server without ranges starts over. */
    private class HttpSource(private val url: String, knownSize: Long) : Source {
        private var stream: InputStream? = null
        private var response: okhttp3.Response? = null
        private var pos = -1L
        override var length: Long = knownSize.takeIf { it > 0 } ?: -1
            private set

        override fun read(position: Long, buffer: ByteArray, len: Int): Int {
            if (stream == null || position != pos) openAt(position)
            val n = stream!!.read(buffer, 0, len)
            if (n > 0) pos += n
            return n
        }

        private fun openAt(position: Long) {
            close()
            val req = Request.Builder().url(url).header("Accept-Encoding", "identity")
                .apply { if (position > 0) header("Range", "bytes=$position-") }.build()
            val resp = NasClients.http.newCall(req).execute()
            val body = resp.body
            if (body == null || (resp.code != 200 && resp.code != 206)) {
                resp.close()
                throw IOException("The media server said no (error ${resp.code}).")
            }
            val s = body.byteStream()
            if (resp.code == 206) {
                resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull()?.let { length = it }
                    ?: body.contentLength().takeIf { it > 0 }?.let { length = position + it }
            } else {
                body.contentLength().takeIf { it > 0 }?.let { length = it }
                var left = position
                val scratch = ByteArray(64 * 1024)
                while (left > 0) {
                    val r = s.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
                    if (r < 0) throw IOException("The file ended early.")
                    left -= r
                }
            }
            stream = s
            response = resp
            pos = position
        }

        override fun close() {
            runCatching { stream?.close() }
            runCatching { response?.close() }
            stream = null
            response = null
            pos = -1
        }
    }

    private fun transfer(row: DownloadRow, wifiOnly: Boolean) {
        val key = row.key
        val item = row.item
        // Paused or removed since nextQueued(): that wins, nothing is copied (and no copy is made
        // only to be deleted afterwards). A stop request is never cleared before this point.
        if (VideoDownloads.apply(key, DlEvent.START) != DlState.RUNNING) {
            VideoDownloads.stopRequests -= key
            return
        }
        current = row
        val dir = VideoDownloads.dir(this)
        val sourceName = NasUri.parse(item.uri)?.second?.let(NasPaths::name) ?: item.uri
        val name = DownloadMachine.fileName(key, sourceName, item.mime)
        val part = File(dir, "$name.part")
        val target = File(dir, name)
        val left = VideoDownloads.queuedCount()
        try {
            open(item.uri, item.sizeBytes).use { src ->
                var total = src.length
                val start = DownloadMachine.resumeFrom(if (part.isFile) part.length() else 0L, total)
                if (start == 0L) part.delete()
                FileOutputStream(part, start > 0).use { out ->
                    val buf = ByteArray(BUFFER)
                    var pos = start
                    var lastShown = 0L
                    var mark = System.currentTimeMillis() to pos
                    while (total < 0 || pos < total) {
                        if (key in VideoDownloads.stopRequests) {
                            VideoDownloads.stopRequests -= key
                            // Paused (its state already says so), removed, or timed out (already
                            // back in the queue): keep the part for a carry-on.
                            VideoDownloads.saveBytes(key, pos)
                            VideoDownloads.setLive(key, null)
                            return
                        }
                        val want = if (total > 0) minOf(BUFFER.toLong(), total - pos).toInt() else BUFFER
                        val n = src.read(pos, buf, want)
                        if (n < 0) {
                            if (total < 0) break
                            throw IOException("${item.title} ended early on the server.")
                        }
                        out.write(buf, 0, n)
                        pos += n
                        if (total < 0 && src.length > 0) {
                            total = src.length
                            VideoDownloads.apply(key, DlEvent.START) { put("total", total) }
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastShown > 500) {
                            lastShown = now
                            val dt = now - mark.first
                            if (dt >= 2000) {
                                val rate = (pos - mark.second) * 1000.0 / dt
                                VideoDownloads.speed.value = if (VideoDownloads.speed.value <= 0) rate else VideoDownloads.speed.value * 0.6 + rate * 0.4
                                mark = now to pos
                            }
                            VideoDownloads.setLive(key, pos)
                            show(item.title, left, pos, total)
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("Couldn't save ${item.title} on the phone.")
                VideoDownloads.saveBytes(key, target.length())
                val subs = subtitles(row, target, sourceName)
                VideoDownloads.finished(row, target, subs)
            }
        } catch (e: Exception) {
            VideoDownloads.setLive(key, null)
            // Timed out: onTimeout already put it back in the queue.
            if (timedOut) return
            val bytes = if (part.isFile) part.length() else 0L
            // The network went away or turned metered with "Only on Wi-Fi": back in the queue,
            // waiting, not failed.
            val net = NetworkWatch.now(this)
            val verdict = DownloadPolicy.verdict(net.connected, net.metered, wifiOnly)
            if (verdict != DownloadPolicy.Verdict.GO) {
                VideoDownloads.apply(key, DlEvent.INTERRUPT) { put("bytes", bytes) }
                VideoDownloads.waiting.value = DownloadPolicy.label(verdict)
            } else {
                val message = com.iwankurnia.video.core.ui.plainError(e, "Couldn't download ${item.title}.")
                VideoDownloads.apply(key, DlEvent.FAIL) {
                    put("error", message)
                    put("bytes", bytes)
                }
            }
        } finally {
            // This transfer is over: a stop asked for it was honoured or no longer matters, and
            // must not stop the next run of the same video.
            VideoDownloads.stopRequests -= key
        }
    }

    /** The video's subtitles, copied beside it; one that fails is left out, never the video. */
    private fun subtitles(row: DownloadRow, video: File, videoName: String): List<File> =
        row.item.subtitleUris.mapIndexedNotNull { i, uri ->
            runCatching {
                val subName = NasUri.parse(uri)?.second?.let(NasPaths::name) ?: uri.substringAfterLast('/').substringBefore('?')
                val file = File(video.parentFile, DownloadMachine.subtitleFileName(video.name, videoName, subName, i))
                open(uri, -1).use { src ->
                    FileOutputStream(file).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var pos = 0L
                        while (pos < MAX_SUBTITLE) {
                            val n = src.read(pos, buf, buf.size)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            pos += n
                            if (src.length in 1..pos) break
                        }
                    }
                }
                file.takeIf { it.length() > 0 && VideoFiles.isSubtitle(it.name) }
            }.getOrNull()
        }

    private fun show(title: String, left: Int, bytes: Long, total: Long) {
        val text = if (left > 1) "$left videos to go" else "Last video"
        val pct = if (total > 0) ((bytes * 100) / total).toInt() else 0
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification("Downloading $title", text, pct, if (total > 0) 100 else 0))
    }

    private fun notification(title: String, text: String, progress: Int, max: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(max, progress, max == 0)
            .addAction(0, "Pause", pause)
            .build()
    }

    /**
     * Android 15+ gives dataSync services about six hours a day. When that runs out the video being
     * copied goes back in the queue (its part file kept) and the service stops at once.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut = true
        current?.let { row ->
            VideoDownloads.stopRequests += row.key
            runCatching {
                val part = VideoDownloads.dir(this).listFiles { f -> f.name.startsWith(DownloadMachine.hash(row.key)) && f.name.endsWith(".part") }?.firstOrNull()
                VideoDownloads.apply(row.key, DlEvent.INTERRUPT) { put("bytes", part?.length() ?: 0L) }
            }
            VideoDownloads.setLive(row.key, null)
        }
        loop?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "downloads"
        const val NOTIFICATION_ID = 5107
        const val ACTION_PAUSE_ALL = "com.iwankurnia.video.action.PAUSE_DOWNLOADS"
        private const val BUFFER = 256 * 1024
        private const val MAX_SUBTITLE = 8L * 1024 * 1024

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Videos being copied from your NAS and media servers"
                    setShowBadge(false)
                },
            )
        }
    }
}
