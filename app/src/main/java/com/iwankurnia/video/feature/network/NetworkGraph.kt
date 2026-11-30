package com.iwankurnia.video.feature.network

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.iwankurnia.video.nav.DownloadsRoute
import com.iwankurnia.video.nav.NetworkFolderRoute
import com.iwankurnia.video.nav.NetworkRoute
import com.iwankurnia.video.nav.Placeholder

fun NavGraphBuilder.networkGraph(nav: NavController) {
    composable<NetworkRoute> { Placeholder(nav, "Network") }
    composable<NetworkFolderRoute> { Placeholder(nav, "Folder") }
    composable<DownloadsRoute> { Placeholder(nav, "Downloaded") }
}
