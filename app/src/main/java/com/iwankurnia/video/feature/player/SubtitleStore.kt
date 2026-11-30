package com.iwankurnia.video.feature.player

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Where a subtitle file came from; drives the note under it in the Subtitles list. */
@Serializable
enum class SubOrigin { BESIDE, LOADED }

/** A subtitle FILE the player knows for one video (not a track inside the video). */
@Serializable
data class SubFile(val uri: String, val name: String, val origin: SubOrigin, val language: String? = null)

/**
 * The player's own small store: subtitle files loaded for a video (per item key),
 * and the sync offset the user set for it. SharedPreferences; a few rows per video watched.
 */
object SubtitleStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val listSer = ListSerializer(SubFile.serializer())
    @Volatile private var prefs: SharedPreferences? = null

    private fun p(context: Context): SharedPreferences =
        prefs ?: context.applicationContext.getSharedPreferences("player_subtitles", Context.MODE_PRIVATE).also { prefs = it }

    fun files(context: Context, key: String): List<SubFile> =
        p(context).getString("f:$key", null)?.let { runCatching { json.decodeFromString(listSer, it) }.getOrNull() }.orEmpty()

    fun add(context: Context, key: String, file: SubFile) {
        val list = files(context, key).filterNot { it.uri == file.uri } + file
        p(context).edit().putString("f:$key", json.encodeToString(listSer, list.takeLast(20))).apply()
    }

    fun offset(context: Context, key: String): Long = p(context).getLong("o:$key", 0L)

    fun setOffset(context: Context, key: String, ms: Long) {
        p(context).edit().apply { if (ms == 0L) remove("o:$key") else putLong("o:$key", ms) }.apply()
    }
}
