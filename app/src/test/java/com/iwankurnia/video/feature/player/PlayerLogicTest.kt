package com.iwankurnia.video.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTimeTest {
    @Test fun clockShortAndLong() {
        assertEquals("0:00", PlayerTime.clock(0))
        assertEquals("0:09", PlayerTime.clock(9_999))
        assertEquals("45:16", PlayerTime.clock(2_716_000))
        assertEquals("1:12:40", PlayerTime.clock(4_360_000))
        assertEquals("0:00", PlayerTime.clock(-5_000))
    }

    @Test fun timeLeft() {
        assertEquals("-27:24", PlayerTime.left(2_716_000, 4_360_000))
        assertEquals("-0:00", PlayerTime.left(5_000, 4_000))
        assertEquals("", PlayerTime.left(1_000, 0))
    }

    @Test fun seekDelta() {
        assertEquals("+5:24", PlayerTime.delta(324_000))
        assertEquals("−0:10", PlayerTime.delta(-10_000))
        assertEquals("+0:00", PlayerTime.delta(0))
    }

    @Test fun offsetText() {
        assertEquals("0.0 s", PlayerTime.offset(0))
        assertEquals("+0.3 s", PlayerTime.offset(300))
        assertEquals("−1.2 s", PlayerTime.offset(-1_200))
        assertEquals("+12.0 s", PlayerTime.offset(12_000))
    }

    @Test fun sleepMinutesRoundUp() {
        assertEquals(24, PlayerTime.minutesLeft(23 * 60_000L + 1))
        assertEquals(1, PlayerTime.minutesLeft(5_000))
        assertEquals(0, PlayerTime.minutesLeft(0))
    }
}

class SpeedsTest {
    @Test fun cycleFollowsTheBoard() {
        var s = 1f
        val seen = ArrayList<Float>()
        repeat(Speeds.cycle.size) { s = Speeds.next(s); seen += s }
        assertEquals(listOf(1.25f, 1.5f, 2f, 3f, 4f, 0.25f, 0.5f, 0.75f, 1f), seen)
    }

    @Test fun offListSpeedGoesToTheNextLargerOne() {
        assertEquals(1.25f, Speeds.next(1.1f))
        assertEquals(0.25f, Speeds.next(4.5f))
    }

    @Test fun labels() {
        assertEquals("1×", Speeds.label(1f))
        assertEquals("1.25×", Speeds.label(1.25f))
        assertEquals("0.5×", Speeds.label(0.5f))
        assertEquals("4×", Speeds.label(4f))
    }

    @Test fun clampKeepsTheRange() {
        assertEquals(0.25f, Speeds.clamp(0.1f))
        assertEquals(4f, Speeds.clamp(8f))
    }
}

class FitMathTest {
    private val phone = Box2(915f, 412f)

    @Test fun fitLetterboxesAWideFilm() {
        val s = FitMath.size(FitMode.FIT, phone, 1920, 800) // 2.4:1
        assertEquals(915f, s.width, 0.01f)
        assertEquals(915f / 2.4f, s.height, 0.01f)
    }

    @Test fun fitPillarboxesAClassicVideo() {
        val s = FitMath.size(FitMode.FIT, phone, 640, 480)
        assertEquals(412f * 4f / 3f, s.width, 0.01f)
        assertEquals(412f, s.height, 0.01f)
    }

    @Test fun fillCropsToCover() {
        val s = FitMath.size(FitMode.FILL, phone, 640, 480)
        assertEquals(915f, s.width, 0.01f)
        assertTrue(s.height > 412f)
    }

    @Test fun stretchIsTheContainer() {
        assertEquals(phone, FitMath.size(FitMode.STRETCH, phone, 640, 480))
    }

    @Test fun forcedRatiosIgnoreTheVideo() {
        val wide = FitMath.size(FitMode.WIDE, phone, 640, 480)
        assertEquals(16f / 9f, wide.width / wide.height, 0.001f)
        val classic = FitMath.size(FitMode.CLASSIC, phone, 1920, 1080)
        assertEquals(4f / 3f, classic.width / classic.height, 0.001f)
        assertEquals(412f, classic.height, 0.01f)
    }

    @Test fun pixelAspectRatioCounts() {
        // 720x576 anamorphic PAL with 64:45 pixels is 16:9 on screen.
        val s = FitMath.size(FitMode.FIT, Box2(1600f, 900f), 720, 576, 64f / 45f)
        assertEquals(1600f, s.width, 1f)
        assertEquals(900f, s.height, 1f)
    }

