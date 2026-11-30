package com.iwankurnia.video.core.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.ResumePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/**
 * The app's one shared SQLite database (plain SQL, no Room). Core owns the `positions` table
 * (resume points, Continue watching, watched marks). A feature track that needs its own tables adds
 * them with a version bump and an upgrade step here (additive only), or keeps its own database file
 * inside its package.
 */
class VideoDb private constructor(context: Context) : SQLiteOpenHelper(context, "video.db", null, VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE positions(
                key TEXT PRIMARY KEY,
                item TEXT NOT NULL,
                position_ms INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0,
                watched INTEGER NOT NULL DEFAULT 0
            )""",
        )
        db.execSQL("CREATE INDEX positions_updated ON positions(updated_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Upgrade steps go here, one `if (oldVersion < N)` block per version.
    }

    companion object {
        const val VERSION = 1
        @Volatile private var instance: VideoDb? = null
        fun get(context: Context): VideoDb =
            instance ?: synchronized(this) { instance ?: VideoDb(context.applicationContext).also { instance = it } }
    }
}

/**
 * Resume points. The player calls [save] every few seconds and on pause/close; Continue watching,
 * the widget and the progress bars on tiles read [continueWatching] / [forKeys].
 */
object Positions {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private lateinit var db: VideoDb
    private val version = MutableStateFlow(0L)

    fun init(context: Context) { db = VideoDb.get(context) }

    /** Ticks after every write; collect it (or [live]) to refresh a screen. */
    val changes: Flow<Long> get() = version

    fun <T> live(query: () -> T): Flow<T> = version.map { query() }.flowOn(Dispatchers.IO)

    /**
     * Saves where [item] stopped. Within the last 3 % (or 30 s of a long video) it counts as watched and leaves
     * Continue watching. Live streams are never saved.
     */
    fun save(item: PlayItem, positionMs: Long, durationMs: Long) {
        if (item.isLive) return
        val watched = isWatched(positionMs, durationMs)
        val v = ContentValues().apply {
            put("key", item.key)
            put("item", json.encodeToString(PlayItem.serializer(), item))
            put("position_ms", if (watched) 0L else positionMs)
            put("duration_ms", durationMs)
            put("updated_at", System.currentTimeMillis())
            put("watched", if (watched) 1 else 0)
        }
        db.writableDatabase.insertWithOnConflict("positions", null, v, SQLiteDatabase.CONFLICT_REPLACE)
        version.value++
    }

    fun setWatched(keys: Collection<String>, watched: Boolean) {
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            for (k in keys) {
                val v = ContentValues().apply { put("watched", if (watched) 1 else 0); put("position_ms", 0L) }
                if (w.update("positions", v, "key = ?", arrayOf(k)) == 0 && watched) {
                    // Never played here: remember the mark with a placeholder item.
                    v.put("key", k); v.put("item", json.encodeToString(PlayItem.serializer(), PlayItem(key = k, uri = "", title = "")))
                    v.put("updated_at", 0L)
                    w.insert("positions", null, v)
                }
            }
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        version.value++
    }

    fun forget(key: String) {
        db.writableDatabase.delete("positions", "key = ?", arrayOf(key))
        version.value++
    }

    fun get(key: String): ResumePoint? = query("key = ?", arrayOf(key), null).firstOrNull()

    /** Started, not finished, newest first. */
    fun continueWatching(limit: Int = 20): List<ResumePoint> =
        query("watched = 0 AND position_ms > 0", null, "updated_at DESC LIMIT $limit")

    fun forKeys(keys: Collection<String>): Map<String, ResumePoint> {
        if (keys.isEmpty()) return emptyMap()
        val out = HashMap<String, ResumePoint>()
        keys.chunked(500).forEach { chunk ->
            val marks = chunk.joinToString(",") { "?" }
            query("key IN ($marks)", chunk.toTypedArray(), null).forEach { out[it.key] = it }
        }
        return out
    }

    private fun query(where: String?, args: Array<String>?, order: String?): List<ResumePoint> {
        val out = ArrayList<ResumePoint>()
        db.readableDatabase.query("positions", null, where, args, null, null, order).use { c ->
            while (c.moveToNext()) {
                val item = runCatching { json.decodeFromString(PlayItem.serializer(), c.getString(1)) }.getOrNull() ?: continue
                out += ResumePoint(c.getString(0), item, c.getLong(2), c.getLong(3), c.getLong(4), c.getInt(5) == 1)
            }
        }
        return out
    }

    /**
     * At 97 % of a known length; a video longer than ten minutes also counts within its last
     * 30 seconds (end credits). A short clip is never "watched" just because it is short.
     */
    fun isWatched(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        if (positionMs >= durationMs * 0.97) return true
        return durationMs > LONG_VIDEO_MS && durationMs - positionMs <= 30_000
    }

    private const val LONG_VIDEO_MS = 10 * 60_000L
}
