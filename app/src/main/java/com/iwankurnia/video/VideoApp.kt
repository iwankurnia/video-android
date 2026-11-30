package com.iwankurnia.video

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.iwankurnia.video.core.data.Positions
import com.iwankurnia.video.core.ui.Thumbs
import com.iwankurnia.video.feature.extras.ExtrasModule
import com.iwankurnia.video.feature.library.LibraryModule
import com.iwankurnia.video.feature.network.NetworkModule
import com.iwankurnia.video.feature.player.PlayerModule
import com.iwankurnia.video.feature.streams.StreamsModule

class VideoApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Positions.init(this)
        // Network first: the player opens nas:// through the DataSource factory it installs.
        NetworkModule.install(this)
        PlayerModule.install(this)
        LibraryModule.install(this)
        StreamsModule.install(this)
        ExtrasModule.install(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = Thumbs.loader(context)
}
