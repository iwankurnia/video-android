package com.iwankurnia.video.feature.extras

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.player.Hooks
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.abs

/**
 * Pictures for the widgets: a frame from 10 % into phone videos and downloaded copies (scaled to
 * 16:9 and cached in memory and on disk), else the same palette gradient VideoThumb uses, picked
 * by the video's key.
 */
object WidgetFrames {
    private const val W = 480
    private const val H = 270

    private val memory = object : LruCache<String, Bitmap>(8) {}

    /** The frame of [item] at [w] x [h] px (16:9 is what the layouts expect). Blocking. */
    fun get(context: Context, item: PlayItem, w: Int = W, h: Int = H): Bitmap {
        val source = Hooks.downloads?.localCopy(item.key) ?: item.uri
        val key = "$source|$w|$h"
        memory.get(key)?.let { return it }
        val bmp = frame(context, source)?.let { scaleCrop(it, w, h) } ?: gradient(item.key, w, h)
        memory.put(key, bmp)
        return bmp
    }

    private fun frame(context: Context, uri: String): Bitmap? {
        if (!uri.startsWith("content://") && !uri.startsWith("file://")) return null
        val dir = File(context.cacheDir, "widget-frames").apply { mkdirs() }
        val cached = File(dir, sha1(uri) + ".jpg")
        if (cached.isFile) BitmapFactory.decodeFile(cached.path)?.let { return it }
        val bmp = runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, Uri.parse(uri))
                val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val atUs = durMs * 1000 / 10
                r.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, W, H)
                    ?: r.frameAtTime
            } finally {
                runCatching { r.release() }
            }
        }.getOrNull() ?: return null
        val scaled = scaleCrop(bmp, W, H)
        runCatching { FileOutputStream(cached).use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        return scaled
    }

    /** Fills [w] x [h] from the middle of [src], like ContentScale.Crop. */
    private fun scaleCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val cw = (w / scale).toInt().coerceIn(1, src.width)
        val ch = (h / scale).toInt().coerceIn(1, src.height)
        val left = (src.width - cw) / 2
        val top = (src.height - ch) / 2
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, Rect(left, top, left + cw, top + ch), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** The canvas's sample-frame palettes, as in core/ui/VideoThumb's fallbackBrush. */
    private val palettes = listOf(
        intArrayOf(0xFFF0B27F.toInt(), 0xFFC86F6A.toInt(), 0xFF4F3554.toInt()),
        intArrayOf(0xFF9FD0FF.toInt(), 0xFF5AA0D6.toInt(), 0xFF2A5A80.toInt()),
        intArrayOf(0xFFD7F0B2.toInt(), 0xFF7ACB72.toInt(), 0xFF3C7D3F.toInt()),
        intArrayOf(0xFF2A2240.toInt(), 0xFF4B2F5E.toInt(), 0xFF1B1528.toInt()),
        intArrayOf(0xFFFFB3CF.toInt(), 0xFFC4628D.toInt(), 0xFF5A2742.toInt()),
        intArrayOf(0xFFF1DDB0.toInt(), 0xFFD9A85F.toInt(), 0xFF8A5A2B.toInt()),
        intArrayOf(0xFFD0D6DA.toInt(), 0xFF7D878D.toInt(), 0xFF3B4246.toInt()),
        intArrayOf(0xFFD6C2FF.toInt(), 0xFF7C5CC4.toInt(), 0xFF3A2D52.toInt()),
        intArrayOf(0xFF14202E.toInt(), 0xFF24415E.toInt(), 0xFFE0A05A.toInt()),
    )

    fun gradient(seed: String, w: Int, h: Int): Bitmap {
        val colours = palettes[abs(seed.hashCode()) % palettes.size]
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), colours, null, Shader.TileMode.CLAMP)
        }
        Canvas(out).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return out
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
