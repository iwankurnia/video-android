package com.iwankurnia.video.core.ui

import androidx.compose.ui.unit.Dp

/**
 * Width of a list row's video frame: [max] as designed, but never more than 38 % of the row, so the
 * title keeps room for whole words at the phone's largest text and display sizes.
 */
fun thumbWidthFor(rowWidth: Dp, max: Dp): Dp = minOf(max, rowWidth * 0.38f)

/**
 * Text size for a badge drawn on a picture (duration, "Home NAS"): it follows the phone's text size
 * up to 1.3x, then stops, so at the largest sizes it doesn't cover the frame it labels.
 */
@androidx.compose.runtime.Composable
fun badgeTextSize(base: Float): androidx.compose.ui.unit.TextUnit {
    val d = androidx.compose.ui.platform.LocalDensity.current
    val dp = base * minOf(d.fontScale, 1.3f)
    return with(d) { androidx.compose.ui.unit.Dp(dp).toSp() }
}
