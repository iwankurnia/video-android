package com.iwankurnia.video.core.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * How the items of a centred pill (tabs, Play all / Shuffle / Select…) are drawn so the pill always
 * fits the screen, also with the phone's larger text and display sizes (Music 1.0.4's lesson: a
 * centred pill must never slide under an edge button or off the screen).
 */
data class PillFit(val textScale: Float = 1f, val icons: Boolean = true) {
    /** The item label size: [base] scaled down when the labels don't fit. */
    fun size(base: TextUnit = PILL_LABEL_SIZE): TextUnit = base * textScale
}

val LocalPillFit = staticCompositionLocalOf { PillFit() }

/** Label size of every pill item (tabs, action segments). */
val PILL_LABEL_SIZE = 14.sp

/**
 * Measures [labels] as pill items (14 sp SemiBold, 14 dp each side, 6 dp pill padding, 2 dp gaps,
 * [iconCount] 20 dp icons with a 6 dp gap) against the width this sits in, less [margin] dp, and
 * gives [content] a [PillFit] through [LocalPillFit]: all as designed when they fit; else the icons
 * go first; else the text shrinks evenly (never below 60 %).
 */
@Composable
fun FitPill(labels: List<String>, iconCount: Int, modifier: Modifier = Modifier, margin: Float = 24f, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val available = maxWidth.value - margin
        val fit = remember(labels, iconCount, available, density.density, density.fontScale) {
            val style = TextStyle(fontSize = PILL_LABEL_SIZE, fontWeight = FontWeight.SemiBold)
            val text = labels.sumOf { measurer.measure(it, style, softWrap = false).size.width.toDouble() }.toFloat() / density.density
            val frame = labels.size * 28f + 12f + (labels.size - 1).coerceAtLeast(0) * 2f
            val icons = iconCount * 26f
            pillFit(text, frame, icons, available)
        }
        CompositionLocalProvider(LocalPillFit provides fit) { content() }
    }
}

/** The pure rule behind [FitPill], in dp. */
fun pillFit(textWidth: Float, frameWidth: Float, iconsWidth: Float, available: Float): PillFit = when {
    textWidth + frameWidth + iconsWidth <= available -> PillFit()
    textWidth + frameWidth <= available -> PillFit(icons = false)
    textWidth <= 0f -> PillFit(icons = false)
    else -> PillFit(((available - frameWidth) / textWidth).coerceIn(0.6f, 1f), icons = false)
}
