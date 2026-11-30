package com.iwankurnia.video.feature.extras

import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.ResumePoint

/*
 * What the Continue watching widgets show, worked out from the resume points without Android
 * types so the JVM tests can check it: which videos, their words, their progress.
 */

/** One video on a widget. Equal entries draw the same pixels, so an unchanged list is not redrawn. */
data class WidgetEntry(
    val item: PlayItem,
    val title: String,
    /** "38 min left". */
    val left: String,
    /** 0..100 for the progress bar. */
    val percent: Int,
    /** Where a NAS or DLNA video comes from ("Home NAS"), shown on the big frame; null on the phone. */
    val badge: String?,
)

object WidgetModel {
    /** The big widget shows the newest and two more; the small one the newest. */
    const val MAX = 3

    /** Newest first, started and not finished, playable again (no live channels, no bare watched marks). */
    fun entries(points: List<ResumePoint>, max: Int = MAX): List<WidgetEntry> =
        points.asSequence()
            .filter { !it.watched && !it.item.isLive && it.item.uri.isNotBlank() && it.positionMs > 0 }
            .sortedByDescending { it.updatedAt }
            .distinctBy { it.key }
            .take(max)
            .map { p ->
                WidgetEntry(
                    item = p.item,
                    title = p.item.title.ifBlank { p.item.uri.substringAfterLast('/').ifBlank { "Video" } },
                    left = timeLeft(p.positionMs, p.durationMs),
                    percent = if (p.durationMs > 0) (p.positionMs.coerceIn(0, p.durationMs) * 100 / p.durationMs).toInt() else 0,
                    badge = CastText.place(p.item),
                )
            }
            .toList()

    /**
     * "38 min left", "1 h 12 min left", "2 h left", "Under a minute left"; "Carry on" when the
     * length is not known. Minutes round up, so "1 min left" means at most a minute.
     */
    fun timeLeft(positionMs: Long, durationMs: Long): String {
        if (durationMs <= 0) return "Carry on"
        val left = (durationMs - positionMs).coerceAtLeast(0)
        if (left < 60_000) return "Under a minute left"
        val minutes = (left + 59_999) / 60_000
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0L -> "$m min left"
            m == 0L -> "$h h left"
            else -> "$h h $m min left"
        }
    }
}
