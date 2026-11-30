package com.iwankurnia.video.feature.network

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.player.Hooks
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.Thumbs
import com.iwankurnia.video.feature.network.dlna.ArtFetcher
import com.iwankurnia.video.feature.network.downloads.DownloadPolicy
import com.iwankurnia.video.feature.network.downloads.NetworkWatch
import com.iwankurnia.video.feature.network.downloads.VideoDownloads
import com.iwankurnia.video.feature.network.nas.NasClients
import com.iwankurnia.video.feature.network.nas.RoutingDataSource
import com.iwankurnia.video.feature.network.shares.FilesShares
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Start-up wiring for the network track: the nas:// DataSource (downloaded copies first), the
 * downloads hook and its service, Files' shares, the DLNA album-art fetcher.
 */
object NetworkModule {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun install(app: Application) {
        NasClients.init(app)
        VideoDownloads.init(app)
        FilesShares.register(app)
        NetworkWatch.register(app)

        Playback.dataSourceFactory = { context ->
            RoutingDataSource.Factory(Playback.defaultFactory(context)) { uri -> VideoDownloads.fileForUri(uri) }
        }
        Hooks.downloads = VideoDownloads
        Thumbs.extraComponents += { add(ArtFetcher.Factory(), coil3.Uri::class) }

        // Queued downloads carry on when Video comes back to the screen and when the network allows.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { VideoDownloads.kick(app) }
                FilesShares.refreshAsync(app)
            }
        })
        NetworkWatch.onChange = { net ->
            scope.launch {
                val wifiOnly = runCatching { SettingsStore.get(app).downloadsWifiOnly }.getOrDefault(true)
                when (DownloadPolicy.verdict(net.connected, net.metered, wifiOnly)) {
                    DownloadPolicy.Verdict.GO -> VideoDownloads.kick(app)
                    // Mid-transfer on a metered network: stop the copy and wait for Wi-Fi.
                    DownloadPolicy.Verdict.WAIT_FOR_WIFI -> VideoDownloads.waitForWifi()
                    // The transfer fails over to "Waiting for a network" on its own.
                    DownloadPolicy.Verdict.NO_NETWORK -> Unit
                }
            }
        }
    }
}
