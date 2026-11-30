package com.iwankurnia.video.feature.network

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Downloads for offline play (network track). Stub until the track builds it. */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
