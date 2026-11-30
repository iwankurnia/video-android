package com.iwankurnia.video.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillFitTest {
    @Test fun fitsAsDesigned() {
        val f = pillFit(textWidth = 200f, frameWidth = 100f, iconsWidth = 52f, available = 366f)
        assertTrue(f.icons); assertEquals(1f, f.textScale)
    }

    @Test fun iconsGoFirst() {
        val f = pillFit(textWidth = 200f, frameWidth = 100f, iconsWidth = 80f, available = 320f)
        assertFalse(f.icons); assertEquals(1f, f.textScale)
    }

    @Test fun thenTextShrinksEvenly() {
        val f = pillFit(textWidth = 300f, frameWidth = 100f, iconsWidth = 0f, available = 340f)
        assertFalse(f.icons); assertEquals(0.8f, f.textScale, 0.001f)
    }

    @Test fun neverBelowSixtyPercent() {
        assertEquals(0.6f, pillFit(textWidth = 900f, frameWidth = 100f, iconsWidth = 0f, available = 200f).textScale)
    }
}
