package com.iwankurnia.video.feature.streams

import android.app.Application

/**
 * Start-up wiring for the streams track: opens its own database (streams.db). Lists due a refresh
 * are read when Streams opens, not at start-up, so launching the app never touches the network.
 */
object StreamsModule {
    fun install(app: Application) {
        Streams.init(app)
    }
}
