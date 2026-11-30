package com.iwankurnia.video.feature.extras

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.Locale
import java.util.zip.ZipInputStream

/*
 * Podnapisi (podnapisi.net), keyless: the JSON search the site itself uses and its zip download.
 * Plain functions, no Android types, so the JVM tests can read recorded responses
 * (app/src/test/resources/podnapisi).
 *
 *   GET https://www.podnapisi.net/subtitles/search/advanced?keywords=<q>&language=<lang>
 *       Accept: application/json
 *   -> {"page":1,"all_pages":1,"per_page":..,"status":"ok","data":[{
 *        "id":"WMgp", "language":"en", "flags":["hearing_impaired","high_definition"],
 *        "fps":"23.976", "num_cds":2, "releases":[..], "custom_releases":[..],
 *        "stats":{"downloads":30073,..}, "url":"/en/subtitles/..", "download":"/en/subtitles/../download",
 *        "movie":{"title":"Man of Steel","year":2013,"type":"movie","episode_info":null|{"season":7,"episode":5}}}]}
 *   GET https://www.podnapisi.net/subtitles/<id>/download?container=zip -> a zip with one subtitle file
 *
 * The API gives no running time, so a result can't be matched to the video's length.
 */

/** One search result as Podnapisi describes it. */
data class PodnapisiResult(
    val id: String,
    val language: String,
    val releases: List<String>,
    val title: String,
    val year: Int?,
    val season: Int?,
    val episode: Int?,
    val downloads: Long,
    val fps: String?,
    val parts: Int,
    val hearingImpaired: Boolean,
) {
    /** The release name people know the file by, else "Title (2013)" / "Title S07E05". */
    val name: String
        get() {
            releases.firstOrNull()?.let { return it }
            val ep = if (season != null && episode != null) String.format(Locale.ROOT, " S%02dE%02d", season, episode) else ""
            val y = if (ep.isEmpty() && year != null && year > 0) " ($year)" else ""
            return title.ifBlank { "Subtitle $id" } + ep + y
        }

    /** "Hard of hearing · 884 downloads", "In 2 parts · 30,073 downloads". */
    val detail: String
        get() = listOfNotNull(
            "Hard of hearing".takeIf { hearingImpaired },
            "In $parts parts".takeIf { parts > 1 },
            downloadsText(downloads),
        ).joinToString(" · ")
}

object Podnapisi {
    const val BASE = "https://www.podnapisi.net/subtitles"
    /** A subtitle never needs more; anything bigger is not a subtitle. */
    const val MAX_BYTES = 8 * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun searchUrl(query: String, language: String): String =
        "$BASE/search/advanced?keywords=${enc(query.trim())}&language=${enc(language.trim().lowercase(Locale.ROOT))}"

    fun downloadUrl(id: String): String = "$BASE/${enc(id)}/download?container=zip"

    /** The results of one search page, most downloaded first, duplicates dropped. */
    fun parse(body: String): List<PodnapisiResult> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id") ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            val movie = o["movie"] as? JsonObject
            val episodeInfo = movie?.get("episode_info") as? JsonObject
            val releases = (o.strings("releases") + o.strings("custom_releases"))
                .map { it.trim().trimEnd(':').trim() }.filter { it.isNotEmpty() }.distinct()
            PodnapisiResult(
                id = id,
                language = o.str("language").orEmpty(),
                releases = releases,
                title = movie?.str("title").orEmpty(),
                year = movie?.int("year"),
                season = episodeInfo?.int("season"),
                episode = episodeInfo?.int("episode"),
                downloads = (o["stats"] as? JsonObject)?.long("downloads") ?: 0,
                fps = o.str("fps")?.takeIf { it.isNotBlank() },
                parts = o.int("num_cds") ?: 1,
                hearingImpaired = o.strings("flags").any { it == "hearing_impaired" },
            )
        }.sortedByDescending { it.downloads }
    }

    /** The subtitle file in a downloaded zip: (extension, bytes), or null when there is none. */
    fun unzip(bytes: ByteArray): Pair<String, ByteArray>? {
        if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) {
            // Not a zip: some mirrors send the file itself.
            return if (looksLikeSubtitle(bytes)) "srt" to bytes else null
        }
        val found = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                // Only the extension is used: the entry's path never becomes a file path here.
                val ext = entry.name.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext !in SUBTITLE_TYPES) continue
                val data = readCapped(zip) ?: continue
                found += ext to data
            }
        }
        return found.minByOrNull { SUBTITLE_TYPES.indexOf(it.first) }
    }

    private val SUBTITLE_TYPES = listOf("srt", "vtt", "ass", "ssa", "sub")

    private fun readCapped(input: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
        return out.toByteArray()
    }

    private fun looksLikeSubtitle(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 400), Charsets.UTF_8)
        return head.contains("-->") || head.startsWith("WEBVTT")
    }

    /** "Bahasa Indonesia", "English": the language chip and result words. */
    fun languageName(code: String): String = when (code.lowercase(Locale.ROOT)) {
        "id", "in" -> "Bahasa Indonesia"
        "ms" -> "Malay"
        "" -> ""
        else -> Locale.forLanguageTag(code).getDisplayLanguage(Locale.UK).ifBlank { code }
    }

    /** A file-name-safe version of a resume key ("nas:home/Films/A b.mkv" -> "nas_home_Films_A_b.mkv"). */
    fun sanitise(key: String): String {
        val s = key.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.')
        if (s.length <= 100) return s.ifEmpty { "video" }
        return s.take(80) + "_" + Integer.toHexString(key.hashCode())
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
    private fun JsonObject.strings(k: String): List<String> =
        (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
}

/** "1 download", "2,310 downloads". */
fun downloadsText(n: Long): String = if (n == 1L) "1 download" else String.format(Locale.UK, "%,d downloads", n)
