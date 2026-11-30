package com.iwankurnia.video.feature.player

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import com.iwankurnia.video.core.player.Playback

/** Start-up wiring for the player track: the Playback hooks (launcher, mini player controls). */
object PlayerModule {
    fun install(app: Application) {
        PlayerEngine.install(app)
        Playback.launcher = { context, request ->
            // The request waits in the engine: a folder of thousands of items never meets the
            // Intent size limit.
            PlayerEngine.pending = request
            context.startActivity(intent(context, PlayerActivity.ACTION_OPEN))
        }
        Playback.togglePause = { PlayerEngine.togglePlay() }
        Playback.reopen = { context ->
            if (PlayerEngine.player != null) context.startActivity(intent(context, PlayerActivity.ACTION_REOPEN))
        }
    }

    private fun intent(context: Context, action: String): Intent =
        Intent(context, PlayerActivity::class.java).setAction(action).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
