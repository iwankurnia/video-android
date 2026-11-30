package com.iwankurnia.video.feature.network.downloads

import android.app.ForegroundServiceStartNotAllowedException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.SourceKind
import com.iwankurnia.video.core.player.Downloads
import com.iwankurnia.video.feature.network.DownloadService
import com.iwankurnia.video.feature.network.nas.NasPaths
import com.iwankurnia.video.feature.network.nas.NasUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** One row of the downloads table. */
data class DownloadRow(
    val key: String,
    val item: PlayItem,
    val state: DlState,
    val bytes: Long,
    val total: Long,
    val error: String?,
    val localPath: String?,
    val subtitlePaths: List<String>,
    val createdAt: Long,
)

/** The network track's own small database (kept apart from the shared video.db). */
private class DownloadDb(context: Context) : SQLiteOpenHelper(context, "network-downloads.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE downloads(
                key TEXT PRIMARY KEY,
                item TEXT NOT NULL,
                state TEXT NOT NULL,
                bytes INTEGER NOT NULL DEFAULT 0,
                total INTEGER NOT NULL DEFAULT 0,
                error TEXT,
                local_path TEXT,
                subs TEXT,
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0
            )""",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}

/**
 * Copies of NAS and DLNA videos kept on the phone for offline play (`Hooks.downloads`), in the
 * app's own Movies folder (removed with the app), subtitles beside them. The table is the record;
 * in-memory maps answer the player, the lists and the DataSource without a query.
 */
object VideoDownloads : Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private lateinit var helper: DownloadDb
    private val db: SQLiteDatabase get() = helper.writableDatabase

    private val byKey = ConcurrentHashMap<String, File>()
    private val byUri = ConcurrentHashMap<String, File>()
    /** key -> (state, bytes, total): a mirror of the table for [progress]. */
    private val states = ConcurrentHashMap<String, Triple<DlState, Long, Long>>()

    /** Bumped on every change; the Downloaded page re-reads on it. */
    val ticks = MutableStateFlow(0L)

    /** Live bytes of the video transferring now (key -> bytes) and its speed in bytes a second. */
    val live = MutableStateFlow<Map<String, Long>>(emptyMap())
    val speed = MutableStateFlow(0.0)

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    override val progress: StateFlow<Map<String, Float>> = _progress

    /** "Waiting for Wi-Fi" and the like, while queued videos can't start. */
    val waiting = MutableStateFlow<String?>(null)

    /** Videos the user paused or cancelled while they were transferring: the service stops them. */
    internal val stopRequests: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun dir(context: Context): File =
        (context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(context.filesDir, "Movies")).also { it.mkdirs() }

    /** Loads the index; a transfer cut off by the app stopping goes back in the queue. */
    fun init(context: Context) {
        helper = DownloadDb(context.applicationContext)
        db.execSQL("UPDATE downloads SET state = 'QUEUED' WHERE state = 'RUNNING'")
        val keep = HashSet<String>()
        rows().forEach { r ->
            states[r.key] = Triple(r.state, r.bytes, r.total)
            if (r.state == DlState.DONE) {
                val f = r.localPath?.let(::File)
                if (f != null && f.isFile) {
                    byKey[r.key] = f
                    byUri[r.item.uri] = f
                    mapSubtitles(r, f)
                }
            }
            r.localPath?.let { keep += File(it).name }
            r.subtitlePaths.forEach { keep += File(it).name }
            val stem = DownloadMachine.hash(r.key)
            keep += stem
        }
        // Copies whose row went: nothing points at them any more.
        dir(context).listFiles()?.forEach { f -> if (f.name !in keep && f.name.substringBefore('.') !in keep) f.delete() }
        publish()
    }

    private fun publish() {
        val running = live.value
        _progress.value = buildMap {
            states.forEach { (k, s) ->
                DownloadMachine.progressOf(s.first, running[k] ?: s.second, s.third)?.let { put(k, it) }
            }
        }
        ticks.value = ticks.value + 1
    }

    // ---- Hooks.downloads ----

    override fun canDownload(item: PlayItem): Boolean =
        !item.isLive && when (item.source) {
            SourceKind.NAS -> NasUri.isNas(item.uri)
            SourceKind.DLNA -> item.uri.startsWith("http://", true) || item.uri.startsWith("https://", true)
            // A downloaded item whose copy was removed (from Continue watching, say) can come back.
            SourceKind.DOWNLOAD -> localCopy(item.key) == null &&
                (NasUri.isNas(item.uri) || item.uri.startsWith("http://", true) || item.uri.startsWith("https://", true))
            else -> false
        }

    override fun enqueue(context: Context, items: List<PlayItem>) {
        val app = context.applicationContext
        scope.launch {
            val ok = items.filter(::canDownload).distinctBy { it.key }
            synchronized(this@VideoDownloads) {
                db.beginTransaction()
                try {
                    ok.forEach { item ->
                        stopRequests -= item.key
                        apply(item.key, DlEvent.ENQUEUE, notify = false) {
                            put("item", json.encodeToString(PlayItem.serializer(), item))
                            if (item.sizeBytes > 0) put("total", item.sizeBytes)
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            publish()
            if (ok.isNotEmpty()) kick(app)
        }
    }

    override fun localCopy(key: String): String? = byKey[key]?.takeIf { it.isFile }?.let { Uri.fromFile(it).toString() }

    /** The copy of whatever streams from [uri] (a nas:// or DLNA http address), for the DataSource. */
    fun fileForUri(uri: String): File? = byUri[uri]?.takeIf { it.isFile }

    // ---- state ----

    fun state(key: String): DlState? = states[key]?.first

    /** Applies [event] to one row through the [DownloadMachine]. */
    @Synchronized
    fun apply(key: String, event: DlEvent, notify: Boolean = true, change: ContentValues.() -> Unit = {}): DlState? {
        val now = rowState(key)
        val next = DownloadMachine.next(now, event)
        if (next == null) {
            db.delete("downloads", "key = ?", arrayOf(key))
            states.remove(key)
        } else {
            val t = System.currentTimeMillis()
            val v = ContentValues().apply {
                put("state", next.name)
                put("updated_at", t)
                if (next != DlState.FAILED) putNull("error")
                change()
            }
            if (now == null) {
                if (!v.containsKey("item")) return null
                v.put("key", key)
                v.put("created_at", t)
                db.insert("downloads", null, v)
            } else {
                db.update("downloads", v, "key = ?", arrayOf(key))
            }
            val old = states[key]
            states[key] = Triple(next, v.getAsLong("bytes") ?: old?.second ?: 0L, v.getAsLong("total") ?: old?.third ?: 0L)
        }
        if (notify) publish()
        return next
    }

    private fun rowState(key: String): DlState? =
        db.rawQuery("SELECT state FROM downloads WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) runCatching { DlState.valueOf(c.getString(0)) }.getOrNull() else null
        }

    fun pause(keys: Collection<String>) = scope.launch {
        keys.forEach { k ->
            stopRequests += k
            apply(k, DlEvent.PAUSE)
        }
    }

    fun resume(context: Context, keys: Collection<String>) {
        val app = context.applicationContext
        scope.launch {
            keys.forEach {
                // A pause that never reached a transfer must not stop the next one.
                stopRequests -= it
                apply(it, DlEvent.RESUME)
            }
            kick(app)
        }
    }

    /** Cancels transfers and removes finished copies (subtitles too); the NAS keeps its own. */
    fun remove(context: Context, keys: Collection<String>) {
        val app = context.applicationContext
        scope.launch {
            val dir = dir(app)
            keys.forEach { k ->
                stopRequests += k
                val r = row(k)
                byKey.remove(k)
                r?.let { byUri.remove(it.item.uri); it.item.subtitleUris.forEach { u -> byUri.remove(u) } }
                val stem = DownloadMachine.hash(k)
                dir.listFiles { f -> f.name.substringBefore('.') == stem }?.forEach { it.delete() }
                live.value = live.value - k
                apply(k, DlEvent.REMOVE)
            }
        }
    }

    // ---- used by the service ----

    /**
     * The network turned metered with "Only on Wi-Fi" on: the copy running now stops (its part
     * file kept) and goes back in the queue, shown as "Waiting for Wi-Fi".
     */
    fun waitForWifi() {
        rows().filter { it.state == DlState.RUNNING }.forEach { r ->
            stopRequests += r.key
            apply(r.key, DlEvent.INTERRUPT)
        }
        waiting.value = DownloadPolicy.label(DownloadPolicy.Verdict.WAIT_FOR_WIFI)
    }

    fun nextQueued(): DownloadRow? = query("state = 'QUEUED'", null, "updated_at, created_at LIMIT 1").firstOrNull()

    fun queuedCount(): Int =
        db.rawQuery("SELECT COUNT(*) FROM downloads WHERE state IN ('QUEUED', 'RUNNING')", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun saveBytes(key: String, bytes: Long) {
        db.execSQL("UPDATE downloads SET bytes = ? WHERE key = ?", arrayOf<Any>(bytes, key))
        states[key]?.let { states[key] = Triple(it.first, bytes, it.third) }
    }

    fun setLive(key: String, bytes: Long?) {
        live.value = if (bytes == null) live.value - key else live.value + (key to bytes)
        publish()
    }

    fun finished(row: DownloadRow, file: File, subtitles: List<File>) {
        val state = apply(row.key, DlEvent.COMPLETE, notify = false) {
            put("local_path", file.absolutePath)
            put("subs", subtitles.joinToString("\n") { it.absolutePath })
            put("bytes", file.length())
            put("total", file.length())
        }
        live.value = live.value - row.key
        if (state != DlState.DONE) {
            // Removed while the last bytes came in.
            file.delete()
            subtitles.forEach { it.delete() }
            publish()
            return
        }
        byKey[row.key] = file
        byUri[row.item.uri] = file
        mapSubtitles(row, file)
        publish()
    }

    /**
     * Starts the service when something is queued. Android 12+ only lets an app start a foreground
     * service while it is in the foreground, so in the background the queue waits: it carries on
     * the next time Video is open (NetworkModule kicks on every return to the foreground).
     */
    fun kick(context: Context) {
        if (!inForeground()) return
        if (queuedCount() == 0) return
        try {
            context.startForegroundService(Intent(context, DownloadService::class.java))
        } catch (e: ForegroundServiceStartNotAllowedException) {
            // Went to the background in between: the queue waits for the next start.
        } catch (e: Exception) {
            // The rows stay queued.
        }
    }

    private fun inForeground(): Boolean =
        runCatching { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }.getOrDefault(false)

    // ---- read by the screens ----

    fun row(key: String): DownloadRow? = query("key = ?", arrayOf(key), null).firstOrNull()

    fun rows(): List<DownloadRow> = query(null, null, "created_at")

    private fun query(where: String?, args: Array<String>?, order: String?): List<DownloadRow> =
        db.query("downloads", arrayOf("key", "item", "state", "bytes", "total", "error", "local_path", "subs", "created_at"), where, args, null, null, order).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val item = runCatching { json.decodeFromString(PlayItem.serializer(), c.getString(1)) }.getOrNull() ?: continue
                    add(
                        DownloadRow(
                            key = c.getString(0), item = item,
                            state = runCatching { DlState.valueOf(c.getString(2)) }.getOrDefault(DlState.QUEUED),
                            bytes = c.getLong(3), total = c.getLong(4), error = c.getString(5), localPath = c.getString(6),
                            subtitlePaths = c.getString(7)?.split('\n')?.filter { it.isNotBlank() }.orEmpty(),
                            createdAt = c.getLong(8),
                        ),
                    )
                }
            }
        }

    /**
     * The finished copy as something to play: the ORIGINAL key (so resume and "watched" are shared
     * with the streamed copy) and the ORIGINAL nas:// or DLNA addresses for the video and its
     * subtitles. The player's DataSource reads the local copies while they are there
     * ([fileForUri]); once the download is removed the same item (in Continue watching, say)
     * streams again instead of pointing at a deleted file.
     */
    fun playable(row: DownloadRow): PlayItem {
        val file = row.localPath?.let(::File)
        return row.item.copy(
            source = SourceKind.DOWNLOAD,
            subtitle = "Downloaded · ${sourceName(row.item)}",
            sizeBytes = file?.takeIf { it.isFile }?.length() ?: row.item.sizeBytes,
        )
    }

    /** Routes the item's subtitle addresses to the copies saved beside [video] (same names as DownloadService gives them). */
    private fun mapSubtitles(row: DownloadRow, video: File) {
        val videoName = NasUri.parse(row.item.uri)?.second?.let(NasPaths::name) ?: row.item.uri
        row.item.subtitleUris.forEachIndexed { i, uri ->
            val subName = NasUri.parse(uri)?.second?.let(NasPaths::name) ?: uri.substringAfterLast('/').substringBefore('?')
            val f = File(video.parentFile, DownloadMachine.subtitleFileName(video.name, videoName, subName, i))
            if (f.isFile) byUri[uri] = f
        }
    }

    /** "Home NAS" or "Living room NAS (DLNA)": the first part of the item's folder label. */
    fun sourceName(item: PlayItem): String = item.folderLabel.substringBefore(" · ").ifBlank { item.subtitle.removePrefix("Streaming from ").removePrefix("From ") }

    /** Bytes the finished copies take, and the free space where they live. */
    fun storage(context: Context): Pair<Long, Long> {
        val used = db.rawQuery("SELECT COALESCE(SUM(total), 0) FROM downloads WHERE state = 'DONE'", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        val free = runCatching { StatFs(dir(context).path).availableBytes }.getOrDefault(0L)
        return used to free
    }

    /** (finished count, their bytes) for the Network page's Downloaded row. */
    fun summary(): Pair<Int, Long> =
        db.rawQuery("SELECT COUNT(*), COALESCE(SUM(total), 0) FROM downloads WHERE state = 'DONE'", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) to c.getLong(1) else 0 to 0L
        }
}
