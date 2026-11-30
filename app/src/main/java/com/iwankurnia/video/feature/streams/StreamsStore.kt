package com.iwankurnia.video.feature.streams

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.player.Playback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** The streams track's own SQLite file (lists, channels, favourites, the next 24 h of guide). */
private class StreamsDb(context: Context) : SQLiteOpenHelper(context, "streams.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE lists(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                kind TEXT NOT NULL,
                url TEXT NOT NULL DEFAULT '',
                guide_url TEXT NOT NULL DEFAULT '',
                list_guide_url TEXT NOT NULL DEFAULT '',
                refresh_daily INTEGER NOT NULL DEFAULT 1,
                added_at INTEGER NOT NULL DEFAULT 0,
                refreshed_at INTEGER NOT NULL DEFAULT 0,
                guide_at INTEGER NOT NULL DEFAULT 0,
                error TEXT NOT NULL DEFAULT ''
            )""",
        )
        db.execSQL(
            """CREATE TABLE channels(
                list_id INTEGER NOT NULL,
                pos INTEGER NOT NULL,
                ckey TEXT NOT NULL,
                name TEXT NOT NULL,
                url TEXT NOT NULL,
                logo TEXT NOT NULL DEFAULT '',
                grp TEXT NOT NULL DEFAULT '',
                number INTEGER,
                tvg_id TEXT NOT NULL DEFAULT '',
                tvg_name TEXT NOT NULL DEFAULT '',
                guide_id TEXT NOT NULL DEFAULT '',
                headers TEXT NOT NULL DEFAULT '',
                duration INTEGER NOT NULL DEFAULT -1,
                PRIMARY KEY(list_id, ckey)
            )""",
        )
        db.execSQL("CREATE INDEX channels_pos ON channels(list_id, pos)")
        db.execSQL("CREATE TABLE favourites(list_id INTEGER NOT NULL, ckey TEXT NOT NULL, added_at INTEGER NOT NULL, PRIMARY KEY(list_id, ckey))")
        db.execSQL("CREATE TABLE guide(list_id INTEGER NOT NULL, guide_id TEXT NOT NULL, start_ms INTEGER NOT NULL, stop_ms INTEGER NOT NULL, title TEXT NOT NULL)")
        db.execSQL("CREATE INDEX guide_lookup ON guide(list_id, guide_id, start_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 2: the #EXTINF duration, so films in a list are not taken for live channels. Lists
        // read before it count as live until they are refreshed.
        if (oldVersion < 2) db.execSQL("ALTER TABLE channels ADD COLUMN duration INTEGER NOT NULL DEFAULT -1")
    }
}

/**
 * Lists the user added, their channels and favourites, and the guide. All reads and writes are
 * blocking: call them off the main thread (the screens use Dispatchers.IO). [ticks] moves after
 * every change.
 */
object Streams {
    private lateinit var app: Context
    private lateinit var db: StreamsDb
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val headersJson = MapSerializer(String.serializer(), String.serializer())
    private val json = Json { ignoreUnknownKeys = true }
    private val locks = HashMap<Long, Mutex>()

    val ticks = MutableStateFlow(0L)

    /** Lists being read right now (the refresh button spins). */
    val refreshing: StateFlow<Set<Long>> get() = _refreshing
    private val _refreshing = MutableStateFlow<Set<Long>>(emptySet())

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true).followSslRedirects(true)
            .addInterceptor { chain ->
                val r = chain.request()
                chain.proceed(if (r.header("User-Agent") == null) r.newBuilder().header("User-Agent", Playback.USER_AGENT).build() else r)
            }
            .build()
    }

    fun init(context: Context) {
        if (::db.isInitialized) return
        app = context.applicationContext
        db = StreamsDb(app)
    }

    private fun tick() { ticks.value = ticks.value + 1 }

    // region reading

    fun lists(): List<StreamList> =
        db.readableDatabase.rawQuery(
            "SELECT l.id, l.name, l.kind, l.url, l.guide_url, l.list_guide_url, l.refresh_daily, l.added_at, l.refreshed_at, l.guide_at, l.error, " +
                "(SELECT COUNT(*) FROM channels c WHERE c.list_id = l.id) FROM lists l ORDER BY l.added_at, l.id",
            null,
        ).use { c -> buildList { while (c.moveToNext()) add(listFrom(c)) } }

    fun list(id: Long): StreamList? = lists().firstOrNull { it.id == id }

    private fun listFrom(c: Cursor) = StreamList(
        id = c.getLong(0), name = c.getString(1), kind = runCatching { ListKind.valueOf(c.getString(2)) }.getOrDefault(ListKind.LIST),
        url = c.getString(3), guideUrl = c.getString(4), listGuideUrl = c.getString(5), refreshDaily = c.getInt(6) == 1,
        addedAt = c.getLong(7), refreshedAt = c.getLong(8), guideAt = c.getLong(9), error = c.getString(10), count = c.getInt(11),
    )

    private const val CH_COLS = "list_id, pos, ckey, name, url, logo, grp, number, tvg_id, tvg_name, guide_id, headers, duration"

    private fun channelFrom(c: Cursor) = Channel(
        listId = c.getLong(0), pos = c.getInt(1), key = c.getString(2), name = c.getString(3), url = c.getString(4),
        logo = c.getString(5), group = c.getString(6), number = if (c.isNull(7)) null else c.getInt(7),
        tvgId = c.getString(8), tvgName = c.getString(9), guideId = c.getString(10),
        headers = c.getString(11).takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(headersJson, it) }.getOrNull() } ?: emptyMap(),
        durationSec = c.getInt(12),
    )

    fun channels(listId: Long): List<Channel> =
        db.readableDatabase.rawQuery("SELECT $CH_COLS FROM channels WHERE list_id = ? ORDER BY pos", arrayOf(listId.toString()))
            .use { c -> buildList { while (c.moveToNext()) add(channelFrom(c)) } }

    /** Favourite channels across every list, in the order they were added. */
    fun favourites(): List<Channel> =
        db.readableDatabase.rawQuery(
            "SELECT ${CH_COLS.split(", ").joinToString(", ") { "c.$it" }} FROM favourites f JOIN channels c ON c.list_id = f.list_id AND c.ckey = f.ckey ORDER BY f.added_at",
            null,
        ).use { c -> buildList { while (c.moveToNext()) add(channelFrom(c)) } }

    fun setFavourite(ch: Channel, on: Boolean) {
        val w = db.writableDatabase
        if (on) {
            w.insertWithOnConflict(
                "favourites", null,
                ContentValues().apply { put("list_id", ch.listId); put("ckey", ch.key); put("added_at", System.currentTimeMillis()) },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
        } else {
            w.delete("favourites", "list_id = ? AND ckey = ?", arrayOf(ch.listId.toString(), ch.key))
        }
        tick()
    }

    /** What is on now on every guided channel of [listIds], by "listId/guideId". */
    fun nowOn(listIds: Collection<Long>, now: Long): Map<String, NowOn> {
        if (listIds.isEmpty()) return emptyMap()
        val marks = listIds.joinToString(",") { "?" }
        val out = HashMap<String, NowOn>()
        db.readableDatabase.rawQuery(
            "SELECT list_id, guide_id, title, stop_ms FROM guide WHERE list_id IN ($marks) AND start_ms <= ? AND stop_ms > ?",
            (listIds.map { it.toString() } + now.toString() + now.toString()).toTypedArray(),
        ).use { c -> while (c.moveToNext()) out["${c.getLong(0)}/${c.getString(1)}"] = NowOn(c.getString(2), c.getLong(3)) }
        return out
    }

    fun nowFor(ch: Channel, map: Map<String, NowOn>): NowOn? = if (ch.guideId.isEmpty()) null else map["${ch.listId}/${ch.guideId}"]

    /** Channels whose name holds [query], for Search: PlayItems with folderLabel "List · Group". */
    fun search(query: String, limit: Int = 50): List<PlayItem> {
        val q = query.trim()
        if (q.isEmpty() || !::db.isInitialized) return emptyList()
        val chans = db.readableDatabase.rawQuery(
            "SELECT $CH_COLS FROM channels WHERE name LIKE ? ESCAPE '\\' ORDER BY list_id, pos LIMIT $limit",
            arrayOf("%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"),
        ).use { c -> buildList { while (c.moveToNext()) add(channelFrom(c)) } }
        return playItems(chans)
    }

    /** PlayItems for [chans] with each list's name and what is on now. */
    fun playItems(chans: List<Channel>, now: Long = System.currentTimeMillis()): List<PlayItem> {
        val names = lists().associate { it.id to it.name }
        val on = nowOn(chans.map { it.listId }.toSet(), now)
        return ChannelItems.toPlayItems(chans, names) { nowFor(it, on)?.title }
    }

    // endregion

    // region adding and changing

    /** Adds an M3U list by its link: read now, so a bad link is reported before anything is saved. */
    suspend fun addList(name: String, url: String, guide: String, refreshDaily: Boolean): Long = withContext(Dispatchers.IO) {
        val text = fetchText(url.trim())
        val playlist = M3uParser.parse(text, url.trim())
        val entries = entriesOrSingle(playlist, url.trim(), name)
        val id = insertList(name, ListKind.LIST, url.trim(), guide, refreshDaily, playlist.guideUrls)
        replaceChannels(id, entries)
        scope.launch { refreshGuide(id) }
        id
    }

    /** Adds an M3U file from the phone: keeps the read permission and reads it again on refresh. */
    suspend fun addFile(uri: Uri, name: String, guide: String, refreshDaily: Boolean): Long = withContext(Dispatchers.IO) {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val playlist = M3uParser.parse(readFile(uri), null)
        if (playlist.entries.isEmpty()) throw ReadProblem("there are no channels in it")
        val id = insertList(name, ListKind.FILE, uri.toString(), guide, refreshDaily, playlist.guideUrls)
        replaceChannels(id, playlist.entries)
        scope.launch { refreshGuide(id) }
        id
    }

    /** Adds one link to "My links" (made on first use). Returns that list's id. */
    suspend fun addLink(name: String, url: String): Long = withContext(Dispatchers.IO) {
        val w = db.writableDatabase
        val listId = lists().firstOrNull { it.kind == ListKind.LINKS }?.id
            ?: insertList("My links", ListKind.LINKS, "", "", false, emptyList())
        val pos = w.rawQuery("SELECT COALESCE(MAX(pos), -1) + 1 FROM channels WHERE list_id = ?", arrayOf(listId.toString())).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        w.insert("channels", null, ContentValues().apply {
            put("list_id", listId); put("pos", pos); put("ckey", ChannelItems.LINK_KEY_PREFIX + System.currentTimeMillis())
            put("name", name); put("url", url.trim())
        })
        w.update("lists", ContentValues().apply { put("refreshed_at", System.currentTimeMillis()) }, "id = ?", arrayOf(listId.toString()))
        tick()
        listId
    }

    /** Removes one link from "My links" (and the list once it is empty). */
    fun removeLink(ch: Channel) {
        val w = db.writableDatabase
        w.delete("channels", "list_id = ? AND ckey = ?", arrayOf(ch.listId.toString(), ch.key))
        w.delete("favourites", "list_id = ? AND ckey = ?", arrayOf(ch.listId.toString(), ch.key))
        tick()
    }

    /**
     * Saves the edited list. A new link or file is read first (a bad one is reported and nothing
     * changes); a new guide link is read in the background.
     */
    suspend fun update(id: Long, name: String, url: String, guide: String, refreshDaily: Boolean, newFile: Uri? = null) = withContext(Dispatchers.IO) {
        val old = list(id) ?: return@withContext
        val v = ContentValues().apply {
            put("name", name); put("guide_url", guide.trim()); put("refresh_daily", if (refreshDaily) 1 else 0)
        }
        when (old.kind) {
            ListKind.LIST -> if (url.trim() != old.url) {
                val text = fetchText(url.trim())
                val playlist = M3uParser.parse(text, url.trim())
                replaceChannels(id, entriesOrSingle(playlist, url.trim(), name))
                v.put("url", url.trim()); v.put("list_guide_url", playlist.guideUrls.joinToString(","))
                v.put("refreshed_at", System.currentTimeMillis()); v.put("error", "")
            }
            ListKind.FILE -> if (newFile != null && newFile.toString() != old.url) {
                runCatching { app.contentResolver.takePersistableUriPermission(newFile, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val playlist = M3uParser.parse(readFile(newFile), null)
                if (playlist.entries.isEmpty()) throw ReadProblem("there are no channels in it")
                replaceChannels(id, playlist.entries)
                releaseFile(old.url)
                v.put("url", newFile.toString()); v.put("list_guide_url", playlist.guideUrls.joinToString(","))
                v.put("refreshed_at", System.currentTimeMillis()); v.put("error", "")
            }
            ListKind.LINKS -> Unit
        }
        db.writableDatabase.update("lists", v, "id = ?", arrayOf(id.toString()))
        tick()
        if (guide.trim() != old.guideUrl) {
            db.writableDatabase.update("lists", ContentValues().apply { put("guide_at", 0L) }, "id = ?", arrayOf(id.toString()))
            scope.launch { refreshGuide(id) }
        }
    }

    fun remove(id: Long) {
        val old = list(id)
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            val args = arrayOf(id.toString())
            w.delete("channels", "list_id = ?", args)
            w.delete("favourites", "list_id = ?", args)
            w.delete("guide", "list_id = ?", args)
            w.delete("lists", "id = ?", args)
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        if (old?.kind == ListKind.FILE) releaseFile(old.url)
        tick()
    }

    private fun releaseFile(uri: String) {
        runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun insertList(name: String, kind: ListKind, url: String, guide: String, refreshDaily: Boolean, listGuides: List<String>): Long {
        val now = System.currentTimeMillis()
        val id = db.writableDatabase.insert("lists", null, ContentValues().apply {
            put("name", name); put("kind", kind.name); put("url", url); put("guide_url", guide.trim())
            put("list_guide_url", listGuides.joinToString(",")); put("refresh_daily", if (refreshDaily) 1 else 0)
            put("added_at", now); put("refreshed_at", now)
        })
        tick()
        return id
    }

    /** An .m3u8 link that is itself a stream becomes a list of one. */
    private fun entriesOrSingle(p: M3uPlaylist, url: String, name: String): List<M3uEntry> = when {
        p.isHlsStream -> listOf(M3uEntry(name = name.ifBlank { M3uParser.nameFromUrl(url) }, url = url))
        p.entries.isEmpty() -> throw ReadProblem("there are no channels in it")
        else -> p.entries
    }

    /** Swaps the list's channels in one go; favourites follow their channel's key. */
    private fun replaceChannels(listId: Long, entries: List<M3uEntry>) {
        val keys = M3uParser.channelKeys(entries)
        val w = db.writableDatabase
        // Keep the guide matches already made, so "Now:" doesn't blink out until the guide is read again.
        val guideIds = HashMap<String, String>()
        w.rawQuery("SELECT ckey, guide_id FROM channels WHERE list_id = ?", arrayOf(listId.toString())).use { c ->
            while (c.moveToNext()) guideIds[c.getString(0)] = c.getString(1)
        }
        w.beginTransaction()
        try {
            w.delete("channels", "list_id = ?", arrayOf(listId.toString()))
            val st = w.compileStatement(
                "INSERT OR REPLACE INTO channels($CH_COLS) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            )
            entries.forEachIndexed { i, e ->
                st.clearBindings()
                st.bindLong(1, listId); st.bindLong(2, i.toLong()); st.bindString(3, keys[i]); st.bindString(4, e.name)
                st.bindString(5, e.url); st.bindString(6, e.logo); st.bindString(7, e.group)
                if (e.number != null) st.bindLong(8, e.number.toLong()) else st.bindNull(8)
                st.bindString(9, e.tvgId); st.bindString(10, e.tvgName); st.bindString(11, guideIds[keys[i]].orEmpty())
                st.bindString(12, if (e.headers.isEmpty()) "" else json.encodeToString(headersJson, e.headers))
                st.bindLong(13, e.durationSec.toLong())
                st.executeInsert()
            }
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        tick()
    }

    // endregion

    // region refreshing

    /** Reads again every list and guide that is due (Streams calls this when it opens). */
    fun refreshDue(now: Long = System.currentTimeMillis()) {
        scope.launch {
            for (l in lists()) {
                if (RefreshRules.listDue(l, now)) refresh(l.id)
                else if (RefreshRules.guideDue(l, now)) refreshGuide(l.id)
            }
        }
    }

    fun refreshInBackground(id: Long) { scope.launch { refresh(id) } }

    /** Reads the list again (and then its guide). A failure keeps the old channels and notes why. */
    suspend fun refresh(id: Long) {
        val mutex = synchronized(locks) { locks.getOrPut(id) { Mutex() } }
        if (mutex.isLocked) return
        mutex.withLock {
            _refreshing.value = _refreshing.value + id
            try {
                val l = list(id) ?: return
                if (l.kind != ListKind.LINKS) {
                    val result = runCatching {
                        val playlist = if (l.kind == ListKind.FILE) M3uParser.parse(readFile(Uri.parse(l.url)), null)
                        else M3uParser.parse(fetchText(l.url), l.url)
                        entriesOrSingle(playlist, l.url, l.name) to playlist.guideUrls
                    }
                    val v = ContentValues()
                    result.onSuccess { (entries, guides) ->
                        replaceChannels(id, entries)
                        v.put("refreshed_at", System.currentTimeMillis()); v.put("error", "")
                        v.put("list_guide_url", guides.joinToString(","))
                    }.onFailure { v.put("error", reason(it)) }
                    db.writableDatabase.update("lists", v, "id = ?", arrayOf(id.toString()))
                    tick()
                }
                refreshGuideLocked(id)
            } finally {
                _refreshing.value = _refreshing.value - id
            }
        }
    }

    private suspend fun refreshGuide(id: Long) {
        val mutex = synchronized(locks) { locks.getOrPut(id) { Mutex() } }
        mutex.withLock {
            _refreshing.value = _refreshing.value + id
            try { refreshGuideLocked(id) } finally { _refreshing.value = _refreshing.value - id }
        }
    }

    /** Reads the guide and matches it to the list's channels. Quietly does nothing when it can't. */
    private fun refreshGuideLocked(id: Long) {
        val l = list(id) ?: return
        val url = l.effectiveGuide
        if (url.isBlank()) return
        val chans = channels(id)
        if (chans.isEmpty()) return
        val wantedIds = chans.mapNotNull { it.tvgId.lowercase().ifBlank { null } }.toSet()
        val wantedNames = chans.flatMap { listOf(it.tvgName, it.name) }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val now = System.currentTimeMillis()
        val guide = runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                r.body!!.byteStream().use { Xmltv.parse(it, Xml.newPullParser(), now, wantedIds, wantedNames) }
            }
        }.getOrNull() ?: return
        val present = guide.programmes.mapTo(HashSet()) { it.channel }
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            w.delete("guide", "list_id = ?", arrayOf(id.toString()))
            val st = w.compileStatement("INSERT INTO guide(list_id, guide_id, start_ms, stop_ms, title) VALUES (?, ?, ?, ?, ?)")
            for (p in guide.programmes) {
                st.clearBindings()
                st.bindLong(1, id); st.bindString(2, p.channel); st.bindLong(3, p.startMs); st.bindLong(4, p.stopMs); st.bindString(5, p.title)
                st.executeInsert()
            }
            val up = w.compileStatement("UPDATE channels SET guide_id = ? WHERE list_id = ? AND ckey = ?")
            for (ch in chans) {
                val gid = GuideMatch.match(ch, present, guide.names)
                up.clearBindings(); up.bindString(1, gid); up.bindLong(2, id); up.bindString(3, ch.key)
                up.executeUpdateDelete()
            }
            w.update("lists", ContentValues().apply { put("guide_at", now) }, "id = ?", arrayOf(id.toString()))
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        tick()
    }

    // endregion

    // region reading lists

    class ReadProblem(message: String) : IOException(message)

    private const val MAX_LIST = 32L * 1024 * 1024

    /** The list's text, or a [ReadProblem] that says what went wrong in plain words. */
    fun fetchText(url: String): String {
        val request = runCatching { Request.Builder().url(url).build() }.getOrElse { throw ReadProblem("that isn't a link Video can open") }
        try {
            http.newCall(request).execute().use { r: Response ->
                if (!r.isSuccessful) throw ReadProblem("the server answered ${r.code}")
                val body = r.body ?: throw ReadProblem("the server sent nothing")
                if (body.contentLength() > MAX_LIST) throw ReadProblem("it is too big")
                return body.byteStream().use { readCapped(it) }
            }
        } catch (e: ReadProblem) {
            throw e
        } catch (e: UnknownHostException) {
            throw ReadProblem("can't find ${request.url.host}")
        } catch (e: SocketTimeoutException) {
            throw ReadProblem("the server took too long to answer")
        } catch (e: SSLException) {
            throw ReadProblem("the secure connection failed")
        } catch (e: IOException) {
            throw ReadProblem("can't reach ${request.url.host}")
        }
    }

    private fun readFile(uri: Uri): String = try {
        app.contentResolver.openInputStream(uri)?.use { readCapped(it) } ?: throw ReadProblem("the file is no longer there")
    } catch (e: ReadProblem) {
        throw e
    } catch (e: SecurityException) {
        throw ReadProblem("Video may no longer read that file; choose it again")
    } catch (e: Exception) {
        throw ReadProblem("the file is no longer there")
    }

    private fun readCapped(input: InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_LIST) throw ReadProblem("it is too big")
        }
        return out.toByteArray().decodeToString()
    }

    /** A plain reason for the "Couldn't read that list: …" line and the list's note. */
    fun reason(t: Throwable): String = (t as? ReadProblem)?.message ?: com.iwankurnia.video.core.ui.plainError(t, "something went wrong")

    /** The display name of a picked file ("free-news.m3u8"). */
    fun fileName(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    // endregion
}

/** How a channel finds its guide channel. Kept apart so it can be tested. */
object GuideMatch {
    /** tvg-id (any case), else a display name equal to tvg-name or the channel's name; empty when none. */
    fun match(ch: Channel, present: Set<String>, names: Map<String, String>): String {
        val id = ch.tvgId.trim().lowercase()
        if (id.isNotEmpty() && id in present) return id
        for (n in listOf(ch.tvgName, ch.name)) {
            val g = names[n.trim().lowercase()] ?: continue
            if (g in present) return g
        }
        return ""
    }
}