    @Test fun unknownSizeFillsTheContainer() {
        assertEquals(phone, FitMath.size(FitMode.FIT, phone, 0, 0))
    }

    @Test fun modesCycleAndPinch() {
        assertEquals(FitMode.FILL, FitMode.FIT.next())
        assertEquals(FitMode.FIT, FitMode.CLASSIC.next())
        assertEquals(FitMode.FILL, FitMath.afterPinch(FitMode.FIT, 1.3f))
        assertEquals(FitMode.FIT, FitMath.afterPinch(FitMode.FILL, 0.7f))
        assertEquals(FitMode.WIDE, FitMath.afterPinch(FitMode.WIDE, 1.05f))
    }
}

class AbLoopTest {
    @Test fun twoTapsMakeALoop() {
        val ab = AbLoop().tap(2_890_000).tap(2_942_000)
        assertTrue(ab.complete)
        assertEquals(2_890_000L, ab.a)
        assertEquals(2_942_000L, ab.b)
    }

    @Test fun bBeforeASwaps() {
        val ab = AbLoop().tap(60_000).tap(30_000)
        assertEquals(30_000L, ab.a)
        assertEquals(60_000L, ab.b)
    }

    @Test fun tooShortIsIgnoredAndAThirdTapStartsAgain() {
        val one = AbLoop().tap(10_000)
        assertEquals(one, one.tap(10_200))
        val again = AbLoop().tap(10_000).tap(20_000).tap(5_000)
        assertEquals(AbLoop(5_000, null), again)
    }

    @Test fun jumpsBackAtB() {
        val ab = AbLoop(10_000, 20_000)
        assertNull(ab.jumpAt(15_000))
        assertEquals(10_000L, ab.jumpAt(20_000))
        assertEquals(10_000L, ab.jumpAt(3_000)) // sought before A
        assertNull(AbLoop(10_000, null).jumpAt(50_000))
    }
}

class SubtitleTimingTest {
    private val timeline = CueTimeline(
        listOf(
            TimedCues(1_000_000, 3_000_000, listOf("one")),
            TimedCues(4_000_000, 6_000_000, listOf("two")),
            TimedCues(5_000_000, 5_500_000, listOf("overlap")),
            TimedCues(10_000_000, Long.MAX_VALUE, listOf("last")),
        ),
    )

    @Test fun openEndedCueLastsUntilTheNext() {
        val t = CueTimeline(listOf(TimedCues(0, Long.MAX_VALUE, listOf("a")), TimedCues(2_000_000, 3_000_000, listOf("b"))))
        assertEquals(listOf("a"), t.at(1_999_999, 0))
        assertEquals(listOf("b"), t.at(2_000_000, 0))
    }

    @Test fun timelineWithoutOffset() {
        assertEquals(emptyList<String>(), timeline.at(500_000, 0))
        assertEquals(listOf("one"), timeline.at(1_000_000, 0))
        assertEquals(emptyList<String>(), timeline.at(3_000_000, 0))
        assertEquals(listOf("two", "overlap"), timeline.at(5_200_000, 0))
        assertEquals(listOf("last"), timeline.at(99_000_000, 0))
    }

    @Test fun laterOffsetShowsCuesLater() {
        // +0.5 s: "one" (1.0–3.0 s) now shows 1.5–3.5 s.
        assertEquals(emptyList<String>(), timeline.at(1_200_000, 500_000))
        assertEquals(listOf("one"), timeline.at(3_400_000, 500_000))
    }

    @Test fun earlierOffsetShowsCuesEarlier() {
        // −0.8 s: "two" (4.0–6.0 s) now shows 3.2–5.2 s.
        assertEquals(listOf("two"), timeline.at(3_300_000, -800_000))
        assertEquals(emptyList<String>(), timeline.at(5_300_000, -800_000))
    }

    @Test fun delayBufferHoldsChangesForTheOffset() {
        val b = CueDelayBuffer<String>()
        b.add(1_000, listOf("hello"))
        b.add(2_000, emptyList())
        assertEquals(emptyList<String>(), b.at(1_200, 300))
        assertEquals(listOf("hello"), b.at(1_300, 300))
        assertEquals(listOf("hello"), b.at(2_299, 300))
        assertEquals(emptyList<String>(), b.at(2_300, 300))
    }

    @Test fun delayBufferWithNoOffsetIsImmediate() {
        val b = CueDelayBuffer<String>()
        b.add(5_000, listOf("now"))
        assertEquals(listOf("now"), b.at(5_000, 0))
    }

