package com.iwankurnia.video.feature.extras

import android.app.Application
import androidx.media3.common.util.UnstableApi
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.player.Hooks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Start-up wiring for the extras track: cast, subtitle search, the Continue watching widgets. */
object ExtrasModule {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(FlowPreview::class)
    @UnstableApi
    fun install(app: Application) {
        Cast.init(app)
        Hooks.cast = Cast
        Hooks.subtitles = PodnapisiFinder(app)

        // Widgets follow the resume points while the process lives: the player saves every few
        // seconds, so wait for a quiet moment and redraw only when what they show has changed.
        scope.launch {
            Positions.changes
                .debounce(2000)
                .filter { ContinueWidgets.hasWidgets(app) }
                .map { ContinueWidgets.model() }
                .distinctUntilChanged()
                .collect { runCatching { ContinueWidgets.draw(app, it) } }
        }
    }
}
