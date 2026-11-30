package com.iwankurnia.video.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionsTest {
    @Test fun unknownLengthIsNeverWatched() {
        assertFalse(Positions.isWatched(5_000, 0))
        assertFalse(Positions.isWatched(0, -1))
    }

    @Test fun shortClipNeeds97Percent() {
        // A 20 s clip: the old "last 30 s" rule called it watched at the very start.
        assertFalse(Positions.isWatched(0, 20_000))
        assertFalse(Positions.isWatched(19_000, 20_000))
        assertTrue(Positions.isWatched(19_400, 20_000))
        // Five minutes: 30 s before the end is not enough.
        assertFalse(Positions.isWatched(270_000, 300_000))
        assertTrue(Positions.isWatched(291_000, 300_000))
        // Exactly ten minutes still counts as short.
        assertFalse(Positions.isWatched(575_000, 600_000))
    }

    @Test fun longVideoCountsInItsLast30Seconds() {
        val hour = 3_600_000L
        assertTrue(Positions.isWatched(hour - 30_000, hour))
        assertTrue(Positions.isWatched(hour - 1_000, hour))
        // 97 % of an hour is 108 s before the end.
        assertTrue(Positions.isWatched((hour * 0.97).toLong(), hour))
        assertFalse(Positions.isWatched(hour / 2, hour))
        // Eleven minutes: 40 s before the end is neither.
        assertFalse(Positions.isWatched(660_000 - 40_000, 660_000))
        assertTrue(Positions.isWatched(660_000 - 25_000, 660_000))
    }
}
