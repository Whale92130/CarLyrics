package com.carlyrics.car

import android.content.Context
import com.carlyrics.media.TrackInfo

/** Car display calibration is local to this phone and independent of back-seat timing. */
internal class CarLyricOffsets(context: Context) {
    private val prefs = context.getSharedPreferences("car_lyric_offsets", Context.MODE_PRIVATE)

    fun read(track: TrackInfo): Long = prefs.getLong(track.lookupKey, 0L)

    fun adjust(track: TrackInfo, deltaMs: Long): Long {
        val key = track.lookupKey
        val value = (prefs.getLong(key, 0L) + deltaMs).coerceIn(-30_000L, 30_000L)
        val editor = prefs.edit()
        if (value == 0L) editor.remove(key) else editor.putLong(key, value)
        editor.apply()
        return value
    }

    companion object {
        const val STEP_MS = 100L
    }
}
