package com.iwankurnia.video

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation.compose.rememberNavController
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.SourceKind
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.VideoTheme
import com.iwankurnia.video.nav.AppNavHost
import com.iwankurnia.video.nav.InfoRoute
import com.iwankurnia.video.nav.VideosRoute
import com.iwankurnia.video.nav.WelcomeRoute
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** Details asked for from the player (extra [EXTRA_INFO] = PlayItem JSON), shown once the nav host is up. */
    private val pendingInfo = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) { handleView(intent); handleInfo(intent) }
        setContent {
            val settings by SettingsStore.flow(this).collectAsState(initial = null)
            val s = settings
            VideoTheme(s?.theme ?: AppSettings().theme) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    if (s != null) {
                        val nav = rememberNavController()
                        // Decided once per launch: finishing Welcome navigates on by itself.
                        val start = remember { if (s.onboarded) VideosRoute else WelcomeRoute }
                        AppNavHost(nav, start)
                        LaunchedEffect(nav) {
                            pendingInfo.collect { json ->
                                if (json != null) { pendingInfo.value = null; nav.navigate(InfoRoute(json)) }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleView(intent)
        handleInfo(intent)
    }

    /**
     * The player's Details: open the library's Details page for that item. Only taken when the
     * intent came through the non-exported [INFO_ALIAS], i.e. from inside Video.
     */
    private fun handleInfo(intent: Intent?) {
        val json = intent?.getStringExtra(EXTRA_INFO) ?: return
        intent.removeExtra(EXTRA_INFO)
        val c = intent.component
        if (c == null || c.packageName != packageName || c.className != INFO_ALIAS) return
        pendingInfo.value = json
    }

    /** A video opened with Video from another app (VIEW): straight into the player. */
    private fun handleView(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri = intent.data ?: return
        intent.action = null
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
        val remote = uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "rtsp"
        Playback.play(
            this,
            listOf(PlayItem(key = "uri:$uri", uri = uri.toString(), title = name, source = if (remote) SourceKind.STREAM else SourceKind.PHONE, mime = intent.type)),
        )
    }

    companion object {
        /** Extra with a PlayItem as JSON: open its Details page (sent by the player). */
        const val EXTRA_INFO = "info"
        /** The non-exported activity-alias the player opens Details through (manifest). */
        const val INFO_ALIAS = "com.iwankurnia.video.InfoFromPlayer"

        /** The intent the player sends for Details of [json] (a PlayItem). */
        fun infoIntent(context: android.content.Context, json: String): Intent =
            Intent().setClassName(context.packageName, INFO_ALIAS).putExtra(EXTRA_INFO, json)
    }
}