    @Test fun delayBufferDropsEntriesAfterGoingBack() {
        val b = CueDelayBuffer<String>()
        b.add(10_000, listOf("late"))
        b.add(4_000, listOf("early")) // playback went back
        assertEquals(listOf("early"), b.at(4_500, 500))
        assertEquals(listOf("early"), b.at(11_000, 500))
    }

    @Test fun offsetSteps() {
        assertEquals(100L, SubtitleSync.step(0, later = true, allowEarlier = true))
        assertEquals(-100L, SubtitleSync.step(0, later = false, allowEarlier = true))
        assertEquals(0L, SubtitleSync.step(0, later = false, allowEarlier = false))
        assertEquals(SubtitleSync.LIMIT_MS, SubtitleSync.step(SubtitleSync.LIMIT_MS, later = true, allowEarlier = true))
        assertEquals(0L, SubtitleSync.clampFor(-500, allowEarlier = false))
    }
}

class OrientationTest {
    @Test fun wideGoesSidewaysUprightStaysUpright() {
        assertEquals(ScreenTurn.LANDSCAPE, Orientation.choose(true, 1920, 1080, 1f, false, true))
        assertEquals(ScreenTurn.PORTRAIT, Orientation.choose(true, 1080, 1920, 1f, false, false))
        assertEquals(ScreenTurn.LANDSCAPE, Orientation.choose(true, 0, 0, 1f, false, true))
    }

    @Test fun turnFlipsIt() {
        assertEquals(ScreenTurn.PORTRAIT, Orientation.choose(true, 1920, 1080, 1f, true, false))
        assertEquals(ScreenTurn.LANDSCAPE, Orientation.choose(true, 1080, 1920, 1f, true, true))
    }

    @Test fun withoutAutoRotateThePhoneDecidesUntilTurned() {
        assertEquals(ScreenTurn.FOLLOW_PHONE, Orientation.choose(false, 1080, 1920, 1f, false, true))
        assertEquals(ScreenTurn.LANDSCAPE, Orientation.choose(false, 1080, 1920, 1f, true, true))
        assertEquals(ScreenTurn.PORTRAIT, Orientation.choose(false, 1080, 1920, 1f, true, false))
    }

    @Test fun squareAndAnamorphic() {
        assertFalse(Orientation.isUpright(1080, 1080))
        // 1080x1440 with 2:1 pixels is wide on screen.
        assertFalse(Orientation.isUpright(1080, 1440, 2f))
    }

    @Test fun pipRatioStaysInsideAndroidLimits() {
        assertEquals(1920 to 1080, Orientation.pipRatio(1920, 1080))
        assertEquals(239 to 100, Orientation.pipRatio(3000, 1000))
        assertEquals(100 to 239, Orientation.pipRatio(400, 1200))
        assertEquals(16 to 9, Orientation.pipRatio(0, 0))
    }
}

class GestureMathTest {
    @Test fun seekSpanAndTarget() {
        assertEquals(60_000L, GestureMath.seekSpanMs(120_000))
        assertEquals(600_000L, GestureMath.seekSpanMs(7_200_000))
        assertEquals(600_000L, GestureMath.seekSpanMs(4_360_000))
        assertEquals(300_000L, GestureMath.seekSpanMs(1_200_000))
        assertEquals(30_000L, GestureMath.seekTarget(0, 0.5f, 120_000))
        assertEquals(0L, GestureMath.seekTarget(10_000, -1f, 120_000))
        assertEquals(120_000L, GestureMath.seekTarget(100_000, 1f, 120_000))
    }

    @Test fun levelsAndSides() {
        assertEquals(1f, GestureMath.level(0.5f, -1_000f, 400f), 0f)
        assertEquals(0.5f + 140f / 280f, GestureMath.level(0.5f, -140f, 400f), 0.001f)
        assertEquals(-1, GestureMath.doubleTapSide(100f, 900f))
        assertEquals(0, GestureMath.doubleTapSide(450f, 900f))
        assertEquals(1, GestureMath.doubleTapSide(800f, 900f))
    }
}

class SubtitleNamesTest {
    @Test fun queryCleaning() {
        assertEquals("Harbour Lights Live at the Pier 2025", SubtitleNames.query("Harbour.Lights.Live.at.the.Pier.2025.1080p.WEB.mkv"))
        assertEquals("Ayu first steps", SubtitleNames.query("Ayu_first_steps.mp4"))
        assertEquals("The Film 2019", SubtitleNames.query("The Film (2019) [x265].mkv"))
        assertEquals("Harbour Lights", SubtitleNames.query("Harbour Lights"))
        assertEquals("Film 2025", SubtitleNames.query("Film.2025"))
        assertEquals("1080p", SubtitleNames.query("1080p.mkv"))
    }

