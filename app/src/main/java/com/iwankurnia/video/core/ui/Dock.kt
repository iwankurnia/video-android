package com.iwankurnia.video.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.nav.FoldersRoute
import com.iwankurnia.video.nav.NetworkRoute
import com.iwankurnia.video.nav.StreamsRoute
import com.iwankurnia.video.nav.VideosRoute

/**
 * Set by a tab tap in [VideoDock], so the page transitions (AppNavHost) can tell a tab switch from
 * opening a page. Tab switches are instant: each tab page draws its own dock, and cross-fading two
 * pages made the dock and the whole screen blink (Files 1.0.14's fix, Iwan 2026-11-30).
 */
object TabSwitch {
    @Volatile private var at = 0L
    fun mark() { at = android.os.SystemClock.uptimeMillis() }
    /** True while the transition a tab tap just started is being set up. */
    fun active(): Boolean = android.os.SystemClock.uptimeMillis() - at < 500
}

enum class MainTab(val label: String) { VIDEOS("Videos"), FOLDERS("Folders"), NETWORK("Network"), STREAMS("Streams") }

/** Space a scrolling list leaves free under the dock (tabs only / with the sound-only mini player). */
val DockPadding = 150.dp
val DockPaddingWithMini = 226.dp

/**
 * What a tab page's list leaves free at the bottom right now: [DockPaddingWithMini] while the
 * sound-only mini player shows in the dock, else [DockPadding]; plus the navigation bar when
 * [withNavigationBar] (pass false when the page's padding already counts it).
 */
@Composable
fun rememberDockPadding(withNavigationBar: Boolean = true): Dp {
    val now by Playback.nowPlaying.collectAsState()
    val dock = if (now?.soundOnly == true) DockPaddingWithMini else DockPadding
    return if (withNavigationBar) dock + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else dock
}

/**
 * Bottom of every tab page (Dock board): a fade, the sound-only mini player when a video plays in
 * the background, and the Videos / Folders / Network / Streams pill in the TRUE centre (64 dp bar,
 * 52 dp tabs). Search lives in the page header, beside Settings: four tabs and a 68 dp Search
 * button can't share the bar without pushing the pill off-centre.
 */
@Composable
fun VideoDock(nav: NavController, current: MainTab, modifier: Modifier = Modifier) {
    val now by Playback.nowPlaying.collectAsState()
    val mini = now?.takeIf { it.soundOnly }
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to cs.surface.copy(alpha = 0f), 0.46f to cs.surface.copy(alpha = 0.94f)))
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 14.dp),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (mini != null) {
                Surface(
                    Modifier.fillMaxWidth().height(64.dp).shadow(10.dp, CircleShape),
                    shape = CircleShape, color = cs.surfaceContainerHigh, contentColor = cs.onSurface,
                ) {
                    Row(
                        Modifier.clickable { Playback.reopen?.invoke(context) }.padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        VideoThumb(mini.item, Modifier.width(86.dp).height(48.dp), shape = RoundedCornerShape(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(mini.item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sleep = mini.sleepMinutesLeft?.let { " · Sleep in $it min" } ?: ""
                            Text("Sound only$sleep", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
                        }
                        RoundIconButton(
                            icon = if (mini.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (mini.playing) "Pause" else "Play",
                            onClick = { Playback.togglePause?.invoke() },
                            container = cs.primary, content = cs.onPrimary,
                        )
                    }
                }
            }
            FitPill(MainTab.entries.map { it.label }, iconCount = 0, margin = 0f, style = MaterialTheme.typography.labelLarge) {
            Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
                val fit = LocalPillFit.current
                Surface(shape = CircleShape, color = cs.surfaceContainerHigh, contentColor = cs.onSurface, modifier = Modifier.shadow(10.dp, CircleShape)) {
                    Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        MainTab.entries.forEach { tab ->
                            val on = tab == current
                            Box(
                                Modifier
                                    .height(PILL_HEIGHT)
                                    .clip(CircleShape)
                                    .background(if (on) cs.primaryContainer else Color.Transparent)
                                    .semantics { role = Role.Tab; selected = on }
                                    .clickable(enabled = !on) {
                                        TabSwitch.mark()
                                        val route: Any = when (tab) {
                                            MainTab.VIDEOS -> VideosRoute
                                            MainTab.FOLDERS -> FoldersRoute
                                            MainTab.NETWORK -> NetworkRoute
                                            MainTab.STREAMS -> StreamsRoute
                                        }
                                        if (tab == MainTab.VIDEOS) {
                                            // Back to the existing start page, keeping the tab we leave. Navigating to
                                            // the start route instead swaps in a copy whose lifecycle never starts
                                            // (Music's Library lost its counts that way).
                                            if (!nav.popBackStack<VideosRoute>(inclusive = false, saveState = true)) {
                                                nav.navigate(VideosRoute) { launchSingleTop = true }
                                            }
                                        } else {
                                            nav.navigate(route) {
                                                popUpTo(VideosRoute) { saveState = true }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    }
                                    .padding(horizontal = fit.padding),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontSize = fit.size(),
                                    maxLines = 1,
                                    softWrap = false,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }
}
