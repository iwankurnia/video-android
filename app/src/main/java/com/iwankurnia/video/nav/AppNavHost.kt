package com.iwankurnia.video.nav

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import com.iwankurnia.video.core.ui.TabSwitch
import com.iwankurnia.video.feature.library.libraryGraph
import com.iwankurnia.video.feature.network.networkGraph
import com.iwankurnia.video.feature.streams.streamsGraph

@Composable
fun AppNavHost(nav: NavHostController, start: Any) {
    NavHost(
        navController = nav,
        startDestination = start,
        // Opening a page fades and grows it in; switching tabs is instant (see TabSwitch). Only the
        // top page animates: the page underneath stays put until the transition ends (as in Files 1.0.14).
        enterTransition = { if (isTabChange()) EnterTransition.None else fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.97f) },
        exitTransition = { if (isTabChange()) ExitTransition.None else ExitTransition.KeepUntilTransitionsFinished },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { if (isTabChange()) ExitTransition.None else fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.97f) },
    ) {
        libraryGraph(nav)
        networkGraph(nav)
        streamsGraph(nav)
    }
}

/** A tab's own page: Videos, Folders, Network or Streams (each draws its own dock). */
private fun NavBackStackEntry.isTabRoot(): Boolean = destination.let {
    it.hasRoute<VideosRoute>() || it.hasRoute<FoldersRoute>() || it.hasRoute<NetworkRoute>() || it.hasRoute<StreamsRoute>()
}

/** A tab tap (which may restore a page deep in that tab), or Back from one tab's page to another's. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabChange(): Boolean =
    TabSwitch.active() || (initialState.isTabRoot() && targetState.isTabRoot())