    @Test fun mimeByExtension() {
        assertEquals("application/x-subrip", SubtitleNames.mimeFor("a.SRT"))
        assertEquals("text/x-ssa", SubtitleNames.mimeFor("a.ass"))
        assertEquals("text/x-ssa", SubtitleNames.mimeFor("a.ssa"))
        assertEquals("text/vtt", SubtitleNames.mimeFor("a.vtt"))
        assertNull(SubtitleNames.mimeFor("a.txt"))
        assertNull(SubtitleNames.mimeFor("noextension"))
    }

    @Test fun languageFromFileName() {
        assertEquals("id", SubtitleNames.languageFromName("Harbour Lights.id.srt"))
        assertEquals("en", SubtitleNames.languageFromName("film.eng.forced.srt"))
        assertEquals("ms", SubtitleNames.languageFromName("Harbour.Lights.Live.2025.may.srt"))
        assertNull(SubtitleNames.languageFromName("film.srt"))
    }

    @Test fun languageNamesAsTheCanvasWritesThem() {
        assertEquals("Bahasa Indonesia", SubtitleNames.languageName("id"))
        assertEquals("Bahasa Indonesia", SubtitleNames.languageName("ind"))
        assertEquals("English", SubtitleNames.languageName("en"))
        assertEquals("English", SubtitleNames.languageName("eng"))
        assertEquals("", SubtitleNames.languageName("und"))
        assertEquals(listOf("en", "id"), SubtitleNames.preferred(" en, id ,en"))
    }

    @Test fun formatNames() {
        assertEquals("SRT", SubtitleNames.formatName("application/x-subrip"))
        assertEquals("ASS", SubtitleNames.formatName("text/x-ssa"))
        assertEquals("PGS", SubtitleNames.formatName("application/pgs"))
        assertEquals("", SubtitleNames.formatName(null))
    }
}

class AudioAndLiveTest {
    @Test fun audioDescriptions() {
        assertEquals("5.1", AudioNames.channels(6))
        assertEquals("Stereo", AudioNames.channels(2))
        assertEquals("", AudioNames.channels(0))
        assertEquals("AC-3", AudioNames.codec("audio/ac3"))
        assertEquals("AAC", AudioNames.codec("audio/mp4a-latm"))
        assertEquals("HEVC", AudioNames.videoCodec("video/hevc"))
        assertEquals("1080p", AudioNames.resolution(1920, 1080))
        // Upright clips go by their short side: 1080 × 1920 is 1080p, not 1920p.
        assertEquals("1080p", AudioNames.resolution(1080, 1920))
        assertEquals("4K", AudioNames.resolution(2160, 3840))
        assertEquals("", AudioNames.resolution(0, 0))
    }

    @Test fun liveLineSplits() {
        assertEquals(
            "Home IPTV list" to "Now: Evening news, until 19:30 · Next: Weather at 19:30",
            LiveLine.split("Home IPTV list · Now: Evening news, until 19:30 · Next: Weather at 19:30"),
        )
        assertEquals("Home IPTV list" to null, LiveLine.split("Home IPTV list"))
        assertEquals("channel 12 of 48", LiveLine.position(11, 48))
        assertEquals("", LiveLine.position(0, 1))
    }
}

class LiveRetryTest {
    @Test fun threeTriesThenTheErrorCard() {
        assertTrue(LiveRetry.canRetry(0))
        assertTrue(LiveRetry.canRetry(2))
        assertFalse(LiveRetry.canRetry(3))
        assertEquals(2_000L, LiveRetry.DELAY_MS)
    }

    @Test fun onlyHiccupsAreRetried() {
        assertTrue(LiveRetry.recoverable(2001)) // connection failed
        assertTrue(LiveRetry.recoverable(2004)) // bad HTTP status
        assertTrue(LiveRetry.recoverable(1003)) // timeout
        assertTrue(LiveRetry.recoverable(3002)) // malformed playlist
        assertFalse(LiveRetry.recoverable(2006)) // no permission
        assertFalse(LiveRetry.recoverable(4003)) // decoding format unsupported
        assertFalse(LiveRetry.recoverable(3003)) // container unsupported
    }
}
