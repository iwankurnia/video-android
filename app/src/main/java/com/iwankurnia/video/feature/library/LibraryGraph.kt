package com.iwankurnia.video.feature.library

import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.navigation.toRoute
import com.iwankurnia.video.nav.FolderMenuRoute
import com.iwankurnia.video.nav.FolderRoute
import com.iwankurnia.video.nav.FoldersRoute
import com.iwankurnia.video.nav.InfoRoute
import com.iwankurnia.video.nav.SearchRoute
import com.iwankurnia.video.nav.SelectRoute
import com.iwankurnia.video.nav.SettingsRoute
import com.iwankurnia.video.nav.VideoMenuRoute
import com.iwankurnia.video.nav.VideosRoute
import com.iwankurnia.video.nav.WelcomeRoute

/** The library track's screens; the two menus are real bottom sheets over the page underneath. */
fun NavGraphBuilder.libraryGraph(nav: NavController) {
    composable<WelcomeRoute> { WelcomeScreen(nav) }
    composable<VideosRoute> { VideosScreen(nav) }
    composable<FoldersRoute> { FoldersScreen(nav) }
    composable<FolderRoute> { FolderScreen(nav, it.toRoute<FolderRoute>()) }
    composable<SearchRoute> { SearchScreen(nav) }
    composable<SelectRoute> { SelectScreen(nav, it.toRoute<SelectRoute>()) }
    composable<InfoRoute> { InfoScreen(nav, it.toRoute<InfoRoute>().itemJson) }
    composable<SettingsRoute> { SettingsScreen(nav) }
    dialog<FolderMenuRoute>(dialogProperties = sheetProperties) { FolderMenuSheet(nav, it.toRoute<FolderMenuRoute>()) }
    dialog<VideoMenuRoute>(dialogProperties = sheetProperties) { VideoMenuSheet(nav, it.toRoute<VideoMenuRoute>().itemJson) }
}

private val sheetProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
