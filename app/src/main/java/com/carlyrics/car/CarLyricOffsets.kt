package com.carlyrics.car

import android.content.Context
import android.content.SharedPreferences
import com.carlyrics.media.TrackInfo

/** Car display calibration is local to this phone and independent of back-seat timing. */
internal class CarLyricOffsets(context: Context) {
    private val prefs = context.getSharedPreferences("car_lyric_offsets", Context.MODE_PRIVATE)

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun stopObserving(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    fun read(track: TrackInfo?, song: AnimatedSong? = null): Long = synchronized(lock) {
        if (song == null) return track?.let { prefs.getLong(it.lookupKey, 0L) } ?: 0L
        // A demo has no player metadata. Carry existing car calibration across aliases.
        if (!prefs.contains(song.offsetKey) && track != null && prefs.contains(track.lookupKey)) {
            prefs.edit().putLong(song.offsetKey, prefs.getLong(track.lookupKey, 0L)).apply()
        }
        return prefs.getLong(song.offsetKey, 0L)
    }

    fun adjust(track: TrackInfo?, song: AnimatedSong?, deltaMs: Long): Long = synchronized(lock) {
        val key = song?.offsetKey ?: requireNotNull(track).lookupKey
        val value = (read(track, song) + deltaMs).coerceIn(-30_000L, 30_000L)
        prefs.edit().putLong(key, value).apply()
        return value
    }

    fun reset(song: AnimatedSong) = synchronized(lock) {
        // Keep an explicit zero so reset overrides any legacy track preference.
        prefs.edit().putLong(song.offsetKey, 0L).apply()
    }

    companion object {
        private val lock = Any()
        const val STEP_MS = 100L
    }
}
