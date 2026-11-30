package com.iwankurnia.video.feature.streams

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Channel logos, fetched once with OkHttp into cacheDir/stream-logos and shown from the file (the
 * image loader here has no network module). At most 1 MB, images only; a failed logo is not tried
 * again for a week.
 */
object Logos {
    private const val MAX = 1024 * 1024
    private const val RETRY_MS = 7L * 24 * 3600 * 1000
    private val gate = Semaphore(4)

    private fun dir(context: Context) = File(context.cacheDir, "stream-logos")

    fun file(context: Context, url: String): File = File(dir(context), md5(url) + ".img")

    /** The cached logo for [url], fetching it when needed; null when there is none. */
    suspend fun get(context: Context, url: String): File? = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@withContext null
        val f = file(context, url)
        if (f.isFile && f.length() > 0) return@withContext f
        val failed = File(f.parentFile, f.name + ".none")
        if (failed.isFile && System.currentTimeMillis() - failed.lastModified() < RETRY_MS) return@withContext null
        gate.withPermit {
            if (f.isFile && f.length() > 0) return@withPermit f
            runCatching {
                Streams.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val body = r.body
                    val type = r.header("Content-Type").orEmpty()
                    if (!r.isSuccessful || body == null || !(type.isBlank() || type.startsWith("image/") || type.startsWith("application/octet"))) error("not an image")
                    if (body.contentLength() > MAX) error("too big")
                    val bytes = body.byteStream().use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > MAX) error("too big")
                        }
                        out.toByteArray()
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0) error("not an image")
                    f.parentFile?.mkdirs()
                    val tmp = File(f.parentFile, f.name + ".part")
                    tmp.writeBytes(bytes)
                    tmp.renameTo(f)
                }
                f
            }.getOrElse {
                runCatching { failed.parentFile?.mkdirs(); failed.writeText("") }
                null
            }
        }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * A channel's round logo: the picture from the list when it loads, else the board's coloured
 * circle with initials (explicit text colour, so it reads in every scheme).
 */
@Composable
fun ChannelLogo(name: String, logo: String, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val file by produceState<File?>(initialValue = null, logo) {
        value = if (logo.isBlank()) null else Logos.get(context, logo)
    }
    val f = file
    if (f != null) {
        Box(
            modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = f, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(size * 0.14f),
            )
        }
    } else {
        val (bg, fg) = LogoFallback.pair(name)
        Box(modifier.size(size).clip(CircleShape).background(Color(bg)), contentAlignment = Alignment.Center) {
            Text(
                LogoFallback.initials(name),
                color = Color(fg),
                fontWeight = FontWeight.ExtraBold,
                fontSize = (size.value * 0.27f).coerceIn(11f, 24f).sp,
                maxLines = 1,
            )
        }
    }
}
