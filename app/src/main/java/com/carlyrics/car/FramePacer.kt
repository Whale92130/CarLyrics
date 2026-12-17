package com.carlyrics.car

/** All times use Handler uptime. Playback position never depends on the number of frames drawn. */
internal class FramePacer {
    private var epoch = 0L
    private var slot = 0L
    private var rate = 0
    private var slowFrames = 0
    private var retryAt = 0L
    var skipped = 0L
        private set
    val fps get() = rate

    // Restart the schedule on an unscheduled redraw without losing overload history.
    fun reanchor() {
        rate = 0
        skipped = 0
    }

    fun reset() {
        reanchor()
        slowFrames = 0
        retryAt = 0
    }

    fun next(start: Long, end: Long, requested: Int): Long {
        // A few expensive frames (e.g. loading a song) shouldn't force a rate change.
        if (requested != 60) {
            slowFrames = 0
            retryAt = 0
        } else if (rate == 60) {
            slowFrames = if (end - start > 17) slowFrames + 1 else (slowFrames - 1).coerceAtLeast(0)
            if (slowFrames >= 8) {
                retryAt = end + 3000
                slowFrames = 0
            }
        }
        val target = if (requested == 60 && end < retryAt) 30 else requested
        if (rate != target) {
            epoch = start
            slot = 0
            rate = target
        }
        // Round absolute deadlines, not each interval. Jump over missed slots in O(1).
        val earliest = ((end - epoch) * rate - rate / 2 + 999) / 1000
        skipped = (earliest - slot - 1).coerceAtLeast(0)
        slot = maxOf(slot + 1, earliest)
        return epoch + (slot * 1000 + rate / 2) / rate
    }
}
