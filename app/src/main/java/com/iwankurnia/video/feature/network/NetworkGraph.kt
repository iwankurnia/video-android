package com.iwankurnia.video.feature.network

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import com.iwankurnia.video.nav.page
import androidx.navigation.toRoute
import com.iwankurnia.video.feature.network.ui.DownloadsScreen
import com.iwankurnia.video.feature.network.ui.NetworkFolderScreen
import com.iwankurnia.video.feature.network.ui.NetworkScreen
import com.iwankurnia.video.nav.DownloadsRoute
import com.iwankurnia.video.nav.NetworkFolderRoute
import com.iwankurnia.video.nav.NetworkRoute

fun NavGraphBuilder.networkGraph(nav: NavController) {
    page<NetworkRoute> { NetworkScreen(nav) }
    page<NetworkFolderRoute> { entry -> NetworkFolderScreen(nav, entry.toRoute<NetworkFolderRoute>()) }
    page<DownloadsRoute> { DownloadsScreen(nav) }
}
