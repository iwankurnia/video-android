package com.iwankurnia.video.feature.extras

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps Video alive while a video plays on a TV: the phone serves the file and answers the TV, so
 * the process must not be killed when the screen goes off or the app is left. Runs in the
 * foreground with a quiet "Playing on <TV>" notification and a Stop casting action; stops itself
 * the moment the session ends.
 *
 * Started by [Cast.start] while the player (and so the app) is in the foreground, as Android 12+
 * requires for a foreground service.
 */
@UnstableApi
class CastService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always go foreground first: a service started with startForegroundService must.
        ensureChannel(this)
        val s = Cast.session.value
        runCatching {
            startForeground(NOTIFICATION_ID, notification(s?.renderer?.name ?: "a TV", s?.item?.title.orEmpty()), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) Cast.stop()
        if (intent?.action == ACTION_STOP || Cast.session.value == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        watcher?.cancel()
        watcher = scope.launch {
            Cast.session.collect { now ->
                if (now == null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(now.renderer.name, now.item.title))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(tv: String, title: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CastService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentTitle("Playing on $tv")
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(0, "Stop casting", stop)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "cast"
        private const val NOTIFICATION_ID = 5108
        private const val ACTION_STOP = "com.iwankurnia.video.action.STOP_CASTING"

        /** Call while Video is in the foreground (the player's Cast page). */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, CastService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Casting", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "A video playing on a TV from this phone"
                    setShowBadge(false)
                },
            )
        }
    }
}
