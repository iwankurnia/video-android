package com.iwankurnia.video.feature.streams

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.iwankurnia.video.nav.Placeholder
import com.iwankurnia.video.nav.StreamsRoute

fun NavGraphBuilder.streamsGraph(nav: NavController) {
    composable<StreamsRoute> { Placeholder(nav, "Streams") }
    // StreamAddRoute: a dialog<> destination with a ModalBottomSheet.
}
