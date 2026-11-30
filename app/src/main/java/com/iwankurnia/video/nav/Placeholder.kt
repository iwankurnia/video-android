package com.iwankurnia.video.nav

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.iwankurnia.video.core.ui.BackButton
import com.iwankurnia.video.core.ui.ScreenTitle

/** Stand-in for a screen its track has not built yet. Delete once nothing uses it. */
@Composable
fun Placeholder(nav: NavController, title: String) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp)) {
        BackButton(onClick = { nav.popBackStack() })
        ScreenTitle(title, "Not built yet")
    }
}
