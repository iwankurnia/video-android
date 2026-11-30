package com.iwankurnia.video.feature.extras

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.player.Hooks
import com.iwankurnia.video.core.player.Playback
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.SecureRandom
import java.util.Base64

/**
 * Serves the video a TV plays, from the phone, on the Wi-Fi address only. Every path starts with
 * a random token made for this session, and only what was handed to [publish] is served:
 * `/<token>/v/<n>.<ext>` (the video) and `/<token>/s/<n>.<type>` (its subtitle). Byte ranges are
 * honoured so the TV can seek.
 *
 * Sources: the downloaded copy when there is one, content:// and file:// through the
 * ContentResolver, nas:// (and anything else the player reads) through [Playback.factory]'s
 * DataSource, opened at the asked-for byte so seeking on the TV never reads the file from the start.
 */
@UnstableApi
class CastServer(private val context: Context, private val address: String) : NanoHTTPD(address, 0) {
    private val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(18).also { SecureRandom().nextBytes(it) })
    private val published = LinkedHashMap<Int, Entry>()
    private var next = 1

    private class Entry(val uri: String, val mime: String, @Volatile var length: Long)

    data class Published(val url: String, val mime: String, val subtitleUrl: String?, val subtitleType: String)

    /**
     * The URLs of [item] (and its first subtitle) for the TV. Keeps the last couple served so a
     * TV still buffering the previous one isn't cut off.
     */
    @Synchronized
    fun publish(item: PlayItem): Published {
        val source = Hooks.downloads?.localCopy(item.key) ?: item.uri
        val mime = Didl.mime(item.mime, source.substringAfterLast('/'))
        val base = "http://$address:$listeningPort/$token"
        val v = next++
        published[v] = Entry(source, mime, item.sizeBytes.takeIf { it > 0 && source == item.uri } ?: -1)
        val sub = item.subtitleUris.firstOrNull()
        var subUrl: String? = null
        var subType = "srt"
        if (sub != null) {
            subType = Didl.subtitleType(sub)
            val s = next++
            published[s] = Entry(sub, Didl.subtitleMime(subType), -1)
            subUrl = "$base/s/$s.$subType"
        }
        while (published.size > 6) published.remove(published.keys.first())
        return Published("$base/v/$v.${Didl.extension(mime)}", mime, subUrl, subType)
    }

    @Synchronized
    private fun find(n: Int): Entry? = published[n]

    override fun serve(session: IHTTPSession): Response = try {
        route(session)
    } catch (e: Exception) {
        text(Response.Status.INTERNAL_ERROR, "Couldn't read the video.")
    }

    private fun route(s: IHTTPSession): Response {
        val parts = s.uri.trim('/').split('/')
        if (parts.size != 3 || parts[0] != token) return text(Response.Status.NOT_FOUND, "Not here.")
        val n = parts[2].substringBefore('.').toIntOrNull() ?: return text(Response.Status.NOT_FOUND, "Not here.")
        val entry = find(n) ?: return text(Response.Status.NOT_FOUND, "Not here.")
        return when (parts[1]) {
            "v", "s" -> file(s, entry, subtitle = parts[1] == "s")
            else -> text(Response.Status.NOT_FOUND, "Not here.")
        }
    }

    private fun file(s: IHTTPSession, e: Entry, subtitle: Boolean): Response {
        val head = s.method == Method.HEAD
        if (e.length < 0) e.length = probeLength(e.uri)
        val length = e.length
        val response = if (length <= 0) {
            // Unknown size (a share that doesn't say): stream it whole.
            if (head) newFixedLengthResponse(Response.Status.OK, e.mime, "") else newChunkedResponse(Response.Status.OK, e.mime, open(e.uri, 0, C.LENGTH_UNSET.toLong()))
        } else {
            when (val r = Ranges.parse(s.headers["range"], length)) {
                Ranges.Result.Unsatisfiable -> newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "").apply {
                    addHeader("Content-Range", "bytes */$length")
                }
                Ranges.Result.Full -> body(head, Response.Status.OK, e, 0, length)
                is Ranges.Result.Part -> body(head, Response.Status.PARTIAL_CONTENT, e, r.start, r.length).apply {
                    addHeader("Content-Range", "bytes ${r.start}-${r.end}/$length")
                }
            }
        }
        response.addHeader("Accept-Ranges", "bytes")
        if (subtitle) {
            response.setGzipEncoding(false)
            response.addHeader("Access-Control-Allow-Origin", "*")
        } else {
            response.addHeader("transferMode.dlna.org", "Streaming")
            response.addHeader("contentFeatures.dlna.org", Didl.CONTENT_FEATURES)
            subtitleFor(e)?.let { response.addHeader("CaptionInfo.sec", it) }
        }
        return response
    }

    /** Samsung TVs also look for the subtitle in this header on the video's response. */
    @Synchronized
    private fun subtitleFor(video: Entry): String? {
        val keys = published.keys.toList()
        val i = keys.indexOfFirst { published[it] === video }
        if (i < 0 || i + 1 >= keys.size) return null
        val k = keys[i + 1]
        val sub = published[k] ?: return null
        if (!sub.mime.startsWith("text/") && sub.mime != "smi/caption") return null
        return "http://$address:$listeningPort/$token/s/$k.${Didl.subtitleType(sub.uri)}"
    }

    private fun body(head: Boolean, status: Response.Status, e: Entry, start: Long, count: Long): Response {
        if (head) {
            // Headers only: NanoHTTPD takes the length from the header and finds the body empty.
            return newFixedLengthResponse(status, e.mime, ByteArrayInputStream(ByteArray(0)), 0).apply {
                addHeader("Content-Length", count.toString())
            }
        }
        return newFixedLengthResponse(status, e.mime, open(e.uri, start, count), count)
    }

    /** A stream of [count] bytes of [uri] from [start] ([C.LENGTH_UNSET] = to the end). */
    private fun open(uri: String, start: Long, count: Long): InputStream = when {
        uri.startsWith("file://") || uri.startsWith("/") -> {
            val f = File(if (uri.startsWith("/")) uri else Uri.parse(uri).path ?: error("Bad path"))
            FileInputStream(f).also { skipFully(it, start) }
        }
        uri.startsWith("content://") -> {
            val afd = context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r") ?: error("Not readable")
            afd.createInputStream().also { skipFully(it, start) }
        }
        else -> {
            // nas:// and the rest: the player's own DataSource, opened at the byte asked for.
            val source = Playback.factory(context).createDataSource()
            val spec = DataSpec.Builder().setUri(Uri.parse(uri)).setPosition(start).setLength(count).build()
            DataSourceInputStream(source, spec).also { it.open() }
        }
    }

    /** The whole file's size, or -1 when the source can't say. */
    private fun probeLength(uri: String): Long = runCatching {
        when {
            uri.startsWith("file://") || uri.startsWith("/") -> File(if (uri.startsWith("/")) uri else Uri.parse(uri).path!!).length()
            uri.startsWith("content://") -> context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { afd ->
                afd.length.takeIf { it >= 0 } ?: afd.parcelFileDescriptor.statSize
            } ?: -1L
            else -> {
                val source = Playback.factory(context).createDataSource()
                try {
                    val n = source.open(DataSpec(Uri.parse(uri)))
                    if (n == C.LENGTH_UNSET.toLong()) -1L else n
                } finally {
                    runCatching { source.close() }
                }
            }
        }
    }.getOrDefault(-1L)

    private fun skipFully(input: InputStream, n: Long) {
        var left = n
        val buf = ByteArray(64 * 1024)
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
                continue
            }
            // Some streams won't skip: read and drop.
            val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) break
            left -= r
        }
    }

    private fun text(status: Response.Status, msg: String) = newFixedLengthResponse(status, "text/plain; charset=utf-8", msg)
}
