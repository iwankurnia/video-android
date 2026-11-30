package com.iwankurnia.video.feature.player

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Sound-only playback service (player track). Stub until the track builds it. */
class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
