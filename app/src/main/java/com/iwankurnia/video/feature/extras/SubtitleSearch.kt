package com.iwankurnia.video.feature.extras

import android.content.Context
import android.net.Uri
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.player.SubtitleFinder
import com.iwankurnia.video.core.player.SubtitleHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Keyless subtitle search on Podnapisi ([Podnapisi] has the API). Only the search text and the
 * language leave the phone; nothing about the video itself. Off when Settings says so.
 */
class PodnapisiFinder(context: Context) : SubtitleFinder {
    private val app = context.applicationContext

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** Language code of each hit, so [fetch] can name the file "<video>.<lang>.srt". */
    private val languages = HashMap<String, String>()

    override suspend fun search(query: String, language: String, durationMs: Long): List<SubtitleHit> = withContext(Dispatchers.IO) {
        if (query.isBlank() || !SettingsStore.get(app).subtitlesOnline) return@withContext emptyList()
        val req = Request.Builder()
            .url(Podnapisi.searchUrl(query, language))
            .header("Accept", "application/json")
            .header("User-Agent", Playback.USER_AGENT)
            .build()
        val body = http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Podnapisi answered ${r.code}")
            r.body?.string().orEmpty()
        }
        val results = Podnapisi.parse(body)
        synchronized(languages) { results.forEach { languages[it.id] = it.language } }
        results.map { SubtitleHit(it.id, it.name, Podnapisi.languageName(it.language), it.detail, fitsLength = false) }
    }

    override suspend fun fetch(context: Context, hit: SubtitleHit, forItem: PlayItem): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(Podnapisi.downloadUrl(hit.id)).header("User-Agent", Playback.USER_AGENT).build()
        val bytes = http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Podnapisi answered ${r.code}")
            val b = r.body ?: throw IOException("Empty download")
            if (b.contentLength() > Podnapisi.MAX_BYTES) throw IOException("Too big for a subtitle")
            b.bytes()
        }
        val (ext, data) = Podnapisi.unzip(bytes) ?: throw IOException("No subtitle in the download")
        val lang = synchronized(languages) { languages[hit.id] }.orEmpty().ifBlank { "sub" }
        val file = target(forItem, lang, ext)
        file.parentFile?.mkdirs()
        file.writeBytes(data)
        Uri.fromFile(file).toString()
    }

    /**
     * Beside the video when it is a file we may write to ("Film.mkv" -> "Film.en.srt"), else in
     * Video's own storage (NAS, DLNA and MediaStore videos).
     */
    private fun target(item: PlayItem, lang: String, ext: String): File {
        val local = item.uri.takeIf { it.startsWith("file://") }?.let { Uri.parse(it).path }?.let(::File)
        val dir = local?.parentFile
        if (local != null && dir != null && dir.canWrite()) {
            return File(dir, "${local.nameWithoutExtension}.$lang.$ext")
        }
        return File(File(app.filesDir, "subtitles"), "${Podnapisi.sanitise(item.key)}.$lang.$ext")
    }
}
