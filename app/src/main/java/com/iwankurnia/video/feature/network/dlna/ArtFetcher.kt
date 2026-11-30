package com.iwankurnia.video.feature.network.dlna

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.iwankurnia.video.feature.network.nas.NasClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.Buffer
import java.io.IOException

/**
 * Pictures DLNA servers hand out (`upnp:albumArtURI`) for the video rows, over the app's OkHttp
 * client (Coil has no network fetcher in this app). Data is `thumb:dlna-art:<http url>`, which
 * [VideoThumb][com.iwankurnia.video.core.ui.VideoThumb] passes to Coil; nothing else is fetched.
 */
class ArtFetcher(private val url: String, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).build()
        NasClients.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("Empty picture")
            if (body.contentLength() > MAX_BYTES) throw IOException("Picture too big")
            val buffer = Buffer()
            body.source().use { src ->
                while (src.read(buffer, 64 * 1024) != -1L) if (buffer.size > MAX_BYTES) throw IOException("Picture too big")
            }
            SourceFetchResult(ImageSource(buffer, options.fileSystem), body.contentType()?.toString()?.substringBefore(';'), DataSource.NETWORK)
        }
    }

    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val s = data.toString()
            if (!s.startsWith(PREFIX)) return null
            val url = s.removePrefix(PREFIX)
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
            return ArtFetcher(url, options)
        }
    }

    companion object {
        const val PREFIX = "thumb:dlna-art:"
        private const val MAX_BYTES = 8L * 1024 * 1024

        fun dataFor(url: String?): String? = url?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.let { PREFIX + it }
    }
}
