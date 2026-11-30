package com.iwankurnia.video.feature.library

import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import com.iwankurnia.video.nav.page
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
    page<WelcomeRoute> { WelcomeScreen(nav) }
    page<VideosRoute> { VideosScreen(nav) }
    page<FoldersRoute> { FoldersScreen(nav) }
    page<FolderRoute> { FolderScreen(nav, it.toRoute<FolderRoute>()) }
    page<SearchRoute> { SearchScreen(nav) }
    page<SelectRoute> { SelectScreen(nav, it.toRoute<SelectRoute>()) }
    page<InfoRoute> { InfoScreen(nav, it.toRoute<InfoRoute>().itemJson) }
    page<SettingsRoute> { SettingsScreen(nav) }
    dialog<FolderMenuRoute>(dialogProperties = sheetProperties) { FolderMenuSheet(nav, it.toRoute<FolderMenuRoute>()) }
    dialog<VideoMenuRoute>(dialogProperties = sheetProperties) { VideoMenuSheet(nav, it.toRoute<VideoMenuRoute>().itemJson) }
}

private val sheetProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
