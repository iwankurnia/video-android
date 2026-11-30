package com.iwankurnia.video.feature.extras

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.iwankurnia.video.MainActivity
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.player.Playback
import kotlinx.serialization.json.Json

/**
 * A widget tap lands here (invisible, not exported): it opens the player for the video, carrying
 * on from where it stopped, and finishes. Widgets can't call [Playback.play] themselves.
 */
class WidgetPlayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val item = intent.getStringExtra(EXTRA_ITEM)?.let { s ->
            runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(PlayItem.serializer(), s) }.getOrNull()
        }
        if (item != null && Playback.launcher != null) {
            Playback.play(this, listOf(item))
        } else {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_ITEM = "item"
    }
}
