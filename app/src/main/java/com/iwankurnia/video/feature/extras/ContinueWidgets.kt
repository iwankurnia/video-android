package com.iwankurnia.video.feature.extras

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.iwankurnia.video.MainActivity
import com.iwankurnia.video.R
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.model.PlayItem
import kotlinx.serialization.json.Json

/**
 * The Continue watching widgets (classic RemoteViews, system colours): 4x2 with the newest video
 * large and two more beside it, and the 4x1 pill with the newest. Tapping a video plays it from
 * where it stopped, through [WidgetPlayActivity].
 */
object ContinueWidgets {
    private val json = Json { encodeDefaults = false }

    private val frameIds = intArrayOf(R.id.cw_frame0, R.id.cw_frame1, R.id.cw_frame2)
    private val progressIds = intArrayOf(R.id.cw_progress0, R.id.cw_progress1, R.id.cw_progress2)
    private val titleIds = intArrayOf(R.id.cw_title0, R.id.cw_title1, R.id.cw_title2)
    private val itemIds = intArrayOf(R.id.cw_item0, R.id.cw_item1, R.id.cw_item2)

    private fun ids(context: Context, cls: Class<out AppWidgetProvider>): IntArray =
        runCatching { AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, cls)) }.getOrDefault(IntArray(0))

    fun hasWidgets(context: Context): Boolean =
        ids(context, ContinueWidgetProvider::class.java).isNotEmpty() || ids(context, ContinueSmallWidgetProvider::class.java).isNotEmpty()

    /** What the widgets would show now. Blocking (reads the database). */
    fun model(): List<WidgetEntry> = runCatching { WidgetModel.entries(Positions.continueWatching(10)) }.getOrDefault(emptyList())

    /** Redraws every widget with [entries]. Blocking (decodes frames); call off the main thread. */
    fun draw(context: Context, entries: List<WidgetEntry> = model()) {
        val app = context.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        val big = ids(app, ContinueWidgetProvider::class.java)
        val small = ids(app, ContinueSmallWidgetProvider::class.java)
        runCatching { if (big.isNotEmpty()) mgr.updateAppWidget(big, bigViews(app, entries)) }
        runCatching { if (small.isNotEmpty()) mgr.updateAppWidget(small, smallViews(app, entries.firstOrNull())) }
    }

    private fun bigViews(context: Context, entries: List<WidgetEntry>): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_continue)
        val open = openApp(context)
        v.setOnClickPendingIntent(R.id.cw_header, open)
        val first = entries.firstOrNull()
        if (first == null) {
            v.setImageViewBitmap(R.id.cw_frame0, WidgetFrames.gradient("Continue watching", 480, 270))
            v.setViewVisibility(R.id.cw_badge0, View.GONE)
            v.setViewVisibility(R.id.cw_progress0, View.GONE)
            v.setViewVisibility(R.id.cw_play0, View.GONE)
            v.setTextViewText(R.id.cw_title0, context.getString(R.string.widget_empty_title))
            v.setTextViewText(R.id.cw_left0, context.getString(R.string.widget_empty_text))
            v.setOnClickPendingIntent(R.id.cw_item0, open)
            v.setViewVisibility(R.id.cw_side, View.GONE)
            return v
        }
        for (i in 0 until WidgetModel.MAX) {
            val e = entries.getOrNull(i)
            if (e == null) {
                v.setViewVisibility(itemIds[i], View.INVISIBLE)
                continue
            }
            v.setViewVisibility(itemIds[i], View.VISIBLE)
            val (w, h) = if (i == 0) 480 to 270 else 320 to 180
            v.setImageViewBitmap(frameIds[i], WidgetFrames.get(context, e.item, w, h))
            v.setProgressBar(progressIds[i], 100, e.percent, false)
            v.setViewVisibility(progressIds[i], if (e.percent > 0) View.VISIBLE else View.GONE)
            v.setTextViewText(titleIds[i], e.title)
            val play = playIntent(context, e.item, i)
            v.setOnClickPendingIntent(itemIds[i], play)
            v.setContentDescription(itemIds[i], "${e.title}, ${e.left}")
            if (i == 0) {
                v.setTextViewText(R.id.cw_left0, e.left)
                v.setViewVisibility(R.id.cw_play0, View.VISIBLE)
                v.setOnClickPendingIntent(R.id.cw_play0, play)
                if (e.badge != null) {
                    v.setTextViewText(R.id.cw_badge0, e.badge)
                    v.setViewVisibility(R.id.cw_badge0, View.VISIBLE)
                } else {
                    v.setViewVisibility(R.id.cw_badge0, View.GONE)
                }
            }
        }
        // Only the newest: it takes the whole width.
        v.setViewVisibility(R.id.cw_side, if (entries.size > 1) View.VISIBLE else View.GONE)
        return v
    }

    private fun smallViews(context: Context, e: WidgetEntry?): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_continue_small)
        if (e == null) {
            v.setImageViewBitmap(R.id.cw_frame0, WidgetFrames.gradient("Continue watching", 320, 180))
            v.setTextViewText(R.id.cw_title0, context.getString(R.string.widget_empty_title))
            v.setTextViewText(R.id.cw_left0, context.getString(R.string.widget_empty_text))
            val open = openApp(context)
            v.setOnClickPendingIntent(R.id.cw_root, open)
            v.setOnClickPendingIntent(R.id.cw_play0, open)
            return v
        }
        val play = playIntent(context, e.item, 0)
        v.setImageViewBitmap(R.id.cw_frame0, WidgetFrames.get(context, e.item, 320, 180))
        v.setTextViewText(R.id.cw_title0, e.title)
        v.setTextViewText(R.id.cw_left0, e.left)
        v.setContentDescription(R.id.cw_root, "${e.title}, ${e.left}")
        v.setOnClickPendingIntent(R.id.cw_root, play)
        v.setOnClickPendingIntent(R.id.cw_play0, play)
        return v
    }

    private fun playIntent(context: Context, item: PlayItem, slot: Int): PendingIntent =
        PendingIntent.getActivity(
            context, 100 + slot,
            Intent(context, WidgetPlayActivity::class.java)
                // A distinct data uri per video keeps the PendingIntents apart.
                .setData(Uri.parse("video-widget://play/" + Uri.encode(item.key)))
                .putExtra(WidgetPlayActivity.EXTRA_ITEM, json.encodeToString(PlayItem.serializer(), item))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 10,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
