package com.carlyrics.media

import com.carlyrics.lyrics.LyricsState
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToLong

/**
 * Snapshot of the currently-playing track surfaced by [MediaMonitorService],
 * including enough playback context for the car surface to advance synced lyrics.
 */
data class TrackInfo(
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMillis: Long?,
    val isPlaying: Boolean = false,
    val playbackPositionMillis: Long?,
    val playbackSpeed: Float,
    val playbackUpdatedAtElapsedMillis: Long,
    val albumColors: List<Int> = emptyList(),
    val lyrics: LyricsState = LyricsState.Loading,
    val lyricsSavedOnDevice: Boolean = false,
    val showPause: Boolean = isPlaying,
    private val refreshDeltaMillis: Long = 0L
) {
    val lookupKey: String = listOf(
        normalize(title),
        normalize(artist),
        durationMillis?.let { ((it + 500L) / 1_000L).toString() }.orEmpty()
    ).joinToString("|")

    // Only a periodic poll can ease a tiny clock discrepancy. Controller events (including
    // explicit seeks), pauses, recording changes and speed changes always take effect immediately.
    internal fun refreshedFrom(previous: TrackInfo, now: Long): TrackInfo {
        if (previous.lookupKey != lookupKey) return this
        val position = estimatedPositionMillis(now) ?: return this
        val delta = if (isPlaying && previous.isPlaying && playbackSpeed == previous.playbackSpeed &&
            playbackSpeed >= .5f) previous.estimatedPositionMillis(now)?.minus(position) else null
        return copy(playbackPositionMillis = position, playbackUpdatedAtElapsedMillis = now,
            refreshDeltaMillis = delta?.takeIf { it in -80L..80L } ?: 0L)
    }

    internal fun visualCorrection(now: Long): Long {
        if (!isPlaying || refreshDeltaMillis == 0L) return 0L
        val remaining = (400L - (now - playbackUpdatedAtElapsedMillis)).coerceIn(0L, 400L)
        return refreshDeltaMillis * remaining / 400L
    }

    fun estimatedPositionMillis(nowElapsedMillis: Long): Long? {
        val position = playbackPositionMillis ?: return null
        // A paused session can retain its last speed across a position refresh.
        if (!isPlaying) return position
        val elapsed = ((nowElapsedMillis - playbackUpdatedAtElapsedMillis).coerceAtLeast(0L) *
            playbackSpeed).roundToLong()
        val estimated = (position + elapsed).coerceAtLeast(0L)
        return durationMillis?.let { estimated.coerceAtMost(it) } ?: estimated
    }
}

/**
 * Process-wide hand-off between [MediaMonitorService] (running in the phone app's
 * main process) and [com.carlyrics.car.LyricsSurfaceCallback] (running in the same
 * process when Android Auto binds to [com.carlyrics.car.LyricsCarAppService]).
 */
object MediaState {

    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    var current: TrackInfo? = null
        private set

    fun set(track: TrackInfo?) {
        if (track == current) return
        current = track
        listeners.forEach { it.onChanged(track) }
    }

    fun observe(listener: Listener) {
        listeners.add(listener)
        listener.onChanged(current)
    }

    fun stopObserving(listener: Listener) {
        listeners.remove(listener)
    }

    fun interface Listener {
        fun onChanged(track: TrackInfo?)
    }
}

private fun normalize(value: String?): String =
    stripLosslessSuffix(value)
        ?.lowercase()
        ?.replace(WHITESPACE, " ")
        .orEmpty()

private fun stripLosslessSuffix(value: String?): String? =
    value
        ?.trim()
        ?.replace(LOSSLESS_SUFFIX_REGEX, "")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private val WHITESPACE = Regex("\\s+")
private val LOSSLESS_SUFFIX_REGEX =
    Regex("""(?i)(?:\s*[-|/.•·]\s*|\s+)\(?lossless\)?$""")
