package com.iwankurnia.video.core.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * How the items of a centred pill (tabs, Play all / Shuffle / Select…) are drawn so the pill always
 * fits the screen, also with the phone's larger text and display sizes (Music 1.0.4's lesson: a
 * centred pill must never slide under an edge button or off the screen).
 */
data class PillFit(val textScale: Float = 1f, val icons: Boolean = true, val itemPadding: Float = MAX_PAD) {
    /** The item label size: [base] scaled down when the labels don't fit. */
    fun size(base: TextUnit = PILL_LABEL_SIZE): TextUnit = base * textScale

    /** Space each side of an item's label: 14 dp as designed, down to 8 dp before the text shrinks. */
    val padding: Dp get() = itemPadding.dp

    companion object {
        const val MAX_PAD = 14f
        const val MIN_PAD = 8f

        /**
         * The smallest text tried. Android 14+ grows large fonts non-linearly (14 sp at 200 % is
         * about 26 dp, but 7 sp is 14 dp), so the scale that fits can be well under 60 % at the
         * largest font and display sizes; it is only used when nothing larger fits.
         */
        const val MIN_SCALE = 0.25f
    }
}

val LocalPillFit = staticCompositionLocalOf { PillFit() }

/** Label size of every pill item (tabs, action segments). */
val PILL_LABEL_SIZE = 14.sp

/** One icon in an item: 20 dp and the 6 dp gap to its label. */
private const val ICON_WIDTH = 26f

/**
 * Measures [labels] as pill items (14 sp SemiBold in [style], 6 dp pill padding, 2 dp gaps,
 * [iconCount] 20 dp icons with a 6 dp gap) against the width this sits in, less [margin] dp, and
 * gives [content] a [PillFit] through [LocalPillFit] (see [pillFit]). The labels are measured again
 * at every text size tried, because large font scales aren't linear from Android 14.
 *
 * Inside, Material's 48 dp minimum touch size is off: Surface(onClick) segments would otherwise
 * keep a 48 dp minimum width that the sums here don't count (they are 52 dp tall anyway).
 */
@Composable
fun FitPill(
    labels: List<String>,
    iconCount: Int,
    modifier: Modifier = Modifier,
    margin: Float = 24f,
    style: TextStyle = LocalTextStyle.current,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val available = maxWidth.value - margin
        val base = style.copy(fontSize = PILL_LABEL_SIZE, fontWeight = FontWeight.SemiBold)
        val fit = remember(labels, iconCount, available, density.density, density.fontScale, base) {
            pillFit(labels.size, iconCount * ICON_WIDTH, available) { scale ->
                val st = base.copy(fontSize = PILL_LABEL_SIZE * scale)
                labels.sumOf { measurer.measure(it, st, maxLines = 1, softWrap = false).size.width.toDouble() }.toFloat() / density.density
            }
        }
        CompositionLocalProvider(LocalPillFit provides fit, LocalMinimumInteractiveComponentSize provides Dp.Unspecified) { content() }
    }
}

/** The pill's own padding (6 dp each side), the 2 dp gaps between items, and 2 dp to spare. */
fun pillChrome(items: Int): Float = 2 * 6f + 2f * (items - 1).coerceAtLeast(0) + 2f

/**
 * The pure rule behind [FitPill], in dp. [labelsAt] gives the labels' total width with the text at
 * a scale. In order: all as designed when it fits; else the icons go; else each item's padding
 * shrinks from 14 dp towards 8 dp; else the largest text scale that fits (found by halving,
 * measuring at each step) with 8 dp padding, never below [PillFit.MIN_SCALE].
 */
fun pillFit(items: Int, iconsWidth: Float, available: Float, labelsAt: (Float) -> Float): PillFit {
    if (items <= 0) return PillFit()
    val chrome = pillChrome(items)
    val sides = 2f * items
    val room = available - chrome - labelsAt(1f)
    if (room - iconsWidth >= sides * PillFit.MAX_PAD) return PillFit()
    if (room >= sides * PillFit.MAX_PAD) return PillFit(icons = false)
    if (room >= sides * PillFit.MIN_PAD) return PillFit(icons = false, itemPadding = room / sides)
    fun fits(scale: Float) = chrome + labelsAt(scale) + sides * PillFit.MIN_PAD <= available
    if (!fits(PillFit.MIN_SCALE)) return PillFit(PillFit.MIN_SCALE, icons = false, itemPadding = PillFit.MIN_PAD)
    var lo = PillFit.MIN_SCALE
    var hi = 1f
    repeat(12) {
        val mid = (lo + hi) / 2
        if (fits(mid)) lo = mid else hi = mid
    }
    return PillFit(lo, icons = false, itemPadding = PillFit.MIN_PAD)
}
