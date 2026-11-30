package com.iwankurnia.video.nav

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable

/**
 * A full page: [composable] on a solid surface. With instant tab switches the page below is still
 * drawn for the new page's first frame, so a page whose list isn't laid out yet must not be
 * see-through (Files 1.0.14's fix).
 */
inline fun <reified T : Any> NavGraphBuilder.page(noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit) {
    composable<T> { entry ->
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) { content(entry) }
    }
}
