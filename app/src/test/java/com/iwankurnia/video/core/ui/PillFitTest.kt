package com.iwankurnia.video.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillFitTest {
    /** Labels that grow in a straight line with the text scale. */
    private fun linear(width: Float): (Float) -> Float = { s -> width * s }

    /**
     * Android 14's non-linear 200 % font: 14 sp is drawn at 26 dp, but small sizes still double
     * (7 sp → 14 dp), so shrinking the text gives back less width than a straight line predicts.
     */
    private fun nonLinear200(widthAt14sp1x: Float): (Float) -> Float = { s ->
        val sp = 14f * s
        val dp = if (sp <= 12f) sp * 2f else 24f + (sp - 12f) // 12 sp → 24 dp, 14 sp → 26 dp
        widthAt14sp1x * dp / 14f
    }

    private fun width(items: Int, labels: Float, fit: PillFit, icons: Float = 0f) =
        pillChrome(items) + labels + 2 * items * fit.itemPadding + if (fit.icons) icons else 0f

    @Test fun fitsAsDesigned() {
        // 3 items: chrome 18, labels 200, padding 84, icons 52 = 354.
        val f = pillFit(3, iconsWidth = 52f, available = 366f, labelsAt = linear(200f))
        assertTrue(f.icons); assertEquals(1f, f.textScale); assertEquals(14f, f.itemPadding)
    }

    @Test fun iconsGoFirst() {
        val f = pillFit(3, iconsWidth = 80f, available = 320f, labelsAt = linear(200f))
        assertFalse(f.icons); assertEquals(1f, f.textScale); assertEquals(14f, f.itemPadding)
    }

    @Test fun thenPaddingShrinks() {
        // Room for padding: 290 - 18 - 200 = 72 over 6 sides = 12 dp.
        val f = pillFit(3, iconsWidth = 52f, available = 290f, labelsAt = linear(200f))
        assertFalse(f.icons); assertEquals(1f, f.textScale); assertEquals(12f, f.itemPadding, 0.001f)
    }

    @Test fun thenTextShrinksToTheLargestThatFits() {
        val labels = linear(300f)
        val f = pillFit(3, iconsWidth = 0f, available = 300f, labelsAt = labels)
        assertFalse(f.icons); assertEquals(8f, f.itemPadding)
        // 18 + 48 + 300 s <= 300 → s = 0.78.
        assertEquals(0.78f, f.textScale, 0.002f)
        assertTrue(width(3, labels(f.textScale), f) <= 300f)
    }

    @Test fun nonLinearFontsShrinkFurtherThanARatio() {
        // Dock at font 200 %, density 520 on a 1080 px phone: 332 dp less 12 dp each side = 308 dp.
        val labels = nonLinear200(204f)
        val f = pillFit(4, iconsWidth = 0f, available = 308f, labelsAt = labels)
        val linearGuess = (308f - pillChrome(4) - 64f) / labels(1f)
        assertTrue("non-linear needs less than the ratio", f.textScale < linearGuess)
        assertTrue(width(4, labels(f.textScale), f) <= 308f)
        // And it is the largest that fits: a little more would not.
        assertTrue(width(4, labels(f.textScale + 0.01f), f) > 308f)
    }

    @Test fun commonPhoneSizesFitAtFullTextUpTo130() {
        // 1080 px at density 440 = 392 dp; dock leaves 368. Labels ~204 dp at 14 sp.
        for (scale in listOf(1f, 1.15f, 1.3f)) {
            val labels = linear(204f * scale)
            val f = pillFit(4, 0f, 368f, labels)
            assertEquals(1f, f.textScale)
            assertTrue(width(4, labels(1f), f) <= 368f)
        }
    }

    @Test fun neverBelowTheFloor() {
        val f = pillFit(3, iconsWidth = 0f, available = 100f, labelsAt = linear(900f))
        assertEquals(PillFit.MIN_SCALE, f.textScale)
        assertEquals(PillFit.MIN_PAD, f.itemPadding)
    }
}
