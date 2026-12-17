package com.carlyrics.car

import com.carlyrics.media.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePacerTest {
    @Test fun drawingTimeDoesNotAccumulateOrRoundAwayFrames() {
        for (fps in listOf(10, 30, 60)) {
            val pacer = FramePacer()
            var now = 1234L
            repeat(fps * 60) {
                now = pacer.next(now, now + 9, fps)
                assertEquals(0L, pacer.skipped)
            }
            assertEquals(61234L, now)
        }
    }

    @Test fun stallsSkipSlotsAndRateChangesStartFresh() {
        val pacer = FramePacer()
        assertEquals(33L, pacer.next(0L, 4L, 30))
        assertEquals(233L, pacer.next(33L, 215L, 30))
        assertEquals(5L, pacer.skipped)
        assertEquals(250L, pacer.next(233L, 240L, 60))
        assertEquals(0L, pacer.skipped)
        pacer.reset()
        assertEquals(2017L, pacer.next(2000L, 2005L, 60))
    }

    @Test fun pollingSmoothsOnlySmallCorrectionsAndLeavesTheProgressClockAlone() {
        val previous = TrackInfo("Song", "Artist", null, 60000, true, 5000, 1f, 1000)
        val polled = previous.copy(playbackPositionMillis = 5060).refreshedFrom(previous, 2000)
        assertEquals(6060L, polled.estimatedPositionMillis(2000))
        assertEquals(-60L, polled.visualCorrection(2000))
        assertEquals(-30L, polled.visualCorrection(2200))
        assertEquals(0L, polled.visualCorrection(2400))
        assertEquals(0L, polled.copy(isPlaying = false).visualCorrection(2000))
        assertEquals(0L, previous.copy(playbackPositionMillis = 5200)
            .refreshedFrom(previous, 2000).visualCorrection(2000))
    }

    @Test fun sustainedOverloadBacksOffThenRetries() {
        val pacer = FramePacer()
        var now = 0L
        repeat(9) {
            val next = pacer.next(now, now + 23, 60)
            assertTrue(next >= now + 23)
            now = next
        }
        assertEquals(30, pacer.fps)
        repeat(100) { now = pacer.next(now, now + 4, 60) }
        assertEquals(60, pacer.fps)
        assertEquals(0L, pacer.skipped)
    }
}
