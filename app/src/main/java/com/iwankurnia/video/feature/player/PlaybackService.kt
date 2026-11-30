package com.iwankurnia.video.feature.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.iwankurnia.video.core.player.Hooks

/**
 * Sound-only playback: the media session around [PlayerEngine]'s player, the media notification
 * (Back 10 s, play/pause, Forward 10 s) and the lock-screen controls.
 *
 * Started (plainly) while the player screen is open, so it is there to go foreground in the moment
 * the screen leaves. The session is only ADDED to the service while sound plays without the screen
 * ([setBackground]); Media3 then posts the notification and runs the service in the foreground
 * while playing. While the video is on screen the session is removed again: no notification, no
 * foreground service.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = PlayerEngine.player
        if (player == null) {
            stopSelf()
            return
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, PlayerActivity::class.java).setAction(PlayerActivity.ACTION_REOPEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val back = CommandButton.Builder(CommandButton.ICON_SKIP_BACK_10)
            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
            .setDisplayName("Back 10 seconds")
            .setSlots(CommandButton.SLOT_BACK)
            .build()
        val forward = CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_10)
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
            .setDisplayName("Forward 10 seconds")
            .setSlots(CommandButton.SLOT_FORWARD)
            .build()
        session = MediaSession.Builder(this, player)
            .setId("video")
            .setSessionActivity(open)
            .setMediaButtonPreferences(listOf(back, forward))
            .build()
        PlayerEngine.service = this
        if (PlayerEngine.soundOnly) setBackground(true)
    }

    /** True while sound plays without the screen: show the notification, allow the foreground. */
    fun setBackground(on: Boolean) {
        val s = session ?: return
        if (on && !isSessionAdded(s)) addSession(s)
        if (!on && isSessionAdded(s)) removeSession(s)
    }

    /** Bluetooth, watches and the like only see the session while the sound plays on its own. */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session?.takeIf { PlayerEngine.soundOnly }

    /** The player closed: let go of the session and stop. */
    fun shutDown() {
        session?.let { s ->
            if (isSessionAdded(s)) removeSession(s)
            s.release()
        }
        session = null
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping a Video task away ends playback only when nothing of the player shows (no full
        // screen, no picture in picture), nothing plays on with the sound and nothing is on a TV.
        // The player has its own task, so swiping the library away must leave it alone.
        val showing = PlayerEngine.visible || PlayerEngine.inPip
        val casting = Hooks.cast?.casting?.value == true
        if (!showing && !casting && !isPlaybackOngoing) {
            PlayerEngine.close()
            stopSelf()
        }
    }

    override fun onDestroy() {
        if (PlayerEngine.service === this) PlayerEngine.service = null
        session?.release()
        session = null
        super.onDestroy()
    }
}
