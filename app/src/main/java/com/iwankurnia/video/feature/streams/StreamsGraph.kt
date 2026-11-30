package com.iwankurnia.video.feature.streams

import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.navigation.toRoute
import com.iwankurnia.video.nav.StreamAddRoute
import com.iwankurnia.video.nav.StreamsRoute

fun NavGraphBuilder.streamsGraph(nav: NavController) {
    composable<StreamsRoute> { entry -> StreamsScreen(nav, entry) }
    // Add to Streams: a real bottom sheet over the Streams page.
    dialog<StreamAddRoute>(dialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { entry ->
        StreamAddSheet(nav, entry.toRoute<StreamAddRoute>().listId)
    }
}
