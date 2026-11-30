package com.iwankurnia.video.core.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import coil3.video.videoFramePercent
import com.iwankurnia.video.core.model.PlayItem
import kotlin.math.abs

/**
 * The app's image loader: video frames for content:// and file:// (Coil's VideoFrameDecoder).
 * Other tracks add fetchers (nas:// frames, channel logos) through [extraComponents] before the
 * first image loads (in their Module.install).
 */
object Thumbs {
    val extraComponents = mutableListOf<ComponentRegistry.Builder.() -> Unit>()

    fun loader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(VideoFrameDecoder.Factory())
            extraComponents.forEach { it() }
        }
        .crossfade(true)
        .build()
}

/**
 * A video's picture: a frame from 10 % in for phone files and downloads, the network track's
 * frame or poster for nas:// when it serves one, otherwise a calm gradient picked from [seed]
 * (live channels, DLNA items without a picture) so every tile has its own colour.
 */
@Composable
fun VideoThumb(
    item: PlayItem,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    overlay: @Composable BoxScope.() -> Unit = {},
) = VideoThumb(item.uri, item.key, modifier, shape, overlay)

@Composable
fun VideoThumb(
    uri: String?,
    seed: String,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val context = LocalContext.current
    Box(modifier.clip(shape).background(fallbackBrush(seed))) {
        val loadable = uri != null && (uri.startsWith("content://") || uri.startsWith("file://") || uri.startsWith("nas://") || uri.startsWith("thumb:"))
        if (loadable) {
            val request = remember(uri) {
                ImageRequest.Builder(context).data(uri).videoFramePercent(0.1).build()
            }
            AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        overlay()
    }
}

/** The canvas's sample-frame palette (f1..f9), picked by a hash of [seed]. */
fun fallbackBrush(seed: String): Brush {
    val palettes = listOf(
        listOf(Color(0xFFF0B27F), Color(0xFFC86F6A), Color(0xFF4F3554)),
        listOf(Color(0xFF9FD0FF), Color(0xFF5AA0D6), Color(0xFF2A5A80)),
        listOf(Color(0xFFD7F0B2), Color(0xFF7ACB72), Color(0xFF3C7D3F)),
        listOf(Color(0xFF2A2240), Color(0xFF4B2F5E), Color(0xFF1B1528)),
        listOf(Color(0xFFFFB3CF), Color(0xFFC4628D), Color(0xFF5A2742)),
        listOf(Color(0xFFF1DDB0), Color(0xFFD9A85F), Color(0xFF8A5A2B)),
        listOf(Color(0xFFD0D6DA), Color(0xFF7D878D), Color(0xFF3B4246)),
        listOf(Color(0xFFD6C2FF), Color(0xFF7C5CC4), Color(0xFF3A2D52)),
        listOf(Color(0xFF14202E), Color(0xFF24415E), Color(0xFFE0A05A)),
    )
    return Brush.linearGradient(palettes[abs(seed.hashCode()) % palettes.size])
}
