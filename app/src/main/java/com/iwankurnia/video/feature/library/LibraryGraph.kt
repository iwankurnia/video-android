package com.iwankurnia.video.feature.library

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.iwankurnia.video.nav.FolderRoute
import com.iwankurnia.video.nav.FoldersRoute
import com.iwankurnia.video.nav.InfoRoute
import com.iwankurnia.video.nav.Placeholder
import com.iwankurnia.video.nav.SearchRoute
import com.iwankurnia.video.nav.SelectRoute
import com.iwankurnia.video.nav.SettingsRoute
import com.iwankurnia.video.nav.VideosRoute
import com.iwankurnia.video.nav.WelcomeRoute

fun NavGraphBuilder.libraryGraph(nav: NavController) {
    composable<WelcomeRoute> { Placeholder(nav, "Welcome") }
    composable<VideosRoute> { Placeholder(nav, "Videos") }
    composable<FoldersRoute> { Placeholder(nav, "Folders") }
    composable<FolderRoute> { Placeholder(nav, "Folder") }
    composable<SearchRoute> { Placeholder(nav, "Search") }
    composable<SelectRoute> { Placeholder(nav, "Select") }
    composable<InfoRoute> { Placeholder(nav, "Details") }
    composable<SettingsRoute> { Placeholder(nav, "Settings") }
    // FolderMenuRoute and VideoMenuRoute: dialog<> destinations with a ModalBottomSheet.
}
